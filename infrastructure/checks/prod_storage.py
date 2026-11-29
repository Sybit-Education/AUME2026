#!/usr/bin/env python3
"""Checks the real prod stack. Uses only Python's standard library and Docker Compose.

Run against an isolated local stack, not production: this creates an attachment.
"""
import argparse
import json
from pathlib import Path
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', default='http://localhost:8090')
    parser.add_argument('--env-file', required=True)
    parser.add_argument('--restart', action='store_true', help='Also restart SeaweedFS/backend and verify the same attachment')
    parser.add_argument('--context', help='Optional Docker context, for example colima-aume-storage')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    base = args.base_url.rstrip('/')
    docker = ['docker'] + (['--context', args.context] if args.context else [])
    compose = docker + ['compose', '--env-file', str(Path(args.env_file).resolve()),
        '-f', str(root / 'infrastructure/compose.prod.yaml'),
        '-f', str(root / 'infrastructure/compose.localbuild.yaml'), '--profile', 'localbuild']

    def run(*command):
        result = subprocess.run(compose + list(command), cwd=root, capture_output=True, check=True)
        return result.stdout

    def request(path, method='GET', body=None, headers=None):
        req = urllib.request.Request(base + path, method=method, data=body, headers=headers or {})
        try:
            with urllib.request.urlopen(req, timeout=15) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as error:
            return error.code, error.read()

    deadline = time.monotonic() + 180
    while True:
        try:
            status, data = request('/api/auth/config')
            if status == 200:
                config = json.loads(data)
                assert config['mode'] == 'keycloak', 'The stack must use prod, not dev authentication'
                break
        except (OSError, ValueError):
            pass
        if time.monotonic() >= deadline:
            raise RuntimeError('Backend did not become ready within 180 seconds')
        time.sleep(2)

    realm_file = root / 'infrastructure/keycloak/seezeit-realm.json'
    if not realm_file.is_file():
        raise RuntimeError('Copy infrastructure/keycloak/seezeit-realm.json.example to seezeit-realm.json')
    realm = json.loads(realm_file.read_text())

    def token(username):
        user = next(user for user in realm['users'] if user['username'] == username)
        password = next(item['value'] for item in user['credentials'] if item['type'] == 'password')
        payload = urllib.parse.urlencode({'grant_type': 'password', 'client_id': config['clientId'],
            'username': username, 'password': password}).encode()
        status, data = request(f'/realms/{config["realm"]}/protocol/openid-connect/token', 'POST', payload,
            {'Content-Type': 'application/x-www-form-urlencoded'})
        assert status == 200, f'Local test account login failed ({status})'
        return {'Authorization': 'Bearer ' + json.loads(data)['access_token']}

    owner = token('sachbearbeiter')
    other = token('objektbetreuer')
    # The web server may answer before CommandLineRunner has linked the prod fixtures.
    ready = time.monotonic() + 30
    while request('/api/me', headers=owner)[0] != 200:
        if time.monotonic() >= ready:
            raise RuntimeError('Production test accounts are not linked to the backend')
        time.sleep(1)
    original = b'%PDF-1.4\nSeezeit private attachment storage check\n'
    boundary = 'aume-' + uuid.uuid4().hex
    multipart = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="check.pdf"\r\n'
        'Content-Type: application/pdf\r\n\r\n').encode() + original + f'\r\n--{boundary}--\r\n'.encode()
    status, data = request('/api/attachments', 'POST', multipart,
        {**owner, 'Content-Type': 'multipart/form-data; boundary=' + boundary})
    assert status == 201, f'Prod upload failed ({status})'
    view = json.loads(data)
    assert 'storageKey' not in view, 'Opaque storage keys must not be exposed in the upload response'
    attachment_id = int(view['id'])
    path = f'/api/attachments/{attachment_id}'
    status, downloaded = request(path, headers=owner)
    assert status == 200 and downloaded == original, 'Authorized download differs from uploaded bytes'
    assert request(path, headers=other)[0] == 404, 'Another user must not read this attachment'
    assert request(path)[0] == 401, 'Anonymous download must be rejected'
    assert request('/api/attachments', 'POST', multipart,
        {'Content-Type': 'multipart/form-data; boundary=' + boundary})[0] == 401

    query = ("select json_build_object('key', storage_key, 'type', content_type, 'size', size_bytes)::text "
             f'from attachments where id = {attachment_id}')
    metadata = json.loads(run('exec', '-T', 'postgres', 'psql', '-U', 'seezeit', '-d', 'seezeit', '-At', '-c', query))
    key = metadata['key']
    assert str(uuid.UUID(key)) == key
    assert metadata['type'] == 'application/pdf' and metadata['size'] == len(original)
    configuration = json.loads(run('config', '--format', 'json'))
    services = configuration['services']
    assert not any(services[name].get('ports') for name in ('seaweedfs', 's3-proxy')), (
        'Storage services must not publish host ports')
    mounts = services['backend'].get('volumes', [])
    assert len(mounts) == 1 and mounts[0]['source'] == 'attachment-secret' and mounts[0]['read_only'], (
        'The backend must mount only the read-only attachment credential')
    network = configuration['networks']['storage']['name']
    subprocess.run(docker + [
        'run', '--rm', '--network', network, 'alpine:3.23', 'sh', '-ec',
        r"""
        response=$(wget -T 5 -S -O /dev/null "http://seaweedfs:8333/seezeit-attachments/$1" 2>&1 || true)
        printf '%s\n' "$response" | grep -q '403 Forbidden'
        for port in 7333 8181 8334 8888 9101 9333 9340 12535 18334 18888 19333 19340; do
            if nc -z -w 2 seaweedfs "$port"; then
                echo "Unexpected storage port reachable: $port" >&2
                exit 1
            fi
        done
        """, 'check', key,
    ], check=True)
    if args.restart:
        run('restart', 'seaweedfs', 's3-proxy', 'backend')
        ready = time.monotonic() + 120
        while True:
            try:
                status, downloaded = request(path, headers=owner)
                if status == 200 and downloaded == original:
                    break
            except OSError:
                pass
            if time.monotonic() >= ready:
                raise RuntimeError('The same attachment was not readable after restarting SeaweedFS and backend')
            time.sleep(2)
        print('PASS: the same attachment survives restarting SeaweedFS and backend')

    print('PASS: prod upload and authorized download; foreign and anonymous access rejected')
    print('PASS: opaque metadata in PostgreSQL, unsigned S3 requests denied, tested internal ports unreachable')
    print(f'Created local check attachment {attachment_id}; stop the disposable stack when finished.')


if __name__ == '__main__':
    main()
