#!/bin/sh
set -eu
umask 077

directory=${ATTACHMENT_SECRET_DIR:-/run/secrets/attachments}
mkdir -p "$directory"
chmod 700 "$directory"
target="$directory/S3_SECRET_KEY"

if [ ! -e "$target" ] && [ ! -L "$target" ]; then
  password=$(od -An -v -N32 -tx1 /dev/urandom | tr -d ' \n')
  [ "${#password}" -eq 64 ] || { echo 'Could not generate an S3 secret' >&2; exit 1; }
  temporary=$(mktemp "$directory/.secret.XXXXXXXX")
  trap 'rm -f "$temporary"' EXIT
  trap 'exit 1' HUP INT TERM
  printf '%s' "$password" > "$temporary"
  # Publish without overwriting a credential from another initializer.
  ln "$temporary" "$target" 2>/dev/null || [ -f "$target" ]
fi

[ -f "$target" ] && [ ! -L "$target" ] || { echo 'Invalid S3 secret file' >&2; exit 1; }
password=$(cat "$target")
case "$password" in
  *[!a-f0-9]*) echo 'Invalid stored S3 secret' >&2; exit 1 ;;
esac
[ "${#password}" -eq 64 ] || { echo 'Invalid stored S3 secret length' >&2; exit 1; }
chmod 600 "$target"
