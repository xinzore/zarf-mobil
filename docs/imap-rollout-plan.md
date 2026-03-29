# IMAP Rollout Plan (Google/Microsoft akışını koruyarak)

Bu planın temel prensibi: mevcut Google ve Microsoft API akışlarına dokunmadan IMAP desteğini kademeli açmak.

## Faz 0 - Güvenli Altyapı Açılışı

### Amaç
- Mevcut API hesapları etkilenmeden IMAP hesapların sisteme girebilmesi.
- Background sync'in IMAP hesapları da görebilmesi.

### Dosya bazlı değişiklikler
- `app/src/main/java/com/zarf/mail/data/provider/MailProviderFactory.kt`
  - `ImapMailProvider` enjekte edilir.
  - `imap`, `custom_imap` ve IMAP tabanlı alias tipleri bu provider'a yönlendirilir.

- `app/src/main/java/com/zarf/mail/data/repository/AccountRepository.kt`
  - API-only filtre yerine supported-provider filtreye geçilir.
  - IMAP provider tipleri eklenir.
  - `addAccount/updateAccount/setActive` doğrulaması API-only değil supported-provider üzerinden çalışır.

- `app/src/main/java/com/zarf/mail/worker/EmailSyncWorker.kt`
  - Hardcoded provider tip filtresi kaldırılır.
  - `AccountRepository` tarafından dönen desteklenen hesaplar doğrudan sync edilir.

## Faz 1 - IMAP Hesap Ekleme UI

### Amaç
- Connect ekranından OAuth akışlarını bozmadan IMAP hesabı eklenebilmesi.

### Dosya bazlı değişiklikler
- `app/src/main/java/com/zarf/mail/ui/screens/connect/ConnectAccountScreen.kt`
  - "Diğer E-posta (IMAP)" butonu eklenir.
  - IMAP setup ekranına yönlendirme callback'i eklenir.

- `app/src/main/java/com/zarf/mail/ui/navigation/ZarfNavigation.kt`
  - Yeni route: IMAP setup ekranı.
  - `CONNECT_ACCOUNT` ekranından IMAP setup'a navigate akışı bağlanır.

- `app/src/main/java/com/zarf/mail/ui/screens/connect/ImapSetupScreen.kt` (yeni)
  - Email, şifre, IMAP host/port/TLS, SMTP host/port/SSL alanları.
  - "Bağlan" işlemi.

- `app/src/main/java/com/zarf/mail/ui/screens/connect/ImapSetupViewModel.kt` (yeni)
  - Form validasyonu.
  - `ImapMailProvider.getFolders()` ile bağlantı doğrulaması.
  - Başarılıysa hesabı `AccountRepository.addAccount()` ile kaydetme.

- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values-en/strings.xml`
  - IMAP setup ekranı metinleri ve hata mesajları.

## Faz 2 - IMAP Provider Sertleştirme

### Amaç
- IMAP davranışını production seviyesine taşımak.

### Dosyalar
- `app/src/main/java/com/zarf/mail/data/provider/ImapMailProvider.kt`
  - `getMessageDetail()` implementasyonu.
  - `downloadAttachment()` implementasyonu.
  - UID tabanlı gerçek pagination token.
  - Klasör eşleme ve move/delete/flag davranışlarının sertleştirilmesi.

## Faz 3 - Sync State Genişletme

### Amaç
- UID validity/mod-seq gibi IMAP sync güvenlik alanları.

### Dosyalar
- `app/src/main/java/com/zarf/mail/data/local/entity/SyncStateEntity.kt`
- `app/src/main/java/com/zarf/mail/domain/model/SyncInfo.kt`
- `app/src/main/java/com/zarf/mail/data/local/ZarfDatabase.kt`
- `app/src/main/java/com/zarf/mail/di/DatabaseModule.kt`
- `app/src/main/java/com/zarf/mail/data/repository/AccountRepository.kt`

## Faz 4 - UX ve Performans

### Amaç
- İlk yükte hızlı açılış, kademeli veri.

### Dosyalar
- `app/src/main/java/com/zarf/mail/data/repository/EmailRepository.kt`
- `app/src/main/java/com/zarf/mail/ui/screens/emaillist/EmailListViewModel.kt`

## Faz 5 - Test, Bayrak, Rollback

### Amaç
- Riskleri kontrollü azaltma.

### Dosyalar
- `app/src/main/java/com/zarf/mail/data/config/FeatureFlags.kt` (önerilen yeni)
- IMAP provider/repository test dosyaları (yeni)

### Uygulama Notu (Uygulandı)
- `app/build.gradle.kts`:
  - `BuildConfig.FEATURE_IMAP_ROLLOUT`
  - `BuildConfig.FEATURE_IMAP_UI`
  - `BuildConfig.FEATURE_IMAP_AUTO_PREFETCH`
- `FeatureFlags` ile provider ve UI gate edildi:
  - `MailProviderFactory` IMAP rollout kapalıyken IMAP provider döndürmez.
  - `AccountRepository` rollout kapalıyken IMAP tiplerini aktif hesap listesinden filtreler.
  - `ConnectAccountScreen` ve `ZarfNavigation` IMAP setup erişimini kapatır.
  - `ImapSetupViewModel` rollout kapalıysa kullanıcıya açık hata döner.
  - `EmailListScreen` auto-prefetch bayrakla aç/kapa yapılır.
- Temel birim testleri eklendi:
  - `app/src/test/java/com/zarf/mail/data/config/FeatureFlagsTest.kt`

## Thunderbird kaynak kullanımı notu

- Repo Apache-2.0 lisanslı (`thunderbird-android-main/LICENSE`).
- Kod uyarlarken:
  - dosya başlıklarını/atıfları koru,
  - gerekiyorsa `NOTICE` güncelle,
  - birebir kopya yerine proje modeline uyarlanmış entegrasyonu tercih et.
