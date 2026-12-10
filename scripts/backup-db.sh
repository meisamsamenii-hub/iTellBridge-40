#!/usr/bin/env bash
# Samen Pro — Encrypted database backup (manual)
# Usage: DATABASE_URL=... BACKUP_PASSPHRASE=... ./scripts/backup-db.sh [output-dir]
set -euo pipefail

: "${DATABASE_URL:?DATABASE_URL is required}"
: "${BACKUP_PASSPHRASE:?BACKUP_PASSPHRASE is required}"

OUT_DIR="${1:-./backups}"
mkdir -p "$OUT_DIR"
STAMP="$(date -u +%Y%m%d-%H%M%S)"
BASE="$OUT_DIR/samen-pro-db-$STAMP.sql"
ENC="$BASE.enc"

echo "==> pg_dump -> $BASE"
pg_dump "$DATABASE_URL" --no-owner --no-privileges --format=plain > "$BASE"

echo "==> encrypt -> $ENC"
openssl enc -aes-256-cbc -salt -pbkdf2 -in "$BASE" -out "$ENC" -pass env:BACKUP_PASSPHRASE

rm -f "$BASE"
echo "==> Backup ready: $ENC"
echo "    Keep this file OFF the public repository. Store in a private, encrypted location."
EOF
echo done