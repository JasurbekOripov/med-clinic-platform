#!/bin/sh
# Test stand-in for pg_dump: writes its arguments to stdout (where the real tool writes the dump when no --file is
# given). Fails when PGPASSWORD is missing, which proves the password is passed through the environment.
[ -n "$PGPASSWORD" ] || { echo "no password" >&2; exit 2; }
for a in "$@"; do [ "$a" = "--file" ] && { echo "--file must not be used: the dump is encrypted from stdout" >&2; exit 1; }; done
printf 'FAKE-DUMP %s\n' "$*"
