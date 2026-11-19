# Robesma — Türkçe Sesli Roborock Q7 Max Kontrolü

> **Sürüm:** 1.1.3 (`versionCode 5`) — ses tanımayı güçlendiren Google tanıyıcı
> tercihi, kısmi sonuç kurtarma ve Lottie tabanlı akıcı ses dalgası. Düğme artık
> ses seviyesiyle büyüyüp küçülmüyor; dinlerken canlı algılanan cümle gösteriliyor.
> Güncelleme, uygulamayı kaldırmadan üzerine kurulur.

Robesma, teknolojiye aşina olmayan bir kullanıcının **Roborock Q7 Max** robot
süpürgesini büyük düğmelerle veya **Türkçe sesli komutlarla** kullanmasını sağlar.
Seçmeli oda temizliği destekler: oda adları koda gömülü değildir, robottan/oturumdan
keşfedilir ve kullanıcı bunlara istediği Türkçe adı verebilir.

```
[Android telefon]  --HTTPS + Bearer jeton-->  [FastAPI + python-roborock]
  ses + büyük düğmeler                          Roborock bulutu (MQTT/RPC)
                                                       |
                                                [Q7 Max, evde]
```

---

## 1. Neler yapabilir?

| # | Türkçe komut (ses) | Uygulama karşılığı | Durum |
|---|--------------------|--------------------|-------|
| 1 | "Salonu temizle." | Seçmeli tek oda temizliği (`app_segment_clean`) | Uygulandı, mock ile test edildi |
| 2 | "Mutfağı temizle." | Seçmeli tek oda temizliği | Uygulandı, mock ile test edildi |
| 3 | "Yatak odasını temizle." | Seçmeli tek oda temizliği | Uygulandı, mock ile test edildi |
| 4 | "Şu odaları temizle: salon ve mutfak." | Çoklu oda seçmeli temizlik | Uygulandı, mock ile test edildi |
| 5 | "Bütün evi temizle." | Tam ev temizliği (`app_start`) | Uygulandı, mock ile test edildi |
| 6 | "Oturma odası hariç tüm odaları temizle." | Oda listesinden hariç tutulanlar çıkarılıp kalanlar seçmeli temizlenir (`app_segment_clean`) | Uygulandı, mock ile test edildi |
| 7 | "Robotu istasyona gönder." | Şarj istasyonuna dönüş (`app_charge`) | Uygulandı, mock ile test edildi |
| 8 | "Temizliği durdur." | Durdur (`app_stop`) | Uygulandı, mock ile test edildi |
| 9 | "Temizliğe devam et." / "Devam et." | Devam (**duraklatılmışsa veya şarj için beklerken yarım kalmış iş varsa**); oda/bölge işi `resume_segment_clean` / `resume_zoned_clean`, tam ev `app_start` | Uygulandı, mock ile test edildi |
| 10 | "Robotun durumunu söyle." | Durum + pil (TTS ile okunur) | Uygulandı, mock ile test edildi |
| 11 | "Şarjı kaç?" | Pil yüzdesi (TTS ile okunur) | Uygulandı, mock ile test edildi |
| 12 | "Yeniden haritalandır." / "Haritayı sil ve yeniden tara." | Mevcut haritayı sil (`del_map`) + hızlı haritalandırma (`app_start_build_map`), sesli onay | Uygulandı, mock ile test edildi; fiziksel olarak denenmedi |

Ek olarak: duraklatma, durum/pil yenileme, oda adı değiştirme, "Oda seç" ile
listeden seçme, haritayı silip yeniden haritalandırma ve mikrofon izni/ses tanıma kapalıysa düğmelerle kullanım.

**Şarj molası:** Pil azalınca robot kendiliğinden istasyona döner ve şarj olurken
yarım kalan işi saklar. Bu sırada "Temizliğe devam et" ya da "Devam et" derseniz
şarjın dolmasını beklemeden kaldığı yerden devam eder. Devam komutu işin türüne
göre seçilir: oda temizliği `resume_segment_clean`, bölge temizliği
`resume_zoned_clean`, tam ev `app_start`. Böylece oda temizliği sırasında yarıda
kalan iş, sıfırdan tam ev temizliğine dönüşmez. Robot boştayken (yarım iş yokken)
aynı komut yeni bir temizlik başlatmaz; güvenlik için reddedilir.

> **Önemli:** Gerçek hesapla yalnızca **okuma** doğrulaması yapılmıştır (durum, pil,
> harita ve oda listesi). Fiziksel temizlik ve harita silme/yeniden haritalandırma
> komutları **test edilmemiştir**. Tüm otomatik testler mock/fake cihazlarla yapılır.
> Bkz. bölüm 10.

---

## 2. Neden bu mimari?

- `python-roborock` (sürüm **7.13.0**) Q7 Max'in kullandığı V1 protokolünü, oda
  haritasını ve `app_segment_clean` komutunu destekler; ancak Python 3.11+ ister ve
  Kotlin/Android içinde çalışmaz.
- Resmî ve kararlı bir Roborock geliştirici API'si yoktur. Protokol tersine
  mühendislikle bulunmuştur.
- Bu yüzden **küçük bir Python arka ucu** (FastAPI + python-roborock) ev dışında
  (ücretsiz bulut VM / VPS) çalışır; Android uygulaması ona HTTPS ile bağlanır.
- Evde sürekli açık bilgisayar **gerekmez**. Arka uç tek küçük makinede çalışır.
- Ayrıntılı gerekçe ve aşamalar: [`ROADMAP.md`](ROADMAP.md).

---

## 3. Depo yapısı

```
robesma/
  README.md                 Bu dosya
  ROADMAP.md                Yol haritası, protokoller, aşama durumu
  backend/                  FastAPI + python-roborock
    app/                    config, errors, security, db, models,
                            turkish, roborock_service, main
    tests/                  48 pytest testi (mock/fake)
    requirements.txt        requirements-dev.txt  pytest.ini
    Dockerfile              .env.example
  deploy/                   Ücretsiz sunucu kiti (Oracle Always Free)
    KURULUM.md              Adım adım kurulum (Oracle, $0)
    KURULUM-GCP.md          Alternatif: Google Cloud e2-micro (~$3,65/ay)
    docker-compose.yml      backend + caddy (HTTPS, kalıcı disk)
    Caddyfile               Let's Encrypt + ters vekil
    setup.sh                Tek komut kurulum (Docker, swap, iptables/ufw, DuckDNS)
    backup.sh               Tutarlı SQLite yedeği
  android/                  Kotlin Android uygulaması
    app/src/main/java/com/robesma/app/
      MainActivity.kt       Ana ekran (düğmeler + ses)
      SetupActivity.kt      Kurulum sihirbazı (eşleştirme + giriş)
      net/                  ApiClient, SecureStore, modeller
      voice/                TextNormalizer, RoomMatcher, VoiceCommandParser
    app/src/test/java/...   46 Kotlin birim testi
    gradlew / gradlew.bat   Gradle wrapper (8.7)
    local.properties        (yerel, commit edilmez)
```

---

## 4. Güvenlik ve kimlik bilgisi yönetimi (protokol)

- Kaynak kodda **hiçbir parola, jeton veya API anahtarı yoktur**.
- `.env` ve veritabanı **asla commit edilmez**; `.gitignore` kapsar.
- **APK içinde gömülü ortak sır yoktur.** Telefon, tek seferlik `PAIRING_CODE` ile
  eşleşir ve kendisine özel 256-bit jeton alır. Sunucuda jetonun SHA-256 özeti tutulur.
- Roborock `UserData` (erişim jetonları) sunucuda `APP_ENCRYPTION_KEY` ile
  **Fernet/AES şifreli** saklanır. Roborock **parolası hiç saklanmaz**; giriş, e-postaya
  gönderilen kod ile yapılır.
- Android jetonu **Android Keystore** ile şifrelenmiş paylaşımlı tercihlerde saklanır
  (`EncryptedSharedPreferences`); `allowBackup=false`.
- Tüm uzak trafik HTTPS'tir; Android üretimde cleartext'i reddeder (yalnızca
  `10.0.2.2`, `127.0.0.1`, `localhost` istisnadır).
- Eşleştirme ve giriş uçlarında hız sınırı, tüm uçlarda istek doğrulama ve zaman aşımı
  vardır. Günlüklerde e-posta/jeton/kod bulunmaz.

### İlk eşleştirmeden sonra yeni telefon ekleme

Varsayılan olarak yalnızca **ilk** eşleştirmeye izin verilir. Yeni bir telefon
eklemek için sunucuda `ALLOW_ADDITIONAL_PAIRING=true` yapıp yeni telefonu eşleştirin,
sonra tekrar `false` yapın.

### Kaybolan telefon / jeton sıfırlama

1. Sunucuda `ALLOW_ADDITIONAL_PAIRING=true` yapın ve arka ucu yeniden başlatın.
2. Yeni telefonda uygulamayı kurun, `PAIRING_CODE` ile eşleştirin.
3. Eski jetonu geçersiz kılmak için Roborock hesabını etkilemeden, eski kayıtları
   silmek isterseniz `data/robesma.db` içindeki `installations` tablosunu temizleyin
   (ya da arka ucu sıfırlayın) ve `ALLOW_ADDITIONAL_PAIRING` değerini `false` yapın.

> Uygulamayı kaldırıp yeniden kurarsanız jeton silinir. `ALLOW_ADDITIONAL_PAIRING=true`
> iken aynı **sunucu adresi + `PAIRING_CODE`** ile yeniden eşleştirmek yeterlidir;
> Roborock e-posta girişi tekrarlanmaz, çünkü sunucudaki oturum korunur.

---

## 5. Windows'ta arka ucu çalıştırma

Gereksinim: **Python 3.11+** (bu proje 3.12.10 ile test edildi).

```powershell
cd backend

# 1) Sanal ortam ve bağımlılıklar
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install --upgrade pip
.\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt

# 2) Gizli değerleri üret (.env dosyasına yazın, commit ETMEYİN)
.\.venv\Scripts\python.exe -c "import secrets; print('PAIRING_CODE=' + secrets.token_urlsafe(24))"
.\.venv\Scripts\python.exe -c "from cryptography.fernet import Fernet; print('APP_ENCRYPTION_KEY=' + Fernet.generate_key().decode())"
Copy-Item .env.example .env
# .env dosyasını açıp yukarıdaki iki değeri yapıştırın.

# 3) Gizli değerler .env dosyasından otomatik okunur (bkz. app/config.py).
#    Kabukta ayrıca tanımlamanız gerekmez.

# 4) Çalıştır (Windows dahil her yerde aynı komut)
.\.venv\Scripts\python.exe run_server.py
```

> **Windows'ta `uvicorn` komutunu doğrudan kullanmayın.** Uvicorn Windows'ta
> varsayılan olarak `ProactorEventLoop` oluşturur; `add_reader`/`add_writer`
> desteklemediği için `aiomqtt`/`paho-mqtt` (yani robotun MQTT bağlantısı)
> `NotImplementedError` ile düşer ve robot "çevrimdışı" görünür.
> `run_server.py`, `app/loop.py` içindeki seçici döngüyü kullanır.
> Eşdeğer komut satırı: `python -m uvicorn app.main:create_app --factory --host 0.0.0.0 --port 8080 --loop app.loop:loop_factory`
> (Linux/Docker'da varsayılan döngü zaten seçici olduğu için sorun çıkmaz.)

Test:

```powershell
cd backend
.\.venv\Scripts\python.exe -m pytest
```

> Not: `.env` dosyası `app/config.py` tarafından otomatik okunur; aynı isimli
> ortam değişkeni varsa kabuktaki değer kazanır. Uygulama **eksik/geçersiz
> ayarla başlamaz** (güvenli varsayılan).

### Docker

```powershell
cd backend
docker build -t robesma .
docker run --rm -p 8080:8080 `
  -e APP_ENCRYPTION_KEY="<anahtar>" `
  -e PAIRING_CODE="<kod>" `
  -e APP_ENV=production `
  -v robesma_data:/data robesma
```

### Oracle Cloud Always Free ($0, önerilen barındırma)

- **$0/ay**: 2× AMD micro VM (1/8 OCPU, 1 GB RAM), 200 GB'a kadar disk,
  **genel IPv4 dahil**, ayda 10 TB çıkış trafiği.
- Hazır kit: [`deploy/KURULUM.md`](deploy/KURULUM.md) — VM oluşturma, Security
  List, DuckDNS, SSH anahtarı, tek komut kurulum, yedek ve sorun giderme.
  Yerel özel SSH anahtarı `deploy/ssh/` altında tutulabilir; bu klasör
  `.gitignore` ile depo dışında bırakılmıştır.
- Oracle'ın Ubuntu imajları 80/443'ü `iptables` ile kapatır; `deploy/setup.sh`
  bu izinleri otomatik ekler ve kalıcı kaydeder.
- **Gerçek VM'de doğrulandı (2026-10-20):** Ubuntu 24.04
  (`VM.Standard.E2.1.Micro`) üzerinde `deploy/setup.sh` çalıştı;
  `https://robesma.duckdns.org/` Let's Encrypt sertifikasıyla
  `200 {"ok":true,...}`, korumalı uç jetonsuz `401`, backend `healthy`,
  yalnızca 80/443 yayında, 1 GB swap etkin.
- **Bilinçli risk:** Oracle, boşta duran Always Free makinesini geri alabilir
  (düşük CPU/ağ kullanımı 7 gün sürerse). Makine geri alınırsa ~10 dakikada
  yeniden kurulur; veriler `deploy/backup.sh` yedeğinden döner.

### Google Cloud e2-micro (~$3,65/ay, alternatif)

- **e2-micro** (1 GB RAM) + **30 GB disk** ücretsiz katmanda çalışır
  (`us-west1`, `us-central1`, `us-east1`). Evde bilgisayar gerekmez.
- **Dış IPv4 ücretsiz değildir:** VM'e bağlı IP **$0.005/saat ≈ $3,65/ay**
  (ücretsiz kota yalnızca 1 saat/ay). Yani toplam maliyet ~$3,65/ay.
- Hazır kit: [`deploy/KURULUM-GCP.md`](deploy/KURULUM-GCP.md).
- **Kalıcı disk zorunlu**: SQLite veritabanı ve şifreli Roborock oturumu Docker
  volume'unda tutulur (`DATABASE_PATH=/data/robesma.db`). Ücretsiz PaaS'ların
  çoğu (ör. Render) kalıcı disk vermez; bu yüzden küçük bir VM kullanılır.
- **Tek worker** çalıştırın (imajda varsayılan): komut kilidi ve oturum bellekte
  tutulur.
- HTTPS'i **Caddy** üstlenir: ücretsiz DuckDNS alan adı + otomatik Let's Encrypt
  sertifikası. Android üretim sürümü cleartext trafiği reddeder.
- Fly.io yeni hesaplarda ücretsiz değil (~$2–3/ay); aynı Docker imajı orada da
  çalışır.

### Maliyet ve sürekli açık olma

| Kalem | Gereksinim | Yaklaşık maliyet |
|-------|-----------|------------------|
| Küçük bulut makinesi | Sürekli açık, düşük trafik | **$0** (Oracle Always Free / GCP e2-micro) |
| Kalıcı disk | Birkaç GB | **$0** (Always Free / ücretsiz katman) |
| Genel IPv4 (HTTPS için zorunlu) | 1 adet | **$0** (Oracle'da dahil; GCP'de ~$3,65/ay) |
| Ev içi ek bilgisayar | **Gerekmez** | — |

### Resmî olmayan protokolün riskleri

- Roborock istemci/sunucu tarafını değiştirirse `python-roborock` geçici olarak
  bozulabilir. Sürüm **sabitlendi** (`python-roborock==7.13.0`); güncelleme gerekirse
  kontrollü yapılmalı.
- Hesap güvenliği: Uygulama, Roborock hesabınıza sizin adınıza erişir. Parolanız
  saklanmaz; ancak hesabınızın kullanım koşullarını ve iki adımlı doğrulama
  ayarlarınızı gözden geçirin.
- Barındırma sağlayıcınızın ve ağınızın güvenliğinden siz sorumlusunuz.

---

## 6. Android uygulamasını derleme ve kurma

Gereksinim: **Android SDK** (platform 34, build-tools), **JDK 17**.
Proje, Android Studio **2024.1.1 (Koala)** ile uyumlu olacak şekilde AGP **8.5.2**,
compileSdk/targetSdk **34** kullanır. Desteklenen en düşük sürüm **Android 6.0
(API 23)**; güvenli jeton saklama (`EncryptedSharedPreferences`/Keystore) bu
sürümden itibaren çalışır.

```powershell
cd android

# SDK yolunu yazın (commit etmeyin)
"sdk.dir=C:/Users/<kullanıcı>/AppData/Local/Android/Sdk" | Set-Content local.properties

# JAVA_HOME = Android Studio'nun JDK'si
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"

# Birim testleri
.\gradlew.bat testDebugUnitTest

# APK üret
.\gradlew.bat assembleDebug
# Çıktı: app\build\outputs\apk\debug\app-debug.apk
```

Telefona kurma:

```powershell
# Telefonda Geliştirici Seçenekleri + USB hata ayıklama açık olmalı
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

**Güncelleme yaparken uygulamayı kaldırmayın.** Yeni APK'yı mevcut uygulamanın
**üzerine** kurun: `adb install -r ...` veya APK dosyasına dokunup **Güncelle**'yi
seçin. Böylece sunucu adresi, jeton ve Roborock oturumu korunur; yeniden kurulum
gerekmez. Her sürümde `versionCode` artırılır (bu sürüm: `versionCode 5`,
`versionName 1.1.3`).

- Aynı paket adı (`com.robesma.app`) ve **aynı imza anahtarı** kullanılmalıdır.
  Debug APK'lar aynı bilgisayarda aynı debug anahtarıyla imzalandığı sürece
  birbirinin üzerine kurulabilir. Debug'dan release'e geçerken imza değişir; bu
  durumda Android kaldırmayı zorunlu tutar.
- **Kaldırırsanız** Android uygulamanın özel verilerini (sunucu adresi + jeton) ve
  Keystore anahtarını siler. Jetonu uygulama içinde "yerelde" tutmak bunu
  engellemez; kaldırma sonrası yeniden eşleştirme gerekir. Otomatik bulut yedeği
  bilinçli olarak kapalıdır (`android:allowBackup="false"`), çünkü jetonun
  cihaz dışına çıkması istenmez.

Alternatif: Android Studio ile `android/` klasörünü açıp **Run** deyin.

Yayın (imzalı) sürüm için `assembleRelease` çalışır ve küçültülmüş bir APK üretir;
mağazaya yüklemek için `app\build.gradle.kts` içine kendi `signingConfig`'inizi
eklemeniz gerekir. Mevcut çıktı `app-release-unsigned.apk` olarak imzasızdır.

### Android Studio ile açma

1. Android Studio'da **File → Open** deyin.
2. Depo kökünü değil, **`android` klasörünü** seçin
   (`C:\Users\enesakin\Desktop\robesma\android`). Gradle ayarları orada.
3. **Settings → Build, Execution, Deployment → Build Tools → Gradle** bölümünde
   *Gradle JDK* olarak **Embedded JDK 17** (JetBrains Runtime) seçin.
4. **Sync Project with Gradle Files** (fil düğmesi). Proje AGP 8.5.2 / Gradle 8.7
   kullanır ve Android Studio 2024.1.1 (Koala) ile uyumludur.
5. Telefonu USB ile bağlayıp **Run ▶** deyin. `adb devices` cihazı görmelidir.

> **Ses testi için gerçek telefon önerilir.** Emülatörlerde Türkçe (`tr-TR`) çevrimdışı
> ses tanıma çoğu zaman yüklü olmaz; düğmeler her yerde çalışır.

### Telefonla evdeki bilgisayara bağlanma (yerel test)

- `debug` sürümü, yalnızca geliştirme için cleartext HTTP'ye izin verir
  (`app/src/debug/res/xml/network_security_config.xml`). `release` sürümü HTTPS ister.
- Bilgisayarda arka ucu başlatın (yukarıdaki komut `0.0.0.0:8080` dinler).
- Telefon ve bilgisayar **aynı Wi-Fi'de** olmalı. Uygulamada sunucu adresi olarak
  bilgisayarın yerel IP'sini yazın, örn. `http://192.168.1.16:8080`.
- Windows Güvenlik Duvarı 8080 portunu engellerse izin verin.
- Emülatör kullanıyorsanız adres `http://10.0.2.2:8080` olmalıdır.
- Ev dışından/HTTPS ile kullanım için arka ucu ücretsiz bir bulut VM'ine kurun
  (bkz. bölüm 5 ve [`deploy/KURULUM.md`](deploy/KURULUM.md)); `https://...` adresini girin.

---

## 7. İlk kurulum (telefonda)

Uygulama ilk açılışta sizi **Kurulum** ekranına götürür:

1. **Sunucu adresi**: arka ucun HTTPS adresi (örn. `https://ornek.duckdns.org`).
   Yerel test için `http://10.0.2.2:8080` (yalnızca emülatör) kullanılabilir.
2. **Eşleştirme kodu**: sunucudaki `PAIRING_CODE`. Telefon buna karşılık kendine özel
   bir jeton alır (bir daha gösterilmez).
3. **Roborock e-posta adresi** → "Kod gönder" → e-postaya gelen kodu yaz → "Girişi tamamla".
   Şifre istenmez ve saklanmaz.
4. "Robotu bul ve odaları getir" ile robotun görüldüğünü ve odaların geldiğini doğrulayın.
5. "Başla" → ana ekran.

### Ana ekran

- Üstte renkli durum noktası, **durum**, **pil yüzdesi ve pil çubuğu**.
- Büyük **"Konuş"** düğmesi (Türkçe `tr-TR`). Dinlerken üstteki Lottie dalgası
  ses seviyesiyle yükselir; **düğme sabit kalır**, büyüyüp küçülmez. Algılanan cümle
  alttaki kartta canlı olarak görünür. "Dinliyorum…" / "Anlaşılıyor…" durumları
  yazıyla da belirtilir. Telefonda tam Google ses tanıma servisi varsa uygulama
  onu tercih eder; iki kez `ERROR_NO_MATCH` veya dil desteklenmiyor hatası
  alınırsa varsayılan tanıyıcıya döner. Tanıyıcı yalnızca kısmi sonuç döndürüp
  `ERROR_NO_MATCH` verirse son kısmi cümle komut olarak değerlendirilir.
- Robottan gelen odalar için otomatik oluşan **oda düğmeleri**.
  Bir odaya **uzun basarak** istediğiniz Türkçe adı verebilirsiniz.
- **Tüm evi temizle**, **Oda seç**, **Yenile**,
  **İstasyona dön**, **Duraklat**, **Devam et**, **Durdur**,
  **Yeniden haritalandır** (haritayı siler; sesli onay ister), **Ayarlar**.
- **Sesli onay yalnızca yeniden haritalandırmada:** Haritayı silen bu işlem geri
  alınamadığı için uygulama “evet”/“hayır” diye sorar. Onay duyulmazsa veya cevap
  gelmezse işlem **başlatılmaz**. Telefonda ses tanıma, mikrofon izni ya da Türkçe
  TTS yoksa erişilebilirlik için okunabilir onay diyaloğu gösterilir. Temizlik
  komutları (tüm ev, “hariç” ve oda seçimi) söylendiği veya düğmeye basıldığı anda
  başlar; ikinci bir onay istenmez.
- Arayüz Material 3 renk paleti ve simgeler kullanır; telefonun **açık/koyu temasına**
  uyum sağlar. Durum noktası yeşil (temizlik), sarı (duraklatıldı), kırmızı (hata),
  turkuaz (şarj/istasyonda) veya gri (çevrimdışı) olur.

### Uygulama kilidi

- Uygulama **ilk açılışta** ve arka planda **5 dakikadan uzun** kaldıktan sonra
  açıldığında kilit ister. Ekran döndürme gibi yeniden oluşturmalarda sormaz.
- Parmak izi kayıtlıysa parmak izi; yoksa telefonun **desen/PIN/parolası** kullanılır.
- Telefonda ekran kilidi yoksa uygulama kilidi de devre dışıdır.
- Bu bir **çocuk kilidi**dir: meraklı bir aile üyesinin uygulamayı açıp robotu
  çalıştırmasını engeller; telefonun PIN'ini bilen birine karşı ek güvenlik iddiası yoktur.

---

## 8. Komut ayrıştırma nasıl çalışır?

- Tamamen **deterministik**, LLM'siz; yalnızca tanımlı eylemleri üretebilir.
- Türkçe küçük harf, aksan sadeleştirme (ı/İ/ş/ğ/ü/ö/ç), kesme işareti ve noktalama
  temizliği, boşluk sadeleştirme.
- Oda eşleme: yalnızca robottan gelen oda adları kullanılır; `salon/salonu`,
  `mutfak/mutfağı` (k→ğ), `çocuk/çocuğu` gibi ekler desteklenir; virgül/`ve`/`ile` çoklu
  oda ayırır.
- **Tahmin yok:** Bir söz birden çok odaya uyarsa veya hiçbir odaya uymazsa uygulama
  seçim diyaloğu gösterir.
- Örnekler: "salonu süpür", "mutfağı temizle lütfen", "tüm evi süpür", "şarja git",
  "kaldığı yerden devam", "temizliğe devam et", "devam et", "pili kaç",
  "robot ne yapıyor", "yeniden haritalandır",
  "haritayı sil ve yeniden tara", "hızlı haritalandırma başlat",
  "oturma odası hariç tüm odaları temizle", "salon ve mutfak dışında tüm evi temizle".
- **Hariç tutma:** "X hariç tüm odaları/evi temizle" ve "X dışında..." kalıpları
  desteklenir. Hariç tutulan oda, robotun gerçek oda listesiyle eşleştirilir; API'ye
  kalan odaların kimlikleri gönderilir. Oda adı bilinmiyorsa veya birden çok odaya
  uyuyorsa tahmin yürütülmez ve temizlik başlatılmaz.

---

## 9. Güvenilirlik ve hata durumları

| Durum | Davranış |
|-------|----------|
| Robot çevrimdışı | "Robot çevrimiçi değil..." mesajı; komut gönderilmez |
| Oturum süresi bitti | "Yeniden giriş yapın"; Kurulum ekranı açılır |
| Harita/oda yok | "Oda listesi alınamadı" + tam ev alternatifi |
| Bilinmeyen oda | Seçim diyaloğu; asla tahminle temizlik başlatılmaz |
| Robot meşgul / komut sürüyor | Cihaz başına kilit; "Robot şu anda meşgul" |
| Yeniden haritalandırma sırasında robot çalışıyor | Komut gönderilmez; önce durdurup beklemesi söylenir |
| Harita silme desteklenmiyor | Hızlı haritalandırma yine başlatılır; mesajda haritanın silinemediği belirtilir |
| Harita silindi, haritalandırma başlamadı | `REMAP_PARTIAL`: açık uyarı + Roborock uygulamasından yeniden başlatma önerisi |
| Zaten şarjda/istasyonda | Komut gönderilmez, "zaten istasyonda" denir |
| Zaten duraklatılmış | "Devam et" güvenle çalışır |
| Şarjda, yarım kalmış temizlik | "Devam et" şarjın dolmasını beklemeden işi sürdürür; yarım iş yoksa komut reddedilir |
| Sesli onay gelmez (yeniden haritalandırma) | "Onay alamadım. İşlem yapılmadı." denir; harita işlemi başlatılmaz |
| Sesli onay yanlış anlaşılır | Bir kez daha sorulur; yine anlaşılmazsa işlem yapılmaz |
| Yinelenen dokunuş | İşlem sürerken tüm düğmeler devre dışı |
| Temizlik sürerken yeni oda komutu | 409: "Robot zaten temizlik yapıyor. Yeni bir temizlik için önce durdurun." |
| Uygulama kendi sesli yanıtını duyması | Mikrofon açılırken TTS susturulur ve kısa bir bekleme eklenir; sesli yanıt tekrar komut olarak algılanmaz |
| İnternet/arka uç yok | "Sunucuya ulaşılamıyor..." |
| Mikrofon izni yok | Uygulama çalışır; düğmeler kullanılabilir |
| Ses tanıma kapalı | "Bu telefonda sesli tanıma kapalı" |
| Ses tanıma sürekli "Sizi anlayamadım" diyor | Telefonun varsayılan tanıyıcısı Türkçe'yi iyi desteklemiyor olabilir | Uygulama Google tanıyıcıyı tercih eder; güncel Google uygulaması ve Türkçe dil paketini kontrol edin; `adb logcat -s RobesmaVoice` ile tanıyıcı/hata kodunu görün |
| "Türkçe ses tanıma desteği yok" | Telefonda Türkçe dil paketi yok | Google uygulaması → Ayarlar → Ses ve sesli arama → Diller → Türkçe indirin |
| Desteklenmeyen komut | Eylem üretilmez; yalnızca izin verilen eylemler |

**Kabul ≠ doğrulama:** Arka uç, komut gönderildikten sonra durumu yeniden okur.
`accepted` (robot kabul etti) ile `verified` (yeni durum doğrulandı) ayrıdır. HTTP 200
tek başına "temizlik başladı" anlamına gelmez.

Kullanıcıya gösterilen metinler eyleme özeldir: "Mutfak ve Salon temizleniyor.",
"Tüm ev temizleniyor.", "Robot istasyona dönüyor." gibi. Teknik "robota ulaştı /
doğrulandı" ifadeleri arayüzde kullanılmaz; doğrulama durumu durum kartından izlenir.
Komut henüz doğrulanmadıysa "temizlik komutu gönderildi" gibi daha ölçülü bir cümle
kullanılır.

---

## 10. Testler ve doğrulama durumu

### Komutlar

```powershell
# Arka uç (54 test)
cd backend
.\.venv\Scripts\python.exe -m pytest

# Android birim testleri (69 test)
cd ..\android
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest
```

### Kapsam

- **Arka uç (54):** eşleştirme, geçersiz/eksik jeton, ikinci eşleştirmenin kilitli
  olması, çıkış, durum/pil, dinamik odalar, oda adı, tüm komutlar, hata eşlemesi
  (401/403/409/422/502/503/504), şifreli oturum, Q7 önceliği, belirsiz cihaz,
  oturum süresi, zaman aşımı, çevrimdışı, sınırlandırılmış cihaz keşfi
  (`ROBOROCK_CONNECT_TIMEOUT`), olay döngüsü fabrikası (Windows Proactor regresyonu),
  harita silme + hızlı haritalandırma sırası, haritasız/eksik harita durumu,
  harita silme desteklenmezse devam, kısmi başarısızlık (`REMAP_PARTIAL`),
  kullanıcı dostu başarı mesajları (teknik "doğrulandı" ifadeleri yok).
- **Android (69):** Türkçe normalleştirme (4), oda eşleme (9: ekler, k→ğ, çoklu
  kelime, çoklu oda, belirsizlik, özgüllük), komut ayrıştırma (35: 12 zorunlu komut +
  varyantlar + hata durumları + gerçek robot oda adları + "hariç/dışında" kalıpları),
  sesli onay ayrıştırma (5: evet/hayır, karışık cevap, ilgisiz ve olumsuz cevaplar),
  uygulama kilidi (9: ekran kilidi yok, soğuk açılış, 5 dk sınırı, kısa/uzun arka plan,
  dönüşte zamanlayıcı temizliği), oda adı birleştirme (4: tek/iki/üç/boş oda), ses
  seviyesi RMS eşlemesi (3: alt/orta/üst aralık).

### Test edilen (mock/fake ile)

- Tüm Türkçe komutların ayrıştırılması ve doğru eyleme eşlenmesi.
- Oda eşleme, çoklu oda, bilinmeyen oda, belirsiz oda.
- Eyleme özel kullanıcı mesajları ve oda adı birleştirme (tek/iki/üç oda).
- Arka uç API sözleşmesi, kimlik doğrulama, hız sınırı, hata zarfları.
- Komut katmanı: `app_segment_clean` parametreleri, `app_start`, `app_charge`,
  `app_pause`, `app_stop`, `del_map` + `app_start_build_map`.
- Harita yenileme: mevcut harita kimliğiyle silme, harita yoksa yalnızca hızlı
  haritalandırma, silme desteklenmezse devam, silme sonrası başarısızlıkta
  `REMAP_PARTIAL`, özel oda adlarının temizlenmesi, durum 29 doğrulaması.
- Kabul/doğrulama ayrımı, doğrulama gecikmesi, çevrimdışı, oturum süresi, meşgul robot.
- Şifreli depolama (Fernet) ve jeton özeti.
- Olay döngüsünün `add_reader`/`add_writer` desteklemesi (Windows'ta robot
  bağlantısını kıran hata için regresyon testi).
- Android emülatöründe yeni ses paneli: Lottie dalgasının yüklenmesi, Türkçe
  dil desteği olmayan emülatörde özel hata mesajı, düğmenin sabit yerleşimi;
  temizlik komutu gönderilmedi.

### Gerçek hesapla **canlı doğrulanan** noktalar (yalnızca okuma)

- Gerçek Roborock hesabına e-posta + kod ile giriş (`request-code`, `verify-code`).
- Oturum saklama/geri yükleme ve cihaz seçimi (Q7 Max, V1 protokolü).
- Durum okuma: `Şarj oluyor`, pil `100`, istasyonda.
- Oda listesi: gerçek segment kimlikleri (16–20) ve robotun haritasındaki adlar.
- Q7 Max `quick_map_builder` özelliğinin desteklendiği (`True`) ve geçerli harita
  kimliğinin (`map_flag = 0`) olduğu canlı okundu.

> Bu doğrulama **hiçbir temizlik komutu göndermeden** yapıldı; yalnızca durum ve
> oda okundu.

### Gerçek cihazda **doğrulanmayan** noktalar

- Fiziksel temizlik komutları: oda temizliği, tam ev, istasyona dön, duraklat,
  devam, durdur (yanlışlıkla robotu çalıştırmamak için gönderilmedi).
- Fiziksel harita yenileme: `del_map` ile haritanın gerçekten silinmesi,
  `app_start_build_map` parametreleri/gecikmesi ve yeni haritanın eskisinin yerine
  geçmesi. Bu komutlar robotu hareket ettireceği ve haritayı sileceği için
  denenmedi; yalnızca destek bayrağı okundu.
- Komut doğrulama gecikmelerinin gerçek zamanlaması.
- Telefonda gerçek `tr-TR` ses tanıma ve TTS çıktısı.
- Gerçek telefonda Google tanıyıcı tercihinin ve `ERROR_NO_MATCH` sırasında kısmi
  sonuçtan kurtarmanın çalışması.
- Gerçek telefonda Lottie dalgasının mikrofon seviyesine tepkisi ve canlı ara
  metnin (`onPartialResults`) görünmesi. Emülatörde dinleme durumu ve animasyon
  görüldü; gerçek mikrofon sesiyle ölçülmedi.
- Bulut sunucusuna telefonla eşleştirme ve uçtan uca kullanım: sunucu canlı ve
  HTTPS doğrulandı, ancak telefon eşleştirmesi henüz yapılmadı.
- Q7 Max dışındaki modeller.

> Hiçbir otomatik test fiziksel temizlik başlatmaz. Canlı denemeler yalnızca siz
> kendi hesabınızı ve robotunuzu bağladığınızda yapılır.

---

## 11. Sorun giderme

| Belirti | Olası neden | Çözüm |
|---------|-------------|-------|
| "Sunucuya ulaşılamıyor" | Adres yanlış / arka uç kapalı | Adresi (`http://10.0.2.2:8080` veya LAN IP) ve çalışan sunucuyu kontrol edin |
| "Sunucu zamanında yanıt vermedi" | Robot çevrimdışı / bulut yavaş | Robotun açık ve Wi-Fi'de olduğunu doğrulayıp tekrar deneyin |
| Durum hiç yüklenmiyor, logda `add_reader ... NotImplementedError` | Windows'ta ProactorEventLoop | `run_server.py` ile başlatın (bkz. bölüm 5) |
| "Eşleştirme kodu geçersiz" | Kod yanlış | `.env`/sunucudaki `PAIRING_CODE` ile aynı olmalı |
| "Eşleştirme kapalı" | Zaten eşleştirilmiş | `ALLOW_ADDITIONAL_PAIRING=true` yapın |
| "Robot çevrimiçi değil" | Robot kapalı/ağ yok | Robotu ve Wi-Fi'yi kontrol edin |
| "Oda listesi alınamadı" | Harita yok | Roborock uygulamasından harita oluşturun |
| "Yeniden haritalandır" reddedildi | Robot temizlik yapıyor/duraklatılmış/meşgul | Önce **Durdur**; robot boşta veya istasyondayken tekrar deneyin |
| "Mevcut harita silinemedi" | Firmware `del_map` desteklemiyor | Hızlı haritalandırma yine başlar; yeni harita eskisinin yerine geçer |
| "Harita silindi ancak..." | Silme sonrası haritalandırma başlamadı | Roborock uygulamasından hızlı haritalandırma başlatın |
| Oda adları tuhaf görünüyor | Ad robotun kendi haritasından gelir | Oda düğmesine **uzun basıp** istediğiniz adı verin |
| "Bu robotu bulamadı" | Birden fazla süpürge | `ROBOROCK_DEVICE_NAME` ayarlayın |
| Oturum sık bitiyor | Roborock oturumu | Ayarlar'dan tekrar giriş yapın |

---

## 12. Doğrulanmış kütüphane sözleşmesi (özet)

`python-roborock 7.13.0` kaynağından doğrulandı:

| İşlev | Kullanım |
|-------|----------|
| Giriş | `RoborockApiClient(email).request_code()` → `code_login(code)` |
| Cihaz keşfi | `create_device_manager(UserParams(...)).get_devices()` |
| Durum/pil | `device.v1_properties.status.refresh()` |
| Odalar | `device.v1_properties.rooms.refresh()` |
| Oda temizliği | `command.send(APP_SEGMENT_CLEAN, params=[{"segments":[...],"repeat":1}])` |
| Tam ev | `command.send(APP_START)` |
| İstasyona dön | `command.send(APP_CHARGE)` |
| Duraklat | `command.send(APP_PAUSE)` |
| Devam | `RESUME_SEGMENT_CLEAN` (oda), `RESUME_ZONED_CLEAN` (bölge) veya `APP_START` (tam ev); yalnızca yarım iş varsa |
| Durdur | `command.send(APP_STOP)` |

Q7 Max, V1 protokolüdür (`pv = "1.0"`, `device.v1_properties` dolu). B01 Q7
modelleri harita/oda yolunda farklıdır ve bu proje V1 yolunu kullanır.

---

## 13. Üçüncü taraf bileşenler ve lisanslar

- **Lottie for Android** (`com.airbnb.android:lottie:6.6.2`) — Apache License 2.0.
  Ses dalgası animasyonunu yumuşak ve düşük CPU ile oynatmak için kullanılır.
  Kaynak: <https://github.com/airbnb/lottie-android>
- **"voice_wave"** animasyonu — **youngjun kim** tarafından LottieFiles'ta
  yayımlandı, Lottie Simple License kapsamında kullanılıyor.
  Kaynak: <https://lottiefiles.com/free-animation/voice-wave-JKvaPZwnxw>
  Animasyon dosyası: `android/app/src/main/res/raw/voice_wave.json`.
