#!/bin/sh
set -eu
umask 077

password=$(cat /run/secrets/attachments/S3_SECRET_KEY)
# Fail closed if the mounted file is missing or corrupt.
case "$password" in
  *[!a-f0-9]*) echo 'Invalid stored S3 secret' >&2; exit 1 ;;
esac
[ "${#password}" -eq 64 ] || { echo 'Invalid stored S3 secret length' >&2; exit 1; }
printf '{"identities":[{"name":"backend","credentials":[{"accessKey":"seezeit-backend","secretKey":"%s"}],"actions":["Read:seezeit-attachments","Write:seezeit-attachments","List:seezeit-attachments"]}]}\n' "$password" > /tmp/attachments-s3.json

# Caddy forwards just the authenticated S3 API to the internal storage network.
exec weed mini -dir=/data -ip=127.0.0.1 -ip.bind=127.0.0.1 \
  -s3.port=8334 -s3.config=/tmp/attachments-s3.json -bucket=seezeit-attachments
