# Robesma - Oracle Cloud Always Free kurulumu ($0)

Bu kılavuz, arka ucu **Oracle Cloud'un kalıcı ücretsiz (Always Free)** sanal
makinesine kurar. Evde bilgisayar açık olmasına gerek kalmaz; telefon uygulaması
sunucuya HTTPS ile bağlanır.

- Süre: ~25 dakika (çoğu bekleme)
- Ücret: **$0** — VM, 200 GB'a kadar disk, **genel IPv4 adresi** ve ayda 10 TB
  çıkış trafiği Always Free kapsamındadır.
- Gereken: Oracle Cloud hesabı (kart doğrulaması; ücret çıkmaz), ücretsiz
  [DuckDNS](https://www.duckdns.org) hesabı, GitHub erişimi.

> **Neden Oracle?** Google Cloud'da e2-micro VM ücretsiz ama **dış IPv4 adresi
> ücretli** (~$3,65/ay). Oracle'da genel IP Always Free'ye dahildir.
> Google Cloud alternatifi: [`KURULUM-GCP.md`](KURULUM-GCP.md).

> Teknik özet: `backend` konteyneri (FastAPI + python-roborock) dışarıya port
> açmaz; yalnızca `caddy` konteyneri 80/443'ü dinler ve Let's Encrypt
> sertifikasını otomatik alır. SQLite veritabanı (şifreli Roborock oturumu +
> eşleştirme) Docker volume'unda kalıcıdır.

---

## 0. Hızlı yol (deneyimliyseniz)

VM hazır, Security List'te 80/443 açık ve DuckDNS alan adı VM'in IP'sine
bakıyorsa:

```bash
sudo apt-get update && sudo apt-get install -y git
git clone https://<GITHUB_TOKEN>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma && git remote set-url origin https://github.com/enesakin1/robesma.git
sudo bash deploy/setup.sh
```

Betik gerisini yapar (Oracle'ın `iptables` kuralları dahil). Aşağısı adım adım
anlatımdır.

---

## 1. Hesap ve sanal makine

1. https://www.oracle.com/cloud/free/ → **Start for free**
2. Ülke/hesap bilgileri + **kart doğrulaması** (genelde ~$1 geçici provizyon,
   iade edilir). Ev bölgesi (**home region**) seçin: Türkiye için
   **Germany Central (Frankfurt)** veya **Netherlands (Amsterdam)** iyi bir
   seçimdir; Always Free kaynakları bu bölgede oluşturulmalıdır.
3. Hesap hazır olunca: **Compute → Instances → Create instance**

| Alan | Değer |
|------|-------|
| Name | `robesma` |
| Placement | Home region, herhangi bir Availability Domain |
| Image | **Canonical Ubuntu** → **24.04** |
| Shape | **VM.Standard.E2.1.Micro** (Always Free eligible) |
| Networking | **Create new VCN** (varsayılan) / **public subnet** |
| Public IPv4 | **Assign a public IPv4 address: Yes** |
| SSH keys | **Generate a key pair for me** → özel anahtar iner |

> **Shape seçimi:** `E2.1.Micro` (AMD, 1/8 OCPU, 1 GB RAM) her zaman ücretsizdir
> ve bizim iş için fazlasıyla yeter. `VM.Standard.A1.Flex` (Arm, 2 OCPU / 12 GB,
> Always Free) daha güçlüdür ama sık sık "Out of host capacity" verir; denemek
> isterseniz 2 OCPU / 12 GB seçin, olmazsa E2.1.Micro'ya dönün.

> **Önemli:** "Always Free eligible" etiketli shape ve varsayılan boot volume
> (~47 GB, 200 GB Always Free kotasının içinde) dışına çıkmayın.

Oluşturulunca **Public IP address**'i not edin.

---

## 2. Güvenlik duvarı (Security List)

Oracle'da iki katman var: **Security List** (bulut tarafı) ve makinenin kendi
`iptables`'ı (betik hallediyor).

**Security List:**

**Networking → Virtual Cloud Networks →** VCN'iniz **→ Security Lists →
Default Security List → Add Ingress Rules**:

| Source | IP Protocol | Destination Port Range |
|--------|-------------|------------------------|
| `0.0.0.0/0` | TCP | `80` |
| `0.0.0.0/0` | TCP | `443` |

(22/SSH kuralı varsayılan olarak vardır; dokunmayın.)

---

## 3. Ücretsiz alan adı (DuckDNS)

Let's Encrypt IP adresine sertifika vermez, alan adı gerekir:

1. https://www.duckdns.org → GitHub/Google ile giriş
2. `robesma` gibi bir alt alan adı ekleyin (`robesma.duckdns.org`)
3. **token**'ı kopyalayın (kurulum betiği soracak)
4. `current ip` alanına VM'in public IP'sini yazın (veya boş bırakın; betik
   5 dakikada bir otomatik günceller)

---

## 4. Sunucuya bağlan ve projeyi indir

Windows PowerShell'den, depo kökünden (Oracle'ın indirdiği özel anahtarla):

```powershell
ssh -i ".\deploy\ssh\ssh-key-2026-10-19.key" ubuntu@<PUBLIC_IP>
```

> **Anahtar nerede durmalı?** Özel anahtarı `deploy/ssh/` altında tutabilirsiniz;
> bu klasör `.gitignore` içindedir ve depoya **gitmez**. Anahtarı asla commit
> etmeyin. İsterseniz `%USERPROFILE%\.ssh\` altında da tutabilirsiniz; komuttaki
> yolu buna göre değiştirin.
>
> Ubuntu imajlarında kullanıcı adı **`ubuntu`**'dur. "UNPROTECTED PRIVATE KEY
> FILE" uyarısı alırsanız anahtar dosyasının izinlerini daraltın:
> `icacls ".\deploy\ssh\ssh-key-....key" /inheritance:r /grant:r "$($env:USERNAME):(R)"`

Depo **özel (private)** olduğu için salt-okunur bir GitHub jetonu gerekir:

1. GitHub → *Settings* → *Developer settings* → *Personal access tokens* →
   **Fine-grained tokens** → *Generate new token*
2. Repository access: **Only select repositories** → `robesma`
3. Permissions → **Contents: Read-only**

Sunucuda:

```bash
sudo apt-get update
sudo apt-get install -y git

git clone https://<JETON>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma

# Jetonu .git/config icinden temizle (onemli!):
git remote set-url origin https://github.com/enesakin1/robesma.git
```

> SSH deploy key daha temizdir: `ssh-keygen -t ed25519 -N "" -f ~/.ssh/robesma`
> ile anahtar üretip `~/.ssh/robesma.pub` içeriğini GitHub'da
> *Settings → Deploy keys → Add deploy key* (read-only) olarak ekleyin;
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
5. **Oracle `iptables` kurallarına 22/80/443 izni ekler** (imaj bunları
   kapatıyor) ve kalıcı kaydeder — GCP/başka sunucuda `ufw` kullanır
6. İmajı derler, `backend` + `caddy` servislerini başlatır
7. HTTPS'i doğrular ve özet yazar:

```
 Sunucu adresi  : https://robesma.duckdns.org
 Eslestirme kodu: <uzun rastgele kod>
```

İlk kurulum 3–6 dakika sürebilir. Sorun olursa:

```bash
cd ~/robesma/deploy
sudo docker compose ps
sudo docker compose logs --tail=50 caddy
sudo docker compose logs --tail=50 backend
sudo iptables -S INPUT | head -20
```

---

## 6. Doğrula

Telefonun tarayıcısından (mobil veri dahil):

```
https://robesma.duckdns.org/
```

Beklenen:

```json
{"ok":true,"service":"robesma","version":"1.0.0"}
```

---

## 7. Telefonu eşleştir

1. Uygulamayı açın → **Sunucu adresi**: `https://robesma.duckdns.org`
2. **Eşleştirme kodu**:

```bash
sudo grep PAIRING_CODE ~/robesma/deploy/.env
```

3. Roborock e-postanız ile giriş yapın (e-postaya gelen kod).

Kod yalnızca **ilk eşleştirmede** kullanılır; gizli tutun.

---

## 8. Güncelleme, yedek, log

```bash
# Güncelleme
cd ~/robesma
git pull https://<JETON>@github.com/enesakin1/robesma.git main
cd deploy && sudo docker compose up -d --build

# Yedek (şifreli oturum + eşleştirme)
sudo bash ~/robesma/deploy/backup.sh

# Log
cd ~/robesma/deploy
sudo docker compose logs -f backend
sudo docker compose logs -f caddy
sudo docker compose restart backend
```

Yedeği bilgisayarınıza indirin. Geri yüklerken **aynı `APP_ENCRYPTION_KEY`**
gerekir; `.env`'i de güvenli bir yerde saklayın.

---

## 9. Sorun giderme

| Belirti | Neden / çözüm |
|---------|----------------|
| Site açılmıyor, `curl` zaman aşımı | **Security List**'te 80/443 yok (bölüm 2) veya makinenin `iptables`'ı kapatıyor: `sudo iptables -S INPUT`; `sudo iptables -I INPUT 1 -p tcp --dport 80 -j ACCEPT` + `sudo netfilter-persistent save` |
| `dig +short robesma.duckdns.org` yanlış IP | `sudo /usr/local/bin/duckdns-update`; `systemctl status duckdns-update.timer` |
| Caddy "obtain certificate" hatası | Port 80 kapalı veya DNS başka IP'ye bakıyor; 1–5 dk bekleyin |
| `502 Bad Gateway` | `backend` ayakta değil: `docker compose ps` + `logs backend` (genelde `.env` sorunu) |
| `bind: address already in use` | `sudo ss -tlnp \| grep -E ':80\|:443'` |
| Instance oluştururken "Out of host capacity" | A1 (Arm) kotası dolu → **E2.1.Micro** seçin veya başka Availability Domain |
| Oracle hesabı "under review" / kart reddedildi | Farklı kart/ülke deneyin veya birkaç saat bekleyin (Oracle doğrulaması bazen manuel) |
| Uygulama "Sunucuya ulaşılamıyor" | Önce telefonda `https://<alan adı>/` açın; adresi `https://` ile, sonunda `/` olmadan girin |
| `429` / "çok fazla istek" | Hız sınırı; 15 dakika bekleyin |
| Bellek hatası (derleme) | `free -h`, `sudo swapon /swapfile` |
| Disk doldu | `df -h`, `sudo docker system prune -f` |

---

## 10. Maliyet ve Always Free sınırları

| Kalem | Always Free | Not |
|-------|-------------|-----|
| AMD micro VM | 2 adet | `VM.Standard.E2.1.Micro` (1/8 OCPU, 1 GB) |
| Arm Ampere A1 | 2 OCPU / 12 GB toplam | Haziran 2026'da yarıya indirildi; kapasite sık dolu |
| Blok disk | 200 GB toplam | Boot volume + ek volume |
| Genel IPv4 | **Dahil** | Rezerve public IP de ücretsiz |
| Çıkış trafiği | 10 TB/ay | Bizim kullanımımız çok altında |

**Toplam: $0/ay.** Yine de:

- Yalnızca **"Always Free eligible"** shape/disk seçin; aksi halde ücret çıkar.
- Oracle, **boşta duran Always Free makinesini geri alabilir** (düşük CPU/ağ
  kullanımı 7 gün sürerse). Bu, ücretsiz katmanın bilinen riskidir. Makine geri
  alınırsa yeniden oluşturmak ~10 dakika; veriler `deploy/backup.sh` yedeğinden
  döner. Uygulama sürekli MQTT bağlantısı tuttuğu için risk düşüktür.
- Faturalandırma sayfasında **"Always Free"** etiketini kontrol edin; ücretli
  kaynak oluşturmayın.

---

## 11. Güvenlik notları

- Dışarıya açık portlar: **22 (SSH), 80, 443**. `backend` portu (8080) dışarıya
  **kapalıdır**; yalnızca Docker ağından Caddy erişir.
- TLS Let's Encrypt ile sonlanır; yanıtlara `Strict-Transport-Security` eklenir.
- `deploy/.env` → `chmod 600`; Fernet anahtarı ve eşleştirme kodu burada.
  **Asla commit etmeyin.**
- `deploy/ssh/` yerel SSH özel anahtarı için ayrılmıştır ve `.gitignore`
  içindedir. Anahtar dosyasını depoya eklemeyin; izinlerini kısıtlı tutun.
- Roborock oturumu diskte Fernet ile şifreli; parolanız saklanmaz.
- Telefon jetonu sunucuda yalnızca SHA-256 özetiyle tutulur; hız sınırı IP
  başına uygulanır ve istemcinin uydurduğu `X-Forwarded-For` yok sayılır.
- Eşleştirme yalnızca ilk kurulumda çalışır. Telefon değiştirirseniz
  `ALLOW_ADDITIONAL_PAIRING=true` → yeniden başlat → eşleştir → tekrar `false`.

---

## 12. Doğrulama durumu (dürüst not)

Bu kılavuz ve `setup.sh` **Oracle'a özel** olarak güncellendi (Security List +
`iptables` düzeltmesi), ancak gerçek bir Oracle VM'inde **çalıştırılmadı** — bu
geliştirme ortamında Oracle hesabı yok. Doğrulananlar:

- ✅ Docker Compose/Caddy yapılandırması projedeki dosyalarla uyumlu
- ✅ Betiklerin sözdizimi ve YAML geçerliliği kontrol edildi
- ✅ Oracle Ubuntu imajlarının 80/443'ü `iptables` ile kapattığı bilinen
  davranışı betikte ele alındı

Kurulumda takılırsanız `sudo docker compose logs` ve `sudo iptables -S INPUT`
çıktısını paylaşın.
