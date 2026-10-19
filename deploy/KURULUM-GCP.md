# Robesma - Sunucuya kurulum (Google Cloud e2-micro)

> **Not:** Bu, **alternatif** barındırma yoludur (~$3,65/ay; dış IP ücretli).
> Kalıcı ücretsiz ($0) kurulum için [`KURULUM.md`](KURULUM.md) → Oracle Always Free.

Bu kılavuz, arka ucu **her zaman açık** bir Google Cloud sanal makinesine kurar.
Evde bilgisayar açık olmasına gerek kalmaz; telefon uygulaması sunucuya HTTPS ile
bağlanır.

- Süre: ~20 dakika (çoğu bekleme)
- Ücret: **~$3,65/ay** — VM (e2-micro) ve 30 GB disk ücretsiz katmanda, ancak
  **dış IPv4 adresi ücretsiz değil** ($0.005/saat). Ayrıntı ve **$0 alternatifleri**:
  bölüm 10.
- Gereken: Google hesabı, doğrulama için kart, ücretsiz
  [DuckDNS](https://www.duckdns.org) hesabı

> Teknik özet: `backend` konteyneri (FastAPI + python-roborock) dışarıya port
> açmaz; yalnızca `caddy` konteyneri 80/443'ü dinler ve Let's Encrypt
> sertifikasını otomatik alır. SQLite veritabanı (şifreli Roborock oturumu +
> eşleştirme) Docker volume'unda kalıcıdır.

---

## 0. Hızlı yol (deneyimliyseniz)

VM hazır ve DuckDNS alan adı VM'in IP'sine bakıyorsa:

```bash
sudo apt-get update && sudo apt-get install -y git
git clone https://<GITHUB_TOKEN>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma && git remote set-url origin https://github.com/enesakin1/robesma.git
sudo bash deploy/setup.sh
```

Betik gerisini yapar. Aşağısı, hiç yapmadıysanız adım adım anlatımdır.

---

## 1. Sanal makineyi oluştur

[Google Cloud Console](https://console.cloud.google.com/) → **Compute Engine** →
**VM instances** → **Create instance**.

| Alan | Değer |
|------|-------|
| Name | `robesma` |
| Region / Zone | `us-central1` / `us-central1-a` (ücretsiz katman bölgeleri: `us-west1`, `us-central1`, `us-east1`) |
| Machine type | **e2-micro** (2 vCPU paylaşımlı, **1 GB RAM**) |
| Boot disk → OS | **Ubuntu** → **Ubuntu 24.04 LTS** (Pro veya Minimal değil) |
| Boot disk → Architecture | **x86/64** (AMD64) |
| Boot disk → Type / Size | **Standard persistent disk** / **30 GB** |
| Firewall | ☑ **Allow HTTP traffic** ☑ **Allow HTTPS traffic** |

> **İşletim sistemi / mimari:** Ubuntu 24.04 LTS + **x86/64**. `e2-micro` yalnızca
> x86 (AMD64) mimarisinde bulunur; ekranda Arm seçeneği çıkarsa **seçmeyin**
> (ücretsiz katman kapsamında değildir). Ubuntu **Pro** veya **Minimal** imajına
> gerek yok; düz Ubuntu 24.04 LTS en az sürtünmeli seçenektir. Docker imajı
> `python:3.12-slim` üzerine kurulu olduğundan x86/64 ile birebir uyumludur.

**Statik IP:** Rezerve edin ki adres sabit kalsın (DuckDNS güncellemesini
beklemeniz gerekmez). Ücreti: VM'e bağlı olduğu sürece **$0.005/saat (~$3,65/ay)**;
rezerve edip **hiçbir VM'e bağlamazsanız** $0.01/saat (~$7,30/ay) olur. VM'i
silerken IP'yi de serbest bırakın (*VPC network → IP addresses → Release*).

İlk kullanımda **Compute Engine API**'yi etkinleştirmeniz istenebilir → *Enable*.

> `gcloud` CLI tercih ederseniz:
> ```bash
> gcloud compute instances create robesma \
>   --machine-type=e2-micro --zone=us-central1-a \
>   --image-family=ubuntu-2404-lts-amd64 --image-project=ubuntu-os-cloud \
>   --boot-disk-size=30GB --boot-disk-type=pd-standard \
>   --tags=http-server,https-server
> ```

---

## 2. Güvenlik duvarını kontrol et

"Allow HTTP/HTTPS" işaretlendi ise `default-allow-http` / `default-allow-https`
kuralları **0.0.0.0/0 → tcp:80,443** için oluşur; bu yeterlidir.

Kontrol: **VPC network → Firewall** listesinde bu iki kuralı görün. Yoksa
**Create firewall rule**:

- Direction: **Ingress**, Targets: **All instances**, Source: `0.0.0.0/0`
- Protocols and ports: ☑ **tcp** → `80,443`

> `gcloud`:
> ```bash
> gcloud compute firewall-rules create robesma-web \
>   --allow tcp:80,tcp:443 --source-ranges 0.0.0.0/0
> ```

SSH (22) zaten GCP tarafından yönetilir; ayrıca açmanız gerekmez.

---

## 3. Ücretsiz alan adı (DuckDNS)

Let's Encrypt **IP adresine sertifika vermez**, alan adı gerekir. DuckDNS ücretsizdir:

1. https://www.duckdns.org → GitHub/Google ile giriş
2. `robesma` gibi bir alt alan adı ekleyin (ör. `robesma.duckdns.org`)
3. Sayfadaki **token**'ı kopyalayın (kurulum betiği soracak)
4. `current ip` alanını VM'in statik IP'si yapın (veya boş bırakın; betik
   5 dakikada bir otomatik günceller)

---

## 4. Sunucuya bağlan ve projeyi indir

Console → **VM instances** → `robesma` satırında **SSH** → tarayıcıda terminal açılır.

> Tarayıcı terminalinde yapıştırmak için sağ üstteki **pano (clipboard)** düğmesini
> kullanın; `Ctrl+V` çalışmayabilir.

Depo **özel (private)** olduğu için salt-okunur bir GitHub jetonu gerekir:

1. GitHub → *Settings* → *Developer settings* → *Personal access tokens* →
   **Fine-grained tokens** → *Generate new token*
2. Repository access: **Only select repositories** → `robesma`
3. Permissions → **Contents: Read-only**
4. Oluşturup jetonu kopyalayın (bir kez gösterilir)

Sunucuda:

```bash
sudo apt-get update
sudo apt-get install -y git

git clone https://<JETON>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma

# Jetonu .git/config icinden temizle (onemli!):
git remote set-url origin https://github.com/enesakin1/robesma.git
```

> Daha temiz alternatif (jeton yerine SSH deploy key): `ssh-keygen -t ed25519 -N "" -f ~/.ssh/robesma`
> ile anahtar üretin, `~/.ssh/robesma.pub` içeriğini GitHub'da
> *Settings → Deploy keys → Add deploy key* (read-only) olarak ekleyin ve
> `~/.ssh/config` içine `Host github-robesma` / `HostName github.com` /
> `User git` / `IdentityFile ~/.ssh/robesma` yazıp uzak adresi
> `github-robesma:enesakin1/robesma.git` yapın.

---

## 5. Kurulumu çalıştır

```bash
sudo bash ~/robesma/deploy/setup.sh
```

Betik sırayla:

1. 1 GB **swap** ekler (1 GB RAM için güvenlik ağı)
2. **Docker** + compose kurar
3. **`deploy/.env`** üretir (Fernet anahtarı + güçlü eşleştirme kodu) — sorular:
   - Alan adı: `robesma.duckdns.org`
   - E-posta: Let's Encrypt bildirimleri için
   - DuckDNS token
4. DuckDNS güncelleyicisini zamanlar (5 dakikada bir)
5. **ufw**: yalnızca 22, 80, 443
6. İmajı derler, `backend` + `caddy` servislerini başlatır
7. HTTPS'i doğrular ve özet yazar:

```
 Sunucu adresi  : https://robesma.duckdns.org
 Eslestirme kodu: <uzun rastgele kod>
```

İlk kurulum 3–6 dakika sürebilir (imaj derleme). Sorun olursa:

```bash
cd ~/robesma/deploy
sudo docker compose ps
sudo docker compose logs --tail=50 caddy
sudo docker compose logs --tail=50 backend
```

---

## 6. Doğrula

Telefonun tarayıcısından (mobil veri dahil) açın:

```
https://robesma.duckdns.org/
```

Beklenen yanıt:

```json
{"ok":true,"service":"robesma","version":"1.0.0"}
```

Yanıt gelmiyorsa bölüm 9'a bakın.

---

## 7. Telefonu eşleştir

1. Uygulamayı açın (yeniden kurduysanız "Başla")
2. **Sunucu adresi**: `https://robesma.duckdns.org`
3. **Eşleştirme kodu**: kurulum çıktısındaki kod

Sonra:

```bash
sudo grep PAIRING_CODE ~/robesma/deploy/.env
```

Kod yalnızca **ilk eşleştirmede** kullanılır ve sunucuda yalnızca jetonun
SHA-256 özeti tutulur. Kodu kimseyle paylaşmayın.

---

## 8. Günlük kullanım: güncelleme, yedek, log

**Güncelleme** (GitHub'a yeni sürüm geldiğinde):

```bash
cd ~/robesma
git pull https://<JETON>@github.com/enesakin1/robesma.git main
cd deploy && sudo docker compose up -d --build
```

**Yedek** (şifreli Roborock oturumu + eşleştirme):

```bash
sudo bash ~/robesma/deploy/backup.sh
# deploy/backups/robesma-<tarih>.db.gz  -> bilgisayarınıza indirin
```

Yedeği geri yüklemek için: servisi durdurun, `.gz`'i açıp volume'a yazın
(`docker compose cp`), servisi başlatın. **Aynı `APP_ENCRYPTION_KEY`** olmadan
dosya çözülemez — `.env`'i de güvenli bir yerde saklayın.

**Log:**

```bash
cd ~/robesma/deploy
sudo docker compose logs -f backend     # uygulama (sır basılmaz)
sudo docker compose logs -f caddy       # sertifika / TLS
sudo docker compose restart backend
```

---

## 9. Sorun giderme

| Belirti | Neden / çözüm |
|---------|----------------|
| Tarayıcıda site açılmıyor, `curl` zaman aşımı | GCP firewall'da tcp:80/443 kapalı (bölüm 2) veya statik IP değişmiş |
| `dig +short robesma.duckdns.org` VM IP'sini vermiyor | DuckDNS güncellemesi: `sudo /usr/local/bin/duckdns-update` ve `systemctl status duckdns-update.timer` |
| Caddy logunda "obtain certificate" hatası | Port 80 kapalı veya alan adı başka IP'ye bakıyor. DNS yayılımı 1–5 dk sürebilir |
| `502 Bad Gateway` | `backend` ayakta değil: `sudo docker compose ps` + `logs backend`. Genelde `.env` eksik/bozuk |
| `bind: address already in use` | 80/443 başka serviste: `sudo ss -tlnp \| grep -E ':80\|:443'` |
| Uygulama "Sunucuya ulaşılamıyor" | Önce telefonda `https://<alan adı>/` açın. Açılıyorsa adresi uygulamada tam yazdığınızdan emin olun (`https://`, sonda `/` yok) |
| Uygulama "Sunucu zamanında yanıt vermedi" | Robot çevrimdışı/bulut yavaş; barındırma değil (README bölüm 11) |
| `429` / "çok fazla istek" | Hız sınırı çalışıyor; 15 dakika bekleyin |
| Derleme sırasında bellek hatası | `free -h` ile swap'ı kontrol edin; `sudo swapon /swapfile`, sonra tekrar |
| Disk doldu | `df -h`, `sudo docker system prune -f` (yedekler klasörünü kontrol edin) |
| Saat kayması (TLS hatası) | `timedatectl` — `System clock synchronized: yes` olmalı |

---

## 10. Maliyet ve ücretsiz katman

| Kalem | Ücretsiz katman | Not |
|-------|-----------------|-----|
| e2-micro VM | 1 adet / ay | `us-west1`, `us-central1`, `us-east1` |
| Disk | 30 GB standart | Daha büyük seçmeyin |
| **Dış IPv4 (statik)** | **❌ Yalnızca 1 saat/ay** | VM'e bağlıyken **$0.005/saat ≈ $3,65/ay**; bağlı değilken $0.01/saat ≈ $7,30/ay |
| Çıkış trafiği | Ayda ~1 GB (Kuzey Amerika) | Uygulama açıkken 20 sn'de bir durum sorgusu; normal kullanımda sınırın altında kalır |

**Toplam: ~$3,65–4/ay.** Ücretsiz katman VM'i ve diski karşılar; **dış IP'yi
karşılamaz** (Google 2024'ten beri kullanımdaki dış IPv4'ü de ücretlendiriyor).

### Gerçekten $0 isteyenler için alternatifler

| Seçenek | Aylık | Artı / eksi |
|---------|-------|-------------|
| **Oracle Cloud Always Free** | **$0** | Genel IP **dahil** (Always Free'de ücretsiz), 10 TB/ay çıkış. Eksi: AMD micro 1/8 OCPU + 1 GB RAM; Arm kotası sık dolu; Oracle boşta duran Always Free makinesini geri alabiliyor |
| Fly.io | ~$2–2,5 | Kurulum en kolay, sunucu bakımı yok; ücretsiz değil |
| Evdeki bilgisayar | $0 | Bilgisayar açık olmalı; uzaktan erişim yok |

> Oracle'a geçmek isterseniz `deploy/` kiti (Docker + Caddy + DuckDNS) aynen
> çalışır; yalnızca VM oluşturma ve güvenlik duvarı adımları değişir (Oracle
> Ubuntu imajlarında `iptables` kuralları 80/443'ü ayrıca kapatır).

**Bütçe uyarısı kurun** (tek seferlik, 1 dakika): *Billing → Budgets & alerts →
Create budget* → Amount: `$5` → %50/%90/%100 uyarıları. Beklenen fatura ~$3,65/ay
(dış IP); bu uyarı sürprizleri önler. VM'i silerseniz **IP'yi de bırakın**, yoksa
boşta duran IP için ~$7,30/ay yazılır.

> Kotlar ve ücretsiz katman koşulları Google tarafından değiştirilebilir.
> Kurulumdan sonra **Billing → Reports** ekranından birkaç gün kontrol edin.

---

## 11. Güvenlik notları

- Dışarıya açık portlar: **22 (SSH), 80, 443**. `backend` portu (8080) dışarıya
  **kapalıdır**; yalnızca Docker ağından Caddy erişir.
- TLS Let's Encrypt ile sonlanır; uygulama yanıtlarına `Strict-Transport-Security`
  ekler. Android sürümü cleartext trafiği reddeder.
- `deploy/.env` → `chmod 600`. İçinde Fernet anahtarı ve eşleştirme kodu var.
  **Asla commit etmeyin**, yedeğini şifreli bir yerde tutun.
- Roborock oturumu diskte Fernet ile şifreli; parolanız hiç saklanmaz.
- Telefon jetonu sunucuda yalnızca SHA-256 özetiyle tutulur; her istekte
  `Authorization: Bearer` ile doğrulanır. İstek hızı IP başına sınırlıdır
  (Caddy gerçek istemci IP'sini iletir; istemcinin uydurduğu
  `X-Forwarded-For` yok sayılır).
- Eşleştirme yalnızca ilk kurulumda çalışır. Telefon değiştirirseniz
  `ALLOW_ADDITIONAL_PAIRING=true` yapıp yeniden başlatın, eşleştirin, sonra
  tekrar `false` yapın.
- Sunucuya yalnızca siz SSH ile bağlanın; parola ile giriş kapalıdır (GCP varsayılanı).

---

## 12. Doğrulama durumu (dürüst not)

Bu dağıtım kiti **yazıldı ve gözden geçirildi**, ancak bu geliştirme ortamında
gerçek bir GCP VM'inde **çalıştırılmadı** (burada Docker/GCP hesabı yok). Yani:

- ✅ Docker imajı ve `docker compose` yapılandırması projedeki dosyalarla uyumlu
- ✅ Caddy yapılandırması ve `X-Forwarded-For` davranışı kodla eşleşiyor
- ✅ Betiklerin sözdizimi kontrol edildi
- ❓ Gerçek VM'de ilk kurulum süresi, Let's Encrypt sertifika akışı ve
  GCP ücretsiz katman faturalandırması **sizin ortamınızda** doğrulanmalı

Kurulumda bir adım takılırsa `sudo docker compose logs` çıktısını paylaşın;
birlikte çözeriz.
