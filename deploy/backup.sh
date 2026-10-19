#!/usr/bin/env bash
# Robesma - guvenli SQLite yedegi.
#
#   sudo bash deploy/backup.sh
#
# SQLite'in cevrimici yedek API'si kullanilir (kopyalama sirasinda yazma olsa
# bile tutarli bir dosya cikar). Cikti: deploy/backups/robesma-<tarih>.db.gz
#
# ONEMLI: Bu dosya sifreli Roborock oturumunu ve eslestirme ozetlerini icerir.
# Sifreli olsa da gizli kabul edin; bulut surucusune herkese acik koymayin.
# Ayni APP_ENCRYPTION_KEY olmadan geri yuklenen dosya cozulemez.

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

if [[ ${EUID} -ne 0 ]]; then
	echo "Bu betik root olarak calismali:  sudo bash deploy/backup.sh" >&2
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

# Son 14 yedegi tut.
ls -1t backups/robesma-*.db.gz 2>/dev/null | tail -n +15 | xargs -r rm -f

echo "Yedek hazir: deploy/backups/robesma-${STAMP}.db.gz"
