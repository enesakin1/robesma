#!/usr/bin/env bash
# Robesma - Google Cloud e2-micro (Ubuntu 24.04) tek komut kurulumu.
#
# Kullanim (sunucuda, depo klasorunun icinden):
#   sudo bash deploy/setup.sh
#
# Betik sunlari yapar (tekrar calistirilabilir):
#   1) 1 GB takas alani (1 GB RAM'e guvenlik agi)
#   2) Docker + compose eklentisi
#   3) deploy/.env  (Fernet anahtari + eslestirme kodu + alan adi)
#   4) DuckDNS guncelleyici (yalnizca *.duckdns.org icin)
#   5) ufw: yalnizca 22 / 80 / 443
#   6) Imaji derler ve servisleri baslatir
#   7) HTTPS'i dogrular ve ozet yazar
#
# GIZLI DEGERLER EKRANA BASILMAZ (eslestirme kodu disinda, onu telefona gireceksiniz).

set -euo pipefail

if [[ ${EUID} -ne 0 ]]; then
	echo "Bu betik root olarak calismali:  sudo bash deploy/setup.sh" >&2
	exit 1
fi

DEPLOY_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$DEPLOY_DIR"

log() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33mUYARI: %s\033[0m\n' "$*"; }
die() {
	printf '\033[1;31mHATA: %s\033[0m\n' "$*" >&2
	exit 1
}

if [[ -f /etc/os-release ]]; then
	# shellcheck disable=SC1091
	. /etc/os-release
	if [[ "${ID:-}" != "ubuntu" && "${ID:-}" != "debian" ]]; then
		warn "Bu betik Ubuntu/Debian icin yazildi; ${PRETTY_NAME:-bilinmeyen} uzerinde deneniyor."
	fi
else
	die "Bu betik Ubuntu/Debian icin yazildi (/etc/os-release bulunamadi)."
fi

# ---------------------------------------------------------------- 1. swap ---
if swapon --show | grep -q .; then
	log "1/7  Takas alani zaten var, atlandi"
else
	log "1/7  1 GB takas alani (swap) ekleniyor"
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
	log "2/7  Docker hazir, atlandi"
else
	log "2/7  Docker kuruluyor (get.docker.com)"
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
	die "docker compose bulunamadi."
fi

# ------------------------------------------------------- 3. gizli degerler ---
if [[ -f .env ]]; then
	log "3/7  deploy/.env zaten var; mevcut gizli degerler korunuyor"
	# Alan adi/e-posta ozet ve DuckDNS icin gerekli.
	DOMAIN="$(grep -E '^DOMAIN=' .env | head -n1 | cut -d= -f2-)"
	ACME_EMAIL="$(grep -E '^ACME_EMAIL=' .env | head -n1 | cut -d= -f2-)"
	DUCKDNS_SUB=""
	DUCKDNS_TOKEN=""
	if [[ "$DOMAIN" == *.duckdns.org && -f /etc/duckdns.conf ]]; then
		# shellcheck disable=SC1091
		. /etc/duckdns.conf
	fi
else
	log "3/7  Gizli degerler uretiliyor"
	echo
	echo "Alan adi: DuckDNS kullaniyorsaniz 'robesma.duckdns.org' gibi yazin."
	echo "(DuckDNS hesabi ucretsiz: https://www.duckdns.org)"
	read -rp "Alan adi: " DOMAIN
	[[ -n "$DOMAIN" ]] || die "Alan adi bos olamaz."

	read -rp "Let's Encrypt bildirim e-postasi: " ACME_EMAIL
	[[ -n "$ACME_EMAIL" ]] || die "E-posta bos olamaz."

	DUCKDNS_SUB=""
	DUCKDNS_TOKEN=""
	if [[ "$DOMAIN" == *.duckdns.org ]]; then
		DUCKDNS_SUB="${DOMAIN%.duckdns.org}"
		read -rp "DuckDNS token (duckdns.org ana sayfada yazar): " DUCKDNS_TOKEN
		[[ -n "$DUCKDNS_TOKEN" ]] || die "DuckDNS token bos olamaz."
	fi

	APP_ENCRYPTION_KEY="$(
		python3 - <<'PY'
import base64
import os
print(base64.urlsafe_b64encode(os.urandom(32)).decode())
PY
	)"
	[[ -n "$APP_ENCRYPTION_KEY" ]] || die "Fernet anahtari uretilemedi (python3 var mi?)."
	PAIRING_CODE="$(python3 -c 'import secrets; print(secrets.token_urlsafe(24))')"

	umask 077
	cat >.env <<EOF
# Robesma - sunucu gizli ayarlari. Commit ETMEYIN, kimseyle paylasmayin.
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
	log "4/7  DuckDNS guncelleyici kuruluyor"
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
Description=DuckDNS A kaydi guncellemesi
After=network-online.target
Wants=network-online.target

[Service]
Type=oneshot
ExecStart=/usr/local/bin/duckdns-update
EOF

	cat >/etc/systemd/system/duckdns-update.timer <<'EOF'
[Unit]
Description=DuckDNS A kaydini 5 dakikada bir guncelle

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
		warn "DuckDNS guncellemesi simdilik basarisiz oldu; zamanlayici 5 dakikada bir deneyecek."
else
	log "4/7  DuckDNS kullanilmiyor (ozel alan adi); guncelleyici atlandi"
fi

# ------------------------------------------------------------------- 5. ufw ---
if command -v iptables >/dev/null 2>&1 && iptables -S INPUT 2>/dev/null | grep -q -- '-j REJECT'; then
	log "5/7  Oracle iptables kurallari: 22/80/443 aciliyor"
	for port in 22 80 443; do
		iptables -C INPUT -p tcp --dport "$port" -j ACCEPT 2>/dev/null ||
			iptables -I INPUT 1 -p tcp --dport "$port" -j ACCEPT
	done
	if command -v netfilter-persistent >/dev/null 2>&1; then
		netfilter-persistent save >/dev/null
	elif [[ -d /etc/iptables ]]; then
		iptables-save >/etc/iptables/rules.v4
	else
		warn "iptables kurallari kalici kaydedilemedi; yeniden baslatmada 80/443 kapanabilir."
	fi
	# Oracle'da ufw'yi etkinlestirmiyoruz: imajin kendi iptables kurallariyla catisir.
elif command -v ufw >/dev/null 2>&1; then
	log "5/7  Guvenlik duvari (ufw): yalnizca 22, 80, 443"
	ufw allow 22/tcp >/dev/null
	ufw allow 80/tcp >/dev/null
	ufw allow 443/tcp >/dev/null
	ufw --force enable >/dev/null
else
	warn "Ne iptables kurali ne ufw bulundu; bulut saglayicisinin guvenlik duvarinda 22/80/443 acik olmali."
fi

# ---------------------------------------------------------------- 6. build ---
log "6/7  Imaj derleniyor ve servisler baslatiliyor (birkac dakika surebilir)"
"${COMPOSE[@]}" up -d --build

# --------------------------------------------------------------- 7. kontrol ---
log "7/7  HTTPS sertifikasi bekleniyor (en fazla 2 dakika)"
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
	echo " Kurulum tamam. Arka uc HTTPS ile cevap veriyor."
else
	echo " Servisler calisiyor ama HTTPS henuz dogrulanamadi."
	echo " Cozum icin:  cd $DEPLOY_DIR && sudo docker compose logs --tail=40 caddy"
	echo " En sik neden: bulut guvenlik duvarinda (GCP firewall / Oracle Security List)"
	echo "               tcp:80 ve tcp:443 kapali veya alan adi bu makinenin IP'sine bakmiyor."
fi
echo "=============================================================="
echo " Sunucu adresi  : https://${DOMAIN}"
echo " Eslestirme kodu: ${PAIRING_CODE}"
echo
echo " Telefonda: uygulamayi acin -> sunucu adresi + yukaridaki kodu girin."
echo " (Kod yalnizca ILK kurulumda kullanilir; gizli tutun.)"
echo
echo " Yonetim:"
echo "   cd $DEPLOY_DIR && sudo docker compose ps"
echo "   cd $DEPLOY_DIR && sudo docker compose logs -f backend"
echo "   sudo bash $DEPLOY_DIR/backup.sh        # veritabani yedegi"
echo "=============================================================="
