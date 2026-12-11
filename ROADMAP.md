# Robesma — Geliştirme Yol Haritası ve Protokolleri

> Bu dosya projenin tek doğruluk kaynağıdır (single source of truth). Her aşama sonunda
> **Aşama Durumu**, **Doğrulama Notları** ve **Değişiklik Günlüğü** bölümleri güncellenir.

Son güncelleme: 2026-10-21

---

## 1. Ürün hedefi

Türkçe konuşan, teknolojiye aşina olmayan bir kullanıcının Roborock Q7 Max robot
süpürgesini büyük ekran düğmeleri veya Türkçe sesli komutlarla kullanabilmesi.

Desteklenen komutlar:

| # | Komut | Eylem |
|---|-------|-------|
| 1 | "Salonu temizle" | Tek oda seçmeli temizlik |
| 2 | "Mutfağı temizle" | Tek oda seçmeli temizlik |
| 3 | "Yatak odasını temizle" | Tek oda seçmeli temizlik |
| 4 | "Şu odaları temizle: salon ve mutfak" | Çoklu oda seçmeli temizlik |
| 5 | "Bütün evi temizle" | Tam ev temizliği |
| 6 | "Robotu istasyona gönder" | Şarj istasyonuna dönüş |
| 7 | "Temizliği durdur" | Temizliği bitir |
| 8 | "Temizliğe devam et" / "Devam et" | Duraklatılmış veya şarj molasındaki yarım temizliği, işin türüne uygun komutla sürdür |
| 9 | "Robotun durumunu söyle" | Durum + pil bildirimi |
| 10 | "Şarjı kaç?" | Pil yüzdesi bildirimi |
| 11 | "Yeniden haritalandır" / "Haritayı sil ve yeniden tara" | Haritayı sil + hızlı haritalandırma (onaylı) |

Oda adları koda gömülmez. Segment kimlikleri cihazdan/oturumdan keşfedilir; kullanıcı
bunlara Türkçe kolay adlar atar. Her komutta "gönderildi" ile "doğrulandı" ayrılır.

---

## 2. Mimari kararı

### Seçilen: B — Android (Kotlin) + küçük Python FastAPI arka ucu

```
[Android / Kotlin]  --HTTPS + Bearer token-->  [FastAPI / python-roborock]
   ses + büyük düğmeler                         Roborock bulutu (MQTT/RPC)
                                                          |
                                                   [Q7 Max, evde]
```

**Neden bu seçenek?**

- `python-roborock` güncel sürümü (7.13.0) Python 3.11+ ister ve Q7 Max'in kullandığı
  V1 protokolünü, oda haritasını ve `app_segment_clean` komutunu destekler.
- Python kütüphanesi doğrudan Kotlin/Android içinde çalıştırılamaz. Kotlin'e protokol
  portu (AES/MQTT/Hawk login) yüksek riskli, bakımı zor ve doğrulanması pahalı olurdu.
- Telefon içine gömülü Python (Chaquopy) ağır yerel bağımlılıklar (pycryptodome,
  protobuf, aiohttp) ve APK boyutu/kararlılık riski getirir. Kanıtlanmış kütüphaneyi
  sunucuda çalıştırmak daha güvenilir.
- Evde sürekli açık bilgisayar gerekmez. Arka uç ev dışında (Fly.io / VPS) çalışır.
- Resmî, herkese açık ve kararlı bir Roborock geliştirici API'si yoktur. Kullanılan
  protokol tersine mühendislikle bulunmuştur; Roborock istemci/sunucu değişiklikleri
  entegrasyonu bozabilir. Hesap güvenliği açısından Roborock hesabına uygulama
  üzerinden erişilir; parola saklanmaz, yalnızca oturum verisi şifreli saklanır.

### Reddedilen alternatifler

| Alternatif | Neden seçilmedi |
|------------|-----------------|
| A. Yalnızca Kotlin, doğrudan Roborock | Resmî SDK yok; protokol portu büyük ve kırılgan; Q7 Max doğrulaması yapılamaz. |
| Chaquopy ile telefonda Python | python-roborock 3.11+ ve yerel bağımlılıklar; APK/build riski yüksek. |
| Ev içi sürekli çalışan PC/sunucu | Şartlara aykırı. |
| Bulut arka ucu (seçilen) | Tek seferlik küçük bir bulut maliyeti; karşılığında kanıtlanmış kütüphane ve kararlılık. |

---

## 3. Doğrulanmış kütüphane sözleşmesi (python-roborock 7.13.0)

Kaynak: `research/python-roborock` (GitHub `Python-roborock/python-roborock`, main),
`README.md`, `roborock/web_api.py`, `roborock/devices/device_manager.py`,
`roborock/devices/traits/v1/{status,rooms,command,home}.py`,
`docs/V1_API_COMMANDS.md`, `pyproject.toml`.

| İhtiyaç | Doğrulanmış arayüz |
|---------|-------------------|
| Giriş | `RoborockApiClient(username=email)` → `await request_code()` → `await code_login(code)` → `UserData` |
| Bölge/URL | `await web_api.base_url` (giriş sonrası `UserParams.base_url`) |
| Cihaz keşfi | `create_device_manager(UserParams(...))` → `await manager.get_devices()` |
| Q7 Max / V1 kontrolü | `device.v1_properties is not None`; `device.device_info.pv == "1.0"` |
| Durum/pil | `device.v1_properties.status.refresh()` → `.state`, `.battery`, `.error_code` |
| Oda keşfi | `device.v1_properties.rooms.refresh()` → `.rooms` (`segment_id`, `raw_name`) |
| Oda adları | Roborock bulutundan `raw_name`; yoksa `Oda <segment_id>`; kullanıcı adı backend'de saklanır |
| Oda temizliği | `command.send(RoborockCommand.APP_SEGMENT_CLEAN, params=[{"segments": [id...], "repeat": 1}])` |
| Tam ev | `command.send(RoborockCommand.APP_START)` |
| İstasyona dön | `command.send(RoborockCommand.APP_CHARGE)` |
| Duraklat | `command.send(RoborockCommand.APP_PAUSE)` |
| Devam et | `state == paused` veya şarjda yarım iş (`state in {8, 100}`) iken işin türüne göre `RESUME_SEGMENT_CLEAN` (`in_cleaning == 3`), `RESUME_ZONED_CLEAN` (`2`) veya `APP_START` (`1`) |
| Durdur | `command.send(RoborockCommand.APP_STOP)` |

Q7 Max, `pv = "1.0"` olan V1 cihazdır. B01 Q7 (`sc...` model) harita/oda desteğinden
farklıdır; bu proje V1 yolunu kullanır ve cihaz V1 değilse açık hata verir.

**Kritik güvenlik kuralı:** "Devam et" yalnızca robot duraklatılmışsa veya şarj için
istasyondayken yarım kalmış bir iş varsa (`in_cleaning` 1/2/3) çalışır. Oda ve bölge
işlerinde `app_start` **kullanılmaz**; `app_start` kayıtlı odayı bırakıp sıfırdan tam
ev temizliği başlatır. Doğru komutlar: `in_cleaning == 3` →
`RESUME_SEGMENT_CLEAN`, `2` → `RESUME_ZONED_CLEAN`, `1` → `APP_START`. Boştaki/bitmiş
işli istasyon robotuna hiçbiri gönderilmez.

---

## 4. Protokoller

### 4.1 Android ↔ arka uç (HTTPS/JSON)

Tüm uçlar (pairing hariç) `Authorization: Bearer <cihaz-jetonu>` ister.
İstek/yanıtlar UTF-8 JSON'dur. Zaman aşımı: bağlanma 10 sn, okuma 30 sn.

| Metot | Yol | Amaç |
|-------|-----|------|
| POST | `/api/v1/pair` | Tek seferlik eşleştirme kodu ile cihaz jetonu alır |
| GET | `/api/v1/health` | Kimlik doğrulamalı sağlık kontrolü |
| POST | `/api/v1/auth/request-code` | Roborock e-posta kodu ister |
| POST | `/api/v1/auth/verify-code` | Kodu doğrular, oturumu şifreli saklar |
| GET | `/api/v1/session` | Oturum/cihaz durumu ve seçili robot |
| POST | `/api/v1/auth/logout` | Roborock oturumunu ve cihaz jetonunu siler |
| GET | `/api/v1/devices` | Keşfedilen robotlar (maskeli bilgi) |
| GET | `/api/v1/status` | Anlık durum + pil + Türkçe durum metni |
| GET | `/api/v1/rooms` | Segment kimlikleri + görünen adlar |
| PUT | `/api/v1/rooms/{segment_id}` | `{"name":"Salon"}` kolay ad ataması |
| POST | `/api/v1/commands/clean-rooms` | `{"segment_ids":[17,18]}` |
| POST | `/api/v1/commands/clean-all` | Tam ev temizliği |
| POST | `/api/v1/commands/dock` | İstasyona dön |
| POST | `/api/v1/commands/pause` | Duraklat |
| POST | `/api/v1/commands/resume` | Devam et (duraklatılmışsa veya şarjda yarım iş varsa; oda/bölge/tam ev için doğru resume komutu) |
| POST | `/api/v1/commands/stop` | Durdur |
| POST | `/api/v1/commands/remap` | Haritayı sil + hızlı haritalandır |

Komut yanıtı ortak zarf:

```json
{
  "ok": true,
  "accepted": true,
  "verified": false,
  "state": "cleaning",
  "state_text": "Temizliğe başladı",
  "battery": 87,
  "message": "Temizlik komutu gönderildi."
}
```

`accepted`: cihaz RPC'si komutu kabul etti. `verified`: komut sonrası durum yeniden
okunarak beklenen durum ailesi görüldü. HTTP 200 tek başına "temizlik başladı" demek
değildir; Android `verified` alanını esas alır. Kullanıcıya gösterilen metin teknik
"robota ulaştı / doğrulandı" ifadeleri yerine eyleme özel dostça cümlelerdir; oda
temizliğinde Android oda adlarını da ekler ("Mutfak ve Salon temizleniyor.").

Hata zarfı:

```json
{"ok": false, "error": "DEVICE_OFFLINE", "message": "Robot çevrimiçi değil."}
```

Hata kodları: `PAIRING_REQUIRED`, `PAIRING_INVALID`, `PAIRING_DISABLED`, `AUTH_REQUIRED`,
`AUTH_EXPIRED`, `ROBOROCK_LOGIN_REQUIRED`, `ROBOROCK_INVALID_EMAIL`, `ROBOROCK_ACCOUNT_NOT_FOUND`,
`ROBOROCK_CODE_INVALID`, `ROBOROCK_USER_AGREEMENT`, `ROBOROCK_RATE_LIMIT`, `DEVICE_NOT_FOUND`,
`DEVICE_DISCOVERY_FAILED`, `DEVICE_OFFLINE`, `DEVICE_BUSY`, `ROOMS_UNAVAILABLE`, `UNKNOWN_ROOM`,
`UNSUPPORTED_COMMAND`, `INVALID_STATE`, `COMMAND_REJECTED`, `COMMAND_UNVERIFIED`,
`ROBOROCK_TIMEOUT`, `INVALID_REQUEST`, `RATE_LIMITED`, `REQUEST_TOO_LARGE`, `BACKEND_ERROR`.

HTTP eşlemesi: 400 doğrulama, 401 kimlik/oturum, 404 kaynak, 409 meşgul/durum,
422 iş kuralı, 429 hız sınırı, 502 Roborock, 503 robot/arka uç erişilemez, 504 zaman aşımı.

### 4.2 Kimlik doğrulama ve sırlar

- Kaynakta parola, jeton, API anahtarı **yoktur**.
- Arka uç, `PAIRING_CODE` (en az 16 karakter, ortam değişkeni) ile ilk eşleştirmeyi yapar.
  Her kurulum için rastgele 256-bit cihaz jetonu üretir; veritabanında yalnızca SHA-256
  özeti saklanır. APK içinde gömülü ortak sır yoktur.
- Roborock `UserData` (erişim jetonları) `APP_ENCRYPTION_KEY` ile Fernet/AES şifreli
  saklanır. E-posta ve parola saklanmaz; giriş e-posta kodu ile yapılır.
- Android jetonu `EncryptedSharedPreferences` + Android Keystore ile saklanır.
- Tüm uzak trafik HTTPS'tir. Günlüklerde e-posta, jeton, kod, ham Roborock yanıtı yoktur.
- Eşleştirme ve giriş uçlarında hız sınırı; tüm uçlarda istek doğrulama ve zaman aşımı.
- `.env`, veritabanı, anahtar dosyaları `.gitignore` dışındadır.

### 4.3 Türkçe komut ayrıştırma

- Android `SpeechRecognizer`, dil `tr-TR`, `EXTRA_LANGUAGE_MODEL=FREE_FORM`.
- Deterministik, LLM'siz ayrıştırıcı; yalnızca açık eylem listesi üretir.
- Normalizasyon: küçük harf, Türkçe I/İ/ı/i katlama, aksan/birleşik karakter sadeleştirme,
  noktalama temizliği, boşluk sadeleştirme, yaygın transkripsiyon varyantları.
- Eşleşmeyen veya birden fazla odaya uyan ad → tahmin yok, kullanıcıya seçim sorulur.
- Onay yalnızca haritayı silen/yeniden haritalandıran işlemde istenir; temizlik
  komutları (tüm ev dahil) söylendiği anda çalışır, ikinci onay istenmez.
- Yinelenen dokunuşlar istek sürerken devre dışı; arka uçta cihaz başına kilit.

### 4.4 Geliştirme protokolü

1. Her aşama başında bu dosyadaki ilgili kutular işaretlenir, sonunda sonuç yazılır.
2. Hiçbir arayüz/metot uydurulmaz; yalnızca yukarıdaki doğrulanmış sözleşme kullanılır.
3. Fiziksel robot yalnızca açık kullanıcı onayıyla çalıştırılır. Testler mock'tur.
4. Sırlar commit edilmez; testlerde sahte değerler kullanılır.
5. Testler: `pytest` (arka uç) + `./gradlew test` (Android birim). Build: temiz derleme şartı.
6. Gerçek cihazda doğrulanmayan her şey README'de "doğrulanmadı" olarak listelenir.
7. Bir engel varsa alternatif araştırılır; sessizce TODO bırakılmaz.

---

## 5. Aşamalar ve kabul ölçütleri

### Aşama 0 — Ortam ve kütüphane araştırması ✅
- [x] Depo ve araç zinciri incelendi (SDK 33/34/35, JDK 17, Android Studio JBR, Python 3.10 → 3.12 kuruldu).
- [x] python-roborock 7.13.0 kaynak kodu incelendi.
- [x] Q7 Max / V1, oda ve komut arayüzleri doğrulandı.
- [x] Canlı cihaz/hesap olmadığı doğrulandı (adb cihaz listesi boş, kimlik bilgisi yok).

**Kapı:** Kütüphane sözleşmesi yazılı ve kanıtlı. ✅

### Aşama 1 — Yol haritası ve protokoller ✅
- [x] Bu dosya oluşturuldu; mimari, API, güvenlik ve test protokolleri tanımlandı.

**Kapı:** Doküman gözden geçirilebilir ve uygulanabilir. ✅

### Aşama 2 — Arka uç iskeleti, kimlik ve şifreli depolama ✅
- [x] FastAPI projesi, ayarlar, SQLite, Fernet, cihaz jetonu.
- [x] Pairing + auth + health uçları.
- [x] python-roborock servis sarmalayıcısı (lazy bağlantı, kilit, zaman aşımı).
- [x] Birim testleri: pairing, geçersiz jeton, şifreli oturum, yetkisiz erişim.

**Kapı:** `pytest` yeşil; sırlar günlükte yok. ✅ (39 test)

### Aşama 3 — Roborock entegrasyonu (mock ile) ✅
- [x] E-posta kodu girişi, cihaz keşfi, Q7 Max/V1 seçimi.
- [x] Durum/pil, oda keşfi ve ad eşleme.
- [x] Komut katmanı: oda, tam ev, dock, duraklat, devam, durdur.
- [x] Komut kabulü ≠ doğrulama ayrımı; durum yeniden okuma.
- [x] Hata eşleme: çevrimdışı, oturum süresi, harita yok, desteklenmeyen komut.
- [x] Testler: tüm komutlar, hatalar, meşgul robot, doğrulama gecikmesi.

**Kapı:** Mock cihazla tüm komut yolları test edilmiş. ✅
**Canlı doğrulama (kısmi):** Gerçek hesapla giriş, cihaz seçimi, **durum okuma** ve
**oda listesi** canlı doğrulandı (yalnızca okuma: `Şarj oluyor`, pil `100`,
segmentler 16–20). Temizlik komutları kasıtlı olarak gönderilmedi. Windows'ta
robotun "çevrimdışı" görünmesine yol açan olay döngüsü hatası bu sırada bulundu
ve düzeltildi (bkz. Aşama 7 ve değişiklik günlüğü).

### Aşama 4 — Android projesi ve Türkçe arayüz ✅
- [x] Gradle/Kotlin projesi; minSdk 23, targetSdk 34 (Android Studio 2024.1.1 / AGP 8.5.2 uyumlu).
- [x] Büyük "Konuş", dinamik oda düğmeleri, tam ev/dock/duraklat/devam.
- [x] Durum + pil kartı; bağlantı/hata mesajları; onay diyalogları.
- [x] Oda adı düzenleme; jetonun güvenli saklanması (Keystore).
- [x] Erişilebilirlik: büyük dokunma alanları, içerik açıklamaları, kontrast.

**Kapı:** APK derlenir; ekranlar Türkçe ve teknik jargon içermez. ✅ (`app-debug.apk`)

### Aşama 5 — Ses ve komut ayrıştırma ✅
- [x] `tr-TR` SpeechRecognizer, izin akışı, hata mesajları.
- [x] Deterministik parser + oda eşleme + çoklu oda + belirsizlikte seçim.
- [x] TTS ile "durum/şarj" yanıtı; ses yoksa yazılı yanıt.
- [x] Kotlin birim testleri: varyantlar, çoklu oda, bilinmeyen oda, tam ev, dock,
      duraklat/devam, durum, pil (23 parser + 9 oda + 4 normalleştirme = 36 test).
- [x] APK'da yalnızca izin verilen eylemler; keyfî API çağrısı yok.

**Kapı:** Tüm parser testleri yeşil; mikrofon izni reddinde uygulama çalışır. ✅

### Aşama 6 — Uçtan uca entegrasyon ve hata durumları ✅
- [x] Android ↔ arka uç sözleşmesi; durum yenileme; doğrulama gösterimi.
- [x] Çift tıklama, eşzamanlı istek, ağ kesintisi, arka uç yok, oturum süresi.
- [x] Oda yoksa/boşsa, bilinmeyen oda, robot meşgul/şarjda davranışları.
- [x] README (Türkçe), Windows kurulumu, güvenli kimlik bilgisi prosedürü,
      komut→uygulama destek tablosu, test ve gerçek/mock doğrulama listesi.

**Kapı:** Kurulum adımları sıfırdan izlenebilir; build ve test komutları çalışır. ✅

### Aşama 7 — Son doğrulama ve teslim ✅
- [x] `pytest` (39), `testDebugUnitTest` (36), `assembleDebug` temiz.
- [x] Sır taraması (`.env`, anahtar, jeton yok; `.gitignore` kapsar).
- [x] Roadmap ve README son durumla güncel.
- [x] Özet: dosyalar, komutlar, kısıtlar, gerçek cihaz test sonuçları (README).
- [x] **Gerçek hesapla canlı doğrulama (yalnızca okuma):** eşleştirme → durum →
      odalar akışı gerçek Q7 Max üzerinden çalıştı; geçici test kurulumu silindi.
- [x] Windows olay döngüsü hatası düzeltildi (`app/loop.py` + `run_server.py`),
      cihaz keşfi zaman aşımıyla sınırlandı, uygulamada zaman aşımı mesajı ayrıldı.

**Kapı:** Proje çalışır durumda; doğrulanmamış noktalar dürüstçe listelenmiş. ✅
**Canlı cihaz doğrulaması:** Durum/pil/oda okuma ve hesap girişi **gerçek hesapla
doğrulandı**. Fiziksel temizlik komutları, komut doğrulama zamanlamaları ve
telefonda `tr-TR` ses tanıma **doğrulanmadı** (README'de listelenmiştir).

### Aşama 8 — Ücretsiz barındırma kiti ✅
- [x] **Oracle Cloud Always Free** (önerilen, $0) ve **Google Cloud e2-micro**
      (alternatif, ~$3,65/ay) için `deploy/` kiti: Docker Compose (backend +
      Caddy), kalıcı volume, tek worker.
- [x] Oracle'ın Ubuntu imajlarındaki `iptables` kısıtı otomatik açılır; diğer
      sunucularda `ufw` kullanılır.
- [x] HTTPS: DuckDNS alt alan adı + Caddy otomatik Let's Encrypt; HSTS uygulama
      ara katmanında.
- [x] `setup.sh` (Docker, 1 GB swap, ufw 22/80/443, gizli değer üretimi, DuckDNS
      zamanlayıcısı) ve `backup.sh` (SQLite çevrimiçi yedek).
- [x] `X-Forwarded-For` yalnızca Caddy tarafından yazılır → hız sınırı sahte IP
      ile atlatılamaz; backend portu dışarıya kapalı.
- [x] Türkçe adım adım kılavuz: `deploy/KURULUM.md` (VM, güvenlik duvarı,
      DuckDNS, jeton, güncelleme, yedek, sorun giderme, maliyet).
- [x] **Gerçek VM'de doğrulandı (2026-10-20):** Oracle Always Free
      (`VM.Standard.E2.1.Micro`, Ubuntu 24.04) üzerinde kurulum çalıştı;
      Let's Encrypt sertifikası alındı, `GET /` → `200`, korumalı uç jetonsuz
      `401`, backend `healthy`, yalnızca 80/443 yayında, swap etkin.

**Kapı:** Kurulum kiti gerçek bir Oracle VM'inde uçtan uca doğrulandı. ✅

### Aşama 9 — Haritayı sil ve yeniden haritalandır ✅
- [x] Arka uç `POST /api/v1/commands/remap`: `del_map` (`map_flag`) → `app_start_build_map`.
- [x] Güvenlik kapıları: hata, duraklatma, temizlik, istasyona dönüş veya haritalama
      sırasında komut gönderilmez; robot boşta/istasyonda olmalı.
- [x] Harita yoksa yalnızca hızlı haritalandırma; `del_map` desteklenmezse devam;
      silme başarılı olup haritalandırma başlamazsa `REMAP_PARTIAL` uyarısı.
- [x] Yeni harita için özel oda adları temizlenir; durum 29 (harita oluşturuyor)
      veya temizlik durumu ile doğrulama.
- [x] Android: "Kontrol" altında **Yeniden haritalandır** düğmesi + onay diyaloğu;
      eski oda düğmeleri temizlenir ve "yeni harita oluşturuluyor" notu gösterilir.
- [x] Sesli komutlar: "yeniden haritalandır", "haritayı sil ve yeniden tara",
      "haritayı yenile", "hızlı haritalandırma başlat", "yeniden tara" vb.
- [x] Testler: 7 arka uç testi + 1 Kotlin parser testi; `pytest` 46, Gradle 37,
      lint 0 hata, `assembleDebug` başarılı.
- [x] Canlı **okuma**: Q7 Max `quick_map_builder = True`, geçerli `map_flag = 0`.

**Kapı:** Komut yolu ve arayüz mock/derleme ile doğrulandı. Fiziksel harita silme ve
haritalandırma, robotu hareket ettireceği ve haritayı sileceği için **gönderilmedi**.
**Doğrulanmadı:** `del_map` parametresinin ve `app_start_build_map` davranışının
gerçek cihazdaki sonucu, yeni haritanın eskisinin yerine geçme biçimi.

### Aşama 10 — Dostça geri bildirim ve güncelleme deneyimi ✅
- [x] Başarı mesajları eyleme özel ve günlük dille: "Tüm ev temizleniyor.",
      "Robot istasyona dönüyor.", "Temizlik duraklatıldı." vb.
- [x] Teknik "robota ulaştı / durum doğrulandı" ifadeleri kullanıcı arayüzünden
      kaldırıldı; `accepted`/`verified` ayrımı API'de korunuyor.
- [x] Oda temizliğinde oda adları birleştirilir: "Mutfak ve Salon temizleniyor."
      (tek/iki/üç ve daha fazla oda için test edildi).
- [x] Komut henüz doğrulanmadıysa daha ölçülü "temizlik komutu gönderildi" metni.
- [x] Android `versionCode 3`, `versionName 1.1.1`; README'ye "kaldırmadan üzerine
      kurma" ve jetonun kaldırmayla silinmesi açıklaması eklendi.
- [x] **Sesli yanıt düzeltmesi:** mikrofon açılırken TTS susturulur; uygulamanın
      kendi söylediği "Mutfak ve Oturma odası temizleniyor." cümlesinin tekrar
      komut olarak algılanıp 409 üretmesi engellenir.
- [x] Komut reddedilirse hata mesajı da sesli okunur; `DEVICE_BUSY` durumunda
      backend'in açıklaması kullanılır ("Robot zaten temizlik yapıyor. Yeni bir
      temizlik için önce durdurun.").
- [x] Gerçek robot oda adlarıyla ("Mutfağı", "Antreyi", "Çalışma odasını",
      "Ebeveyn yatak odasını", "Oturma odası") sesli eşleme test edildi.
- [x] Testler: `pytest` 48, Gradle 43, lint 0 hata, `assembleDebug` başarılı.

**Kapı:** Dostça metinler ve gerçek oda adları birim testleriyle; güncelleme talimatı
README ile doğrulandı. Fiziksel komut gönderilmedi.

### Aşama 11 — Sesli arayüz animasyonu ✅
- [x] "Konuş" panelinde bağımlılıksız `VoiceWaveView`: mikrofon RMS seviyesine
      göre yükselen dalga, yumuşak parlama ve dinleme/işleme durumları.
- [x] Düğme metni "Dinliyorum…" / "Anlaşılıyor…" olur; düğme de ses seviyesiyle
      hafifçe büyüyerek konuşmaya eşlik eder.
- [x] `EXTRA_PARTIAL_RESULTS` açıldı; algılanan ara cümle alttaki kartta canlı
      gösterilir, son sonuç "Duyduğum: …" olarak kalır.
- [x] TTS susturma, hata mesajları ve meşgul robot davranışı korunur.
- [x] Android `1.1.2` (`versionCode 4`); `pytest` 48, Gradle 46, lint 0 hata,
      `assembleDebug` başarılı.

**Kapı:** Emülatörde dinleme durumu, "Dinliyorum…" metni ve canlı yönlendirme
metni doğrulandı. Gerçek telefonda mikrofon seviyesine tepki ve `tr-TR` ara
sonuçlar henüz doğrulanmadı; fiziksel komut gönderilmedi.

### Aşama 12 — Ses tanıma ve animasyon düzeltmesi ✅
- [x] Tanıma isteğinden hatalı `EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE` (boolean
      beklerken string veriliyordu) ve gereksiz `EXTRA_LANGUAGE_PREFERENCE`
      çıkarıldı; `EXTRA_LANGUAGE=tr-TR`, `EXTRA_CALLING_PACKAGE` ve daha uzun
      sessizlik süreleri eklendi.
- [x] Telefonda tam Google konuşma tanıma servisi varsa `SpeechRecognizer` o
      servise bağlanacak şekilde seçilir; iki kez `ERROR_NO_MATCH` veya dil
      desteklenmiyor hatası alınırsa varsayılan tanıyıcıya dönülür. Android 11+
      için manifest `<queries>` eklendi.
- [x] `ERROR_NO_MATCH` / `ERROR_SPEECH_TIMEOUT` sırasında son kısmi cümle
      (`RESULTS_RECOGNITION` + `UNSTABLE_TEXT`) varsa komut olarak kullanılır.
      Tanıma 20 s içinde sonuçlanmazsa zaman aşımı mesajı gösterilir.
- [x] Dinleme sırasında düğmeye tekrar basmak dinlemeyi iptal eder; arka plana
      geçerken bekleyen başlatma ve tanıma iptal edilir.
- [x] `VoiceWaveView` yerine **Lottie** tabanlı `voice_wave` animasyonu kullanıldı;
      animasyon RMS seviyesiyle ölçeklenir, **düğme artık büyüyüp küçülmez**.
      Animasyon yalnızca dinlerken çalışır; tekrar eden RMS güncellemeleri düğme
      yerleşimini değiştirmez.
- [x] Android `1.1.3` (`versionCode 5`); `pytest` 48, Gradle 46, lint 0 hata,
      `assembleDebug` başarılı.

**Kapı:** Emülatörde animasyon, özel dil hatası ve düğme yerleşimi doğrulandı.
Gerçek telefonda Google tanıyıcı seçimi, kısmi sonuç kurtarma, `tr-TR` tanıma ve
Lottie'nin mikrofon seviyesine tepkisi **henüz doğrulanmadı**; fiziksel komut
gönderilmedi.

---

## 6. Riskler ve azaltma

| Risk | Etki | Azaltma |
|------|------|---------|
| Roborock protokolü değişir | Kontrol bozulur | python-roborock sürümü sabitlenir; hata mesajı ve sürüm notu; hızlı güncelleme |
| Hesap/oturum güvenliği | Hesap riski | Parola saklanmaz; şifreli oturum; HTTPS; jetonla erişim; hız sınırı |
| Bulut barındırma maliyeti | Aylık gider | Oracle Always Free $0 (IP dahil); GCP'de dış IP ~$3,65/ay; bütçe uyarısı kılavuzda |
| Harita/oda kimliği yok | Seçmeli temizlik yok | "Oda listesi alınamadı" + tam ev alternatifi; yeniden keşif |
| Durum gecikmesi | Yanlış "başladı" | `accepted` / `verified` ayrımı, kısa yeniden deneme |
| Yanlış oda eşleşmesi | Yanlış oda temizliği | Belirsizlikte tahmin yok; seçim diyaloğu |
| Fiziksel test yok | Bilinmeyen uyumluluk | Mock testler; README'de açık "doğrulanmadı" listesi |
| Harita silme geri alınamaz | Harita ve özel oda adları kaybolur | Onay diyaloğu; yalnızca boşta/istasyonda izin; özel adlar temizlenir; kısmi hata uyarısı |
| `del_map` / `build_map` firmware desteği | Komut reddi veya eksik harita | `quick_map_builder` bayrağı; silme desteklenmezse haritalandırmaya devam; açık mesaj |

---

## 7. Aşama durumu

| Aşama | Durum | Tarih | Not |
|-------|-------|-------|-----|
| 0 — Araştırma | ✅ Tamam | 2026-10-19 | Kütüphane kaynağı ve araç zinciri doğrulandı |
| 1 — Yol haritası | ✅ Tamam | 2026-10-19 | Bu doküman |
| 2 — Arka uç çekirdek | ✅ Tamam | 2026-10-19 | FastAPI + SQLite + Fernet + pairing; 39 test yeşil |
| 3 — Roborock (mock) | ✅ Tamam | 2026-10-19 | Tüm komut/doğrulama/hata yolları mock ile test edildi; durum/odalar canlı okundu |
| 4 — Android arayüz | ✅ Tamam | 2026-10-19 | Kotlin + Material 3, Türkçe arayüz, `assembleDebug` başarılı |
| 5 — Ses/parser | ✅ Tamam | 2026-10-19 | tr-TR SpeechRecognizer + TTS + deterministik parser; 36 Kotlin testi |
| 6 — Entegrasyon/docs | ✅ Tamam | 2026-10-19 | Uçtan uca akış, hata durumları, Türkçe README |
| 7 — Son doğrulama | ✅ Tamam | 2026-10-19 | pytest 39, Gradle 36, APK üretildi; gerçek hesapla okuma doğrulandı |
| 8 — Ücretsiz barındırma | ✅ Tamam | 2026-10-20 | Oracle Always Free VM'de gerçek kurulum + HTTPS doğrulandı; GCP alternatifi belgeli |
| 9 — Harita yenileme | ✅ Tamam | 2026-10-20 | `del_map` + `app_start_build_map`; düğme + sesli komut + onay; mock test; fiziksel denenmedi |
| 10 — Dostça geri bildirim | ✅ Tamam | 2026-10-21 | Eyleme özel mesajlar, oda adları, TTS yankı düzeltmesi, sürüm 1.1.1; pytest 48, Gradle 43 |
| 11 — Sesli arayüz | ✅ Tamam | 2026-10-21 | RMS'e tepki veren dalga, canlı ara metin, "Dinliyorum…" durumu, sürüm 1.1.2; pytest 48, Gradle 46 |
| 12 — Tanıma/animasyon düzeltmesi | ✅ Tamam | 2026-10-21 | Google tanıyıcı tercihi, kısmi sonuç kurtarma, Lottie dalgası, sabit düğme; sürüm 1.1.3 |

**Gerçek cihaz durumu:** Kullanıcının kendi Roborock hesabıyla **giriş, cihaz seçimi,
durum/pil ve oda listesi canlı doğrulandı** (yalnızca okuma; temizlik komutu
gönderilmedi). Q7 Max'in `quick_map_builder` özelliği ve `map_flag = 0` de okundu.
Fiziksel temizlik komutları, fiziksel harita silme/yeniden haritalandırma, komut
doğrulama zamanlamaları, telefonda `tr-TR` ses tanıma, Google tanıyıcı tercihi,
kısmi sonuç kurtarma ve yeni Lottie ses dalgasının gerçek mikrofon seviyesine
tepkisi **doğrulanmamıştır**. Emülatörde animasyon, özel dil hatası ve düğme
yerleşimi görsel olarak kontrol edildi; emülatör mikrofonu gerçek `tr-TR` tanımayı
temsil etmez.
Hiçbir otomatik test fiziksel temizlik veya harita silme başlatmaz.

---

## 8. Değişiklik günlüğü

| Tarih | Aşama | Değişiklik |
|-------|-------|------------|
| 2026-10-19 | 0 | python-roborock 7.13.0 kaynağı incelendi; V1 oda/komut sözleşmesi çıkarıldı; araç zinciri doğrulandı. |
| 2026-10-19 | 1 | Yol haritası, mimari kararı, API/güvenlik/geliştirme protokolleri oluşturuldu. |
| 2026-10-19 | 2 | `backend/app` (config, errors, security, db, models, turkish, roborock_service, main), Docker, `.env.example`, `.gitignore`, 22 test. |
| 2026-10-19 | 3 | Q7 Max V1 oda/komut entegrasyonu mock'larla test edildi (36 test yeşil); canlı doğrulama kimlik bilgisi yokluğundan yapılamadı. |
| 2026-10-19 | 4 | Android Gradle/Kotlin projesi, Türkçe Material 3 arayüz, oda düğmeleri, onay diyalogları, Keystore'lu jeton saklama; `assembleDebug` başarılı. |
| 2026-10-19 | 5 | tr-TR SpeechRecognizer + TTS, deterministik parser ve oda eşleyici; 36 Kotlin birim testi yeşil (çoklu oda ve Türkçe ek uyumu dahil). |
| 2026-10-19 | 6 | Uçtan uca akış ve tüm hata durumları bağlandı; Türkçe README, kurulum ve güvenlik prosedürleri yazıldı. |
| 2026-10-19 | 7 | Son doğrulama: pytest 36, Gradle 36, `app-debug.apk` (6.9 MB); sır taraması temiz. Canlı Q7 Max testi yapılamadı. |
| 2026-10-19 | 7 | Kurulu Android Studio 2024.1.1 (Koala) ile uyum için AGP 8.5.2 / compileSdk 34'e hizalandı; debug'a özel cleartext izni eklendi; testler ve APK yeniden doğrulandı. |
| 2026-10-19 | 7 | `.env` otomatik okunuyor (`python-dotenv`); sunucu `run_server.py` ile başlatılıyor. |
| 2026-10-19 | 3/7 | **Hata düzeltmesi:** Windows'ta uvicorn'un `ProactorEventLoop`'u `add_reader` desteklemediği için aiomqtt/paho-mqtt robot bağlantısı kurulamıyordu ("robot çevrimdışı", `/status` 504). `app/loop.py` ile seçici döngü zorunlu kılındı + regresyon testi. |
| 2026-10-19 | 3/7 | Cihaz keşfi `ROBOROCK_CONNECT_TIMEOUT` ile sınırlandı (varsayılan 30 s; komut 25 s) ve `ROBOROCK_TIMEOUT`'a eşlendi. |
| 2026-10-19 | 6 | Uygulama zaman aşımı ayrı mesajla gösteriliyor (`TIMEOUT`), okuma zaman aşımı sunucunun en kötü durumundan büyük (75 s / 90 s). |
| 2026-10-19 | 7 | **Canlı doğrulama (okuma):** gerçek hesapla pair → status (`Şarj oluyor`, pil 100) → rooms (segment 16–20); geçici test kurulumu silindi. |
| 2026-10-19 | 7 | Proje **Robesma** olarak yeniden adlandırıldı: Android paketi `com.roboesma.app` → `com.robesma.app`, simge adı, Application sınıfı, backend servis adı, veritabanı ve dokümanlar; 39 + 36 test ve derleme yeniden doğrulandı. |
| 2026-10-19 | 8 | **Ücretsiz barındırma kiti:** `deploy/docker-compose.yml` (backend + Caddy, kalıcı volume), `Caddyfile` (Let's Encrypt + `X-Forwarded-For` temizliği), `setup.sh`, `backup.sh` ve `deploy/KURULUM.md`. Gerçek VM'de çalıştırılmadı. |
| 2026-10-19 | 8 | **Maliyet düzeltmesi:** GCP'de dış IPv4 ücretli ($0.005/saat ≈ $3,65/ay; ücretsiz kota 1 saat/ay). Birincil yol **Oracle Always Free** ($0, genel IP dahil) yapıldı; `setup.sh` Oracle `iptables` kısıtını otomatik açıyor; GCP kılavuzu `KURULUM-GCP.md` olarak ayrıldı. |
| 2026-10-20 | 8 | **Gerçek VM doğrulaması:** Oracle Always Free (`VM.Standard.E2.1.Micro`, Ubuntu 24.04) üzerinde `deploy/setup.sh` çalıştırıldı. Docker 29.9.1 + Caddy 2 kuruldu; Let's Encrypt sertifikası alındı; `https://robesma.duckdns.org/` → `200 {"ok":true,"service":"robesma","version":"1.0.0"}`; korumalı uç jetonsuz `401`; backend `healthy`; yalnızca 80/443 yayında; 1 GB swap etkin; iptables 80/443 kalıcı. |
| 2026-10-20 | 8 | Sunucuda tek kullanımlık eşleştirme kodu üretildi (koda depoda/README'de yer verilmedi). Telefonla eşleştirme, fiziksel temizlik komutları ve telefonda `tr-TR` ses tanıma hâlâ doğrulanmadı. |
| 2026-10-20 | 8 | **DuckDNS otomatik güncelleyici** kuruldu: token yalnızca sunucuda `/etc/duckdns.conf` (chmod 600), systemd timer 5 dakikada bir çalışıyor; ilk güncelleme `OK`, A kaydı doğru IP'de. |
| 2026-10-20 | 4 | **minSdk 26 → 23** (Android 6.0): kodda API 26+ çağrısı yok; güvenli depolama (`EncryptedSharedPreferences`/Keystore) API 23'ten itibaren çalıştığı için bu, özellik kaybı olmadan inilebilecek en düşük sürüm. Derleme, 36 birim testi ve lint (NewApi yok) yeşil; birleşik manifestte `minSdkVersion=23` doğrulandı. |
| 2026-10-20 | 4 | **Arayüz yenilemesi:** tam Material 3 renk paleti (açık + koyu tema), vektör simgeler, renkli durum noktası ve pil çubuğu, bilgi/başarı/hata simgeli mesajlar, "Temizlik" ve "Kontrol" olarak gruplanmış düğmeler, kart tabanlı kurulum ekranı; "İstasyona dön" ve "Durdur" etiketleri tek satıra indirildi. Emülatörde (Pixel 8, API 35) açık/koyu temada gerçek durum ve oda verisiyle görsel doğrulandı; 36 birim testi ve lint yeşil. |
| 2026-10-20 | 9 | **Harita yenileme:** `POST /api/v1/commands/remap` (`del_map` + `app_start_build_map`), "Kontrol" altında **Yeniden haritalandır** düğmesi ve onay diyaloğu; "yeniden haritalandır", "haritayı sil ve yeniden tara", "hızlı haritalandırma başlat" vb. sesli komutlar. Fiziksel komut gönderilmedi; canlı okumada `quick_map_builder=True`, `map_flag=0` doğrulandı. pytest 46, Gradle 37, lint 0 hata, `assembleDebug` başarılı. |
| 2026-10-21 | 10 | **Dostça geri bildirim:** başarı mesajları eyleme özel ("Mutfak ve Salon temizleniyor.", "Robot istasyona dönüyor."); teknik "robota ulaştı / doğrulandı" ifadeleri kaldırıldı. Oda adı birleştirme ve başarı mesajı testleri eklendi. Android `1.1.0` (`versionCode 2`); README'ye kaldırmadan üzerine kurma ve jetonun kaldırmayla silinmesi notu. pytest 47, Gradle 41, lint 0 hata. |
| 2026-10-21 | 10 | **Sesli komut düzeltmesi:** mikrofon açılırken TTS susturuluyor; uygulamanın kendi oda adlı yanıtını duyup aynı komutu tekrar göndermesi engellendi. Reddedilen komutlar sesli okunuyor; `DEVICE_BUSY` mesajı açıklayıcı. Gerçek robot oda adlarıyla eşleme testi. Android `1.1.1` (`versionCode 3`); pytest 48, Gradle 43, lint 0 hata. |
| 2026-10-21 | 11 | **Sesli arayüz animasyonu:** "Konuş" paneli `VoiceWaveView` ile yenilendi; dalga mikrofon RMS seviyesiyle yükseliyor, düğme hafifçe büyüyor. `onPartialResults` açılarak algılanan cümle canlı gösteriliyor; "Dinliyorum…" / "Anlaşılıyor…" durumları eklendi. Emülatörde dinleme durumu doğrulandı; fiziksel komut gönderilmedi. Android `1.1.2` (`versionCode 4`); pytest 48, Gradle 46, lint 0 hata. |
| 2026-10-21 | 12 | **Ses tanıma ve animasyon düzeltmesi:** hatalı dil ekstraları kaldırıldı, Google tanıyıcı tercihi ve `<queries>` eklendi; `ERROR_NO_MATCH` sırasında kısmi cümle kurtarılıyor; 20 s zaman aşımı ve tekrar basınca iptal eklendi. `VoiceWaveView` yerine Lottie `voice_wave` animasyonu kullanıldı; düğme artık ölçeklenmiyor. Android `1.1.3` (`versionCode 5`); pytest 48, Gradle 46, lint 0 hata, `assembleDebug` başarılı. Gerçek telefonda henüz doğrulanmadı. |
| 2026-11-12 | 12 | **Onay sadeleştirmesi:** sesli onay yalnızca haritayı silen/yeniden haritalandıran işlemde kaldı. Tüm ev ve "hariç" temizliği komut söylendiğinde veya düğmeye basıldığında ikinci onay istemeden başlıyor; kullanılmayan onay dizeleri ve diyaloglar kaldırıldı. |
| 2026-11-19 | 13 | **Şarj molasından devam:** pil azalınca istasyona dönen robotun yarım kalan işi `in_cleaning` alanıyla ayırt ediliyor. "Temizliğe devam et" / "Devam et" şarjın dolmasını beklemeden devam ediyor; boştaki istasyon robotuna komut gönderilmiyor. pytest 51. |
| 2026-11-19 | 13 | **Devam komutu düzeltmesi:** oda/bölge temizliğinde `app_start` kayıtlı işi bırakıp sıfırdan tam ev temizliği başlatıyordu. Artık `in_cleaning == 3` → `RESUME_SEGMENT_CLEAN`, `2` → `RESUME_ZONED_CLEAN`, `1` → `APP_START`; yarım iş yoksa komut reddediliyor. pytest 54. |
| 2026-11-27 | 14 | **Geçici Roborock kopması:** durum/oda okuması 502/504/503'te bir kez otomatik yeniden deneniyor; kütüphanenin genel "Command timed out" hatası 504'e eşleniyor. Amaç official Roborock uygulaması açmadan toparlanmak. Loglara istisna mesajı eklendi. pytest 59. |
| 2026-12-11 | 15 | **İki dil (EN varsayılan + TR):** README İngilizce/kısa + AI agent kurulum prompt'u ile yenilendi. Backend `Accept-Language` ile EN/TR mesaj döndürüyor (yeni `app/i18n.py`); Android varsayılanı `values/` (EN), Türkçe `values-tr/`; tanıyıcı/TTS dili uygulama dilinden (`en-US`/`tr-TR`); parser/oda eşleme/onay İngilizce sözlükle genişletildi (oda adları çevrilmez, kullanıcının kendi adlarıyla eşleşir). Android `1.2.0` (`versionCode 6`); pytest 63, Gradle testleri yeşil. Repo public öncesi: `.idea` cache'leri kaldırıldı, MIT `LICENSE` eklendi. |
