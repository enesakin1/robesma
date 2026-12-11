#!/usr/bin/env bash
# Robesma - one-command setup for Google Cloud e2-micro / Oracle (Ubuntu 24.04).
#
# Usage (on the server, from the repo folder):
#   sudo bash deploy/setup.sh
#
# The script does the following (safe to re-run):
#   1) 1 GB swap (a safety net for 1 GB RAM)
#   2) Docker + compose plugin
#   3) deploy/.env  (Fernet key + pairing code + domain)
#   4) DuckDNS updater (only for *.duckdns.org)
#   5) firewall: only 22 / 80 / 443 (ufw, or Oracle iptables)
#   6) Builds the image and starts the services
#   7) Verifies HTTPS and prints a summary
#
# SECRET VALUES ARE NEVER PRINTED (except the pairing code, which you enter on the phone).

set -euo pipefail

if [[ ${EUID} -ne 0 ]]; then
	echo "This script must run as root:  sudo bash deploy/setup.sh" >&2
	exit 1
fi

DEPLOY_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$DEPLOY_DIR"

log() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33mWARNING: %s\033[0m\n' "$*"; }
die() {
	printf '\033[1;31mERROR: %s\033[0m\n' "$*" >&2
	exit 1
}

if [[ -f /etc/os-release ]]; then
	# shellcheck disable=SC1091
	. /etc/os-release
	if [[ "${ID:-}" != "ubuntu" && "${ID:-}" != "debian" ]]; then
		warn "This script was written for Ubuntu/Debian; trying it on ${PRETTY_NAME:-unknown}."
	fi
else
	die "This script was written for Ubuntu/Debian (/etc/os-release not found)."
fi

# ---------------------------------------------------------------- 1. swap ---
if swapon --show | grep -q .; then
	log "1/7  Swap already exists, skipping"
else
	log "1/7  Adding 1 GB swap"
	if [[ ! -f /swapfile ]]; then
		fallocate -l 1G /swapfile 2>/dev/null || dd if=/dev/zero of=/swapfile bs=1M count=1024 status=none
		chmod 600 /swapfile
		mkswap /swapfile >/dev/null
	fi
	swapon /swapfile 2>/dev/null || true
	grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >>/etc/fstab
fi

# -------------------------------------------------------------- 2. docker ---
if command -v docker >/dev/null 2>&1 && docker compose version >/dev/null 2>&1; then
	log "2/7  Docker already installed, skipping"
else
	log "2/7  Installing Docker (get.docker.com)"
	command -v curl >/dev/null 2>&1 || {
		apt-get update -qq
		DEBIAN_FRONTEND=noninteractive apt-get install -y -qq curl ca-certificates
	}
	curl -fsSL https://get.docker.com | sh
	systemctl enable --now docker
fi

COMPOSE=()
if docker compose version >/dev/null 2>&1; then
	COMPOSE=(docker compose)
elif command -v docker-compose >/dev/null 2>&1; then
	COMPOSE=(docker-compose)
else
	die "docker compose not found."
fi

# ------------------------------------------------------------- 3. secrets ---
if [[ -f .env ]]; then
	log "3/7  deploy/.env already exists; keeping the current secret values"
	# Domain/email are needed for the summary and DuckDNS.
	DOMAIN="$(grep -E '^DOMAIN=' .env | head -n1 | cut -d= -f2-)"
	ACME_EMAIL="$(grep -E '^ACME_EMAIL=' .env | head -n1 | cut -d= -f2-)"
	DUCKDNS_SUB=""
	DUCKDNS_TOKEN=""
	if [[ "$DOMAIN" == *.duckdns.org && -f /etc/duckdns.conf ]]; then
		# shellcheck disable=SC1091
		. /etc/duckdns.conf
	fi
else
	log "3/7  Generating secret values"
	echo
	echo "Domain: if you use DuckDNS, enter e.g. 'robesma.duckdns.org'."
	echo "(A DuckDNS account is free: https://www.duckdns.org)"
	read -rp "Domain: " DOMAIN
	[[ -n "$DOMAIN" ]] || die "Domain cannot be empty."

	read -rp "Let's Encrypt notification email: " ACME_EMAIL
	[[ -n "$ACME_EMAIL" ]] || die "Email cannot be empty."

	DUCKDNS_SUB=""
	DUCKDNS_TOKEN=""
	if [[ "$DOMAIN" == *.duckdns.org ]]; then
		DUCKDNS_SUB="${DOMAIN%.duckdns.org}"
		read -rp "DuckDNS token (shown on duckdns.org): " DUCKDNS_TOKEN
		[[ -n "$DUCKDNS_TOKEN" ]] || die "DuckDNS token cannot be empty."
	fi

	APP_ENCRYPTION_KEY="$(
		python3 - <<'PY'
import base64
import os
print(base64.urlsafe_b64encode(os.urandom(32)).decode())
PY
	)"
	[[ -n "$APP_ENCRYPTION_KEY" ]] || die "Could not generate the Fernet key (is python3 installed?)."
	PAIRING_CODE="$(python3 -c 'import secrets; print(secrets.token_urlsafe(24))')"

	umask 077
	cat >.env <<EOF
# Robesma - server secret settings. Do NOT commit; do not share.
DOMAIN=${DOMAIN}
ACME_EMAIL=${ACME_EMAIL}
APP_ENCRYPTION_KEY=${APP_ENCRYPTION_KEY}
PAIRING_CODE=${PAIRING_CODE}
APP_ENV=production
DATABASE_PATH=/data/robesma.db
ALLOW_ADDITIONAL_PAIRING=false
EOF
	chmod 600 .env
	umask 022
fi

# -------------------------------------------------------------- 4. duckdns ---
if [[ -n "${DUCKDNS_SUB:-}" && -n "${DUCKDNS_TOKEN:-}" ]]; then
	log "4/7  Installing the DuckDNS updater"
	umask 077
	cat >/etc/duckdns.conf <<EOF
DUCKDNS_SUB=${DUCKDNS_SUB}
DUCKDNS_TOKEN=${DUCKDNS_TOKEN}
EOF
	chmod 600 /etc/duckdns.conf
	umask 022

	cat >/usr/local/bin/duckdns-update <<'EOF'
#!/usr/bin/env bash
set -eu
. /etc/duckdns.conf
curl -fsS --max-time 20 \
	"https://www.duckdns.org/update?domains=${DUCKDNS_SUB}&token=${DUCKDNS_TOKEN}&ip=" >/dev/null
EOF
	chmod 755 /usr/local/bin/duckdns-update

	cat >/etc/systemd/system/duckdns-update.service <<'EOF'
[Unit]
Description=DuckDNS A record updater
After=network-online.target
Wants=network-online.target

[Service]
Type=oneshot
ExecStart=/usr/local/bin/duckdns-update
EOF

	cat >/etc/systemd/system/duckdns-update.timer <<'EOF'
[Unit]
Description=Update the DuckDNS A record every 5 minutes

[Timer]
OnBootSec=1min
OnUnitActiveSec=5min
AccuracySec=30s

[Install]
WantedBy=timers.target
EOF

	systemctl daemon-reload
	systemctl enable --now duckdns-update.timer
	/usr/local/bin/duckdns-update ||
		warn "The DuckDNS update failed for now; the timer will retry every 5 minutes."
else
	log "4/7  DuckDNS not used (custom domain); skipping the updater"
fi

# -------------------------------------------------------------- 5. firewall ---
if command -v iptables >/dev/null 2>&1 && iptables -S INPUT 2>/dev/null | grep -q -- '-j REJECT'; then
	log "5/7  Oracle iptables rules: opening 22/80/443"
	for port in 22 80 443; do
		iptables -C INPUT -p tcp --dport "$port" -j ACCEPT 2>/dev/null ||
			iptables -I INPUT 1 -p tcp --dport "$port" -j ACCEPT
	done
	if command -v netfilter-persistent >/dev/null 2>&1; then
		netfilter-persistent save >/dev/null
	elif [[ -d /etc/iptables ]]; then
		iptables-save >/etc/iptables/rules.v4
	else
		warn "Could not persist the iptables rules; 80/443 may close after a reboot."
	fi
	# On Oracle we do not enable ufw: it conflicts with the image's own iptables rules.
elif command -v ufw >/dev/null 2>&1; then
	log "5/7  Firewall (ufw): only 22, 80, 443"
	ufw allow 22/tcp >/dev/null
	ufw allow 80/tcp >/dev/null
	ufw allow 443/tcp >/dev/null
	ufw --force enable >/dev/null
else
	warn "Neither iptables rules nor ufw found; open 22/80/443 in your cloud firewall."
fi

# ---------------------------------------------------------------- 6. build ---
log "6/7  Building the image and starting services (may take a few minutes)"
"${COMPOSE[@]}" up -d --build

# ---------------------------------------------------------------- 7. check ---
log "7/7  Waiting for the HTTPS certificate (up to 2 minutes)"
ready=0
for _ in $(seq 1 24); do
	if curl -fsS --max-time 5 "https://${DOMAIN}/" >/dev/null 2>&1; then
		ready=1
		break
	fi
	sleep 5
done

PAIRING_CODE="$(grep -E '^PAIRING_CODE=' .env | head -n1 | cut -d= -f2-)"

echo
echo "=============================================================="
if [[ $ready -eq 1 ]]; then
	echo " Setup complete. The backend is answering over HTTPS."
else
	echo " Services are running but HTTPS could not be verified yet."
	echo " To debug:  cd $DEPLOY_DIR && sudo docker compose logs --tail=40 caddy"
	echo " Most common cause: the cloud firewall (GCP firewall / Oracle Security List)"
	echo "               tcp:80 and tcp:443 are closed, or the domain does not point at this machine's IP."
fi
echo "=============================================================="
echo " Server address : https://${DOMAIN}"
echo " Pairing code   : ${PAIRING_CODE}"
echo
echo " On the phone: open the app -> enter the server address + the code above."
echo " (The code is used only for the FIRST pairing; keep it secret.)"
echo
echo " Management:"
echo "   cd $DEPLOY_DIR && sudo docker compose ps"
echo "   cd $DEPLOY_DIR && sudo docker compose logs -f backend"
echo "   sudo bash $DEPLOY_DIR/backup.sh        # database backup"
echo "=============================================================="
