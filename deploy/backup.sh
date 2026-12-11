#!/usr/bin/env bash
# Robesma - safe SQLite backup.
#
#   sudo bash deploy/backup.sh
#
# Uses SQLite's online backup API (consistent even if writes happen during copying).
# Output: deploy/backups/robesma-<date>.db.gz
#
# IMPORTANT: This file contains the encrypted Roborock session and pairing hashes.
# Treat it as secret even though it is encrypted; do not share it publicly.
# A restored file cannot be decrypted without the same APP_ENCRYPTION_KEY.

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

if [[ ${EUID} -ne 0 ]]; then
	echo "This script must run as root:  sudo bash deploy/backup.sh" >&2
	exit 1
fi

if docker compose version >/dev/null 2>&1; then
	COMPOSE=(docker compose)
else
	COMPOSE=(docker-compose)
fi

mkdir -p backups
chmod 700 backups
STAMP="$(date +%Y%m%d-%H%M%S)"

"${COMPOSE[@]}" exec -T backend python - <<'PY'
import sqlite3

src = sqlite3.connect("/data/robesma.db")
dst = sqlite3.connect("/data/robesma-backup.db")
try:
    src.backup(dst)
finally:
    dst.close()
    src.close()
PY

"${COMPOSE[@]}" cp backend:/data/robesma-backup.db "backups/robesma-${STAMP}.db"
"${COMPOSE[@]}" exec -T backend rm -f /data/robesma-backup.db
gzip -f "backups/robesma-${STAMP}.db"
chmod 600 "backups/robesma-${STAMP}.db.gz"

# Keep the last 14 backups.
ls -1t backups/robesma-*.db.gz 2>/dev/null | tail -n +15 | xargs -r rm -f

echo "Backup ready: deploy/backups/robesma-${STAMP}.db.gz"
