# LeXia

Kişisel Android TV / Google TV ana ekranı (launcher). Kumanda (D-pad) ile kullanılır; Türkçe.
Geliştirme kuralları ve mimari: `CLAUDE.md`. Geçmiş ve kararlar: `docs/HISTORY.md`. Süren iş: `PROGRESS.md`.

## Ne yapar
- Ana ekran: günün filmleri, "Kaldığın yerden", Listem, uygulamalar, saat ve hava.
- Film/dizi sayfası, Keşfet, arama, fragmanlar, İzlediklerim, kişisel zevk sırası.
- Kaynak sayfası: kurulu eklentilerden kaynak bulur, en güveniliri kendisi açar, açılmayanda sıradakini dener.
- Oynatıcı: uygulamanın içindeki yeni oynatıcı (`nuvio/` modülü), LeXia görünümüyle.
- Kendi kendini günceller (dosya deposundaki `version.txt` ve APK).

## İki APK
- `app.apk` (full): normal uygulama, Ana ekran düğmesi hizmetiyle.
- `kur.apk` (setup): ilk kurulum için; Play Protect'in engellediği hizmet yok, sürüm kodu bir eksik,
  açılınca kendini full sürüme günceller. İkisi aynı anahtarla imzalanır.

## Derleme
```
bash scripts/dev-setup.sh
ANDROID_HOME=/opt/android-sdk gradle --no-daemon -q -I scripts/mirror.init.gradle :app:compileFullDebugKotlin
gradle testFullDebugUnitTest                 # testler
gradle assembleFullDebug assembleSetupDebug  # deneme APK'ları (hata ayıklama anahtarıyla)
```
minSdk 24, yalnızca `armeabi-v7a`. Ayar anahtarı eklenince `python3 scripts/check_prefs.py`.

## Yayın
- PR açılınca `pr-build.yml`: ayar anahtarı denetimi, testler, iki deneme APK'sı.
- `main`'e birleşince `build.yml`: imza anahtarını doğrular, iki APK'yı derler, imza ve sürüm kodunu
  denetler, `latest` sürümüne yükler; ardından `publish.yml` dosya deposuna koyar.
- Sürüm = çalıştırma numarası; `versionCode` = 2000 + numara (kur.apk 1999 + numara).
- İmza anahtarı depoda tutulmaz; yalnızca `SIGNING_P12_BASE64` ve `KEYSTORE_PASSWORD` sırlarından gelir.
  Anahtar değişirse TV güncellemeyi reddeder: anahtar hiçbir zaman yeniden üretilmez.
