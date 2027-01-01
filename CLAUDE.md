# LeXia: Android TV launcher'ı (kişisel)

Sahibinin Grundig Google TV'si için (kumanda/D-pad, Türkiye). Süren iş: `PROGRESS.md` (varsa önce oku). Geçmiş, kararlar, reddedilen öneriler: `docs/HISTORY.md` (bütün okunmaz; `grep -n`).

## Kullanıcı
- Türkçe, kısa, sonuç önce, az teknik terim; telefondan okuyor. "Site" değil "dosya deposu".
- Önce ne yapılacağını söyle, onay al; "yap/düzelt" derse doğrudan yap. Silici işler ve istenmemiş fikirler önce sorulur.
- **Bakmadan, kontrol etmeden konuşulmaz** (31 Aralık): "yok", "gerekmez", "kalmadı" denmeden önce tamamına bakılır; bakılmadıysa "bakmadım" denir. Nuvio taraması 1.2.0 (`docs/NUVIO_1.2.0.md`) üzerinden yapılır, oradakiler yeniden önerilmez.
- Öneri yapmadan önce: `grep -n "Reddedilenler" docs/HISTORY.md`; aynı fikir tekrarlanmaz. Kullanıcının cevap vermediği öneri reddedilmiş sayılır: Reddedilenler'e yazılır, "bekleyen" listesi tutulmaz, bir daha önerilmez. Ücretli yapay zekâ yok.
- **Her fikir önce kullanım açısından düşünülür** (29 Aralık): kullanıcı tıkladığında her şey hazırdır, arkadaki işi görmez, beklemez, fark etmez. Hazırlık sunucuda ve liste TV'ye gelmeden biter; TV'ye ağır iş verilmez.
- **Yeni özellik bağlamadan önce var olan özelliklere bakılır** (29 Aralık): aynı işi yapan sistem varsa o kullanılır ya da geliştirilir, yanına ikincisi kurulmaz. Fragmanın altyazısı TV'de o an çevrilir (`TrailerWords`).
- Premium/Apple TV hissi; yazım ve görsel kusur kabul edilmez. **Sinematik evren:** her ekran, her kart, her geçiş etkileyici ve sinema gibi olmalı (14 Aralık kuralı); ama TV yorulmaz, hız önce gelir.
- TV burada yok: denenmeyene "TV'de henüz denenmedi" yazılır. Ekran resmi (yerel çizim) kullanıcı istemedikçe çıkarılmaz. Mesaj sonu: sürüm numarası + "Güncelleme geldi" düğmesi.
- **Fragman:** film ve dizi fragmanları yalnızca YouTube'un gömülü oynatıcısında, altyazısı TV'de o an çevrilir (30 Aralık, kullanıcı: "En başında benim sorunsuz çalışan youtube gömülü video açma ve altyazı sistemime gel"). Açık dosyalar (Trailerio, IMDb, Rotten Tomatoes), Apple ve Dailymotion geri gelmez, bir daha önerilmez. Türkçe dublajlısı olan yapımda dublaj önde. 720p istenmez. Film sayfasının arkasında YouTube yüklenmez; "Fragman"a basınca YouTube başlar başlamaz görünür (önce biriktirme, kısa duraklamada üstüne resim, kare gecikince kaliteyi düşürme yok). Bu sisteme istenmeden yeni kat eklenmez. Kanalların (Kanal D, Show TV, atv) kendi bölüm fragmanlarına dokunulmaz.
- APK'ya kullanıcı adı, e-posta, depo adresi yazılmaz.
- Saat hep Türkiye saatiyle (UTC+3) yazılır; sunucu saati UTC'dir, 3 saat eklenir.

## Verimli çalışma
- Yalnızca ilgili dosyayı, `Grep` ile bulunan kısmıyla oku. Büyük dosyalar (`MainActivity`, `MediaSourcePickerActivity`, `TrailerActivity`, `SettingsActivity`) bütün okunmaz.
- Arama önce `app/src/main/java/tv/lexia/launcher/`; `nuvio/` yalnızca oynatıcı/kaynak işinde, yolla.
- Refactor/temizlik istenmeden yapılmaz. Subagent yalnızca istenirse.
- PR ayrıntısı `docs/HISTORY.md` sonuna 1–3 satır; bu dosya yalnızca kalıcı kural değişince güncellenir.

## Mimari
- `app/` (paket `tv.lexia.launcher`, düz View, Compose yok) + `nuvio/` (`com.nuvio.tv`, NuvioTV kopyası + Compose). minSdk 26, target 36, Kotlin 2.3.21, AGP 8.13.2, Media3 1.8.0 (`app/libs/*.aar`), yalnızca `armeabi-v7a`.
- Önemli: `MainActivity` (ana ekran), `DetailActivity` (film/dizi), `MediaSourcePickerActivity` (kaynak sayfası, oynatıcıyı açar, sonuç kodları), `SourceMemory`, `MediaPlaybackStore`, `NuvioSearch`, `MediaAddonRepository`, `TmdbDiscover`, `Net`, `Prefs`, `SettingsActivity`, `Updater`, `Guard`. `PlayerActivity` eski oynatıcı, bilerek duruyor.
- `nuvio/.../LeXia*.kt` LeXia'nın köprüleri: `LeXiaNuvio` (nesne kurulumu, ayar köprüleri), `LeXiaPlayerActivity` (oynatıcı, sonuç kodları), `LeXiaCinema`; `ui/screens/player/LeXiaPlayerUi.kt` görünüm.
- İş akışları: `build.yml` (main → imzalı APK → yayın, sürüm = çalıştırma no), `pr-build.yml` (prefs denetimi, test, debug derleme), `daily-pick.yml` (liste yayından önce `scripts/facts.py`'den geçer), `list-check.yml` (liste kodu değişen PR'da listeyi gerçek kaynaklarla dener).

## Değişmez kurallar
- **Nuvio kodu değiştirilmez**; ekler `LeXia*.kt`'ye. İstisna yalnızca `scripts/lexia_lines.txt`'deki "LeXia:" satırlarıdır (her birinin nedeni: `docs/HISTORY.md`, "LeXia:" satırlarının dökümü): `PlayerScreen.kt`, `IPv4FirstDns.kt`, `PlayerPlaybackNetworking.kt`, `RedirectPinningDataSource.kt`, `PlayerRuntimeControllerErrorRecovery.kt`, `AutomaticSubtitleSync.kt`, `MetaRepositoryImpl.kt`, `PlayerRuntimeControllerInitialization.kt`, `PlayerRuntimeControllerMpv.kt`, `PlayerMediaSourceFactory.kt`, `StreamSpeedTester.kt`, `FrameRateUtils.kt`, `MatroskaChapterLoader.kt`, `EmbeddedSubtitleTimelineLoader.kt`, `PluginRuntime.kt`, `PluginManager.kt`, `PlayerRuntimeControllerSubtitleTiming.kt`. `scripts/check_lexia_lines.py` (pr-build) kaybolanı yakalar; yeni satır oraya, yeni dosya adı buraya da yazılır. Eksik bağımlılığa "LeXia stand-in" dolgu.
- **Nuvio ekranı/uygulaması asla görünmez**; her şey LeXia görünümüyle. **"Nuvio" adı hiçbir yazıda geçmez** (ayarlar dahil; "sağlayıcı", "yeni oynatıcı" denir). Nuvio'nun kendi yazıları `app/src/main/res/values*/lexia_names.xml` ile örtülür; Nuvio güncellenince yeniden üretilir.
- **R8:** Nuvio'dan yeni kütüphane gelince kuralı `app/proguard-rules.pro`'ya ekle; yoksa sürüm derlemesi sessizce bozulur.
- **Ayar anahtarı:** yeni anahtar türüyle `scripts/prefs_keys.txt`'ye; `MediaPlaybackStore`'da `val key = prefix(…)` sonra `"${key}_…"`.
- **Nuvio ayarları** `LeXiaNuvio` ile DataStore'a; tek seferlik varsayılan için `PLAYER_DEFAULTS` +1. DataStore nesneleri tekil.
- **Akıcılık:** sayfa açılışı/dönüşü/çıkışında (`onCreate/onResume/onPause`…) ve tuşa basınca ana iş parçacığında dosya okuma, JSON çözme, uygulama listesi, zevk/öneri hesabı yapılmaz; `Perf.later`/iş parçacığı (internet bekleyen iş `Perf.fetch`; kimsenin beklemediği iş parçacığı `Perf.belowScreen()` ile başlar). Görünmeyen ya da arkada kalan sayfada animasyon ve sayaç durur. `scripts/check_mainthread.py` (pr-build) denetler. Kayıtlar hep `applicationContext.getSharedPreferences` ile istenir (`Kept` diske arkada yazar); tam ekran resimli sayfanın kök kutusu `Layers`'tır (yalnızca görünen kat boyanır); gizlenen web oynatıcısına `onPause` denir, gizlemek onu durdurmaz (`HeroWeb.rest`). Yeni özellik eklerken her seferinde "bu, açılışı ya da geçişi yavaşlatır mı?" diye bakılır.
- **Arayüz:** kök kutu odaklanabilir yapılmaz (D-pad kilitlenir). **Görünüm (31 Aralık, kullanıcı onayladı):** zemin `ui.ground()`/`C.BG`, vurgu yeşil `C.LIME` (#D2FC58, üstünde `C.ON_LIME`), yazı tipi Manrope, kenar payı `TopMenu.SIDE` (84). "İzle" hep yeşil; öbür düğmeler cam kapsül, seçilince beyaz zemin + koyu yazı; yeşil düğme, kart ve afiş seçilince beyaz halka (`HomeLook.Ring`). Filmin rengi yazıyı ve düğmeyi boyamaz. Sayfa adı `ui.heading` (sonunda yeşil nokta), üst yazı `HomeLook.eyebrow`. Filmli sayfalarda yazı solda, resim sağ üstte (`HomeLook.scene` + `Shades.HOME`). Büyük afiş genişleyip fragman oynatır (`OpenPoster`; ikincisi kurulmaz). Üst menü (`TopMenu`) film sayfasında yok; bölümler OK ile açılır, kumanda sayfaya geçince menü yukarı kayıp kaybolur ve sayfa yerini doldurur, en üstte ▲ geri getirir (`givesWay`; ana ekranda satırlara inince). **Uygulama çekmecesi yalnızca ana ekranda.** Dönen renk paleti, dönen afiş yok. Oynatıcılarda ses/görüntü logolarımız kalır. Kaynak sayfasında üst düğme yok, seçenekler Menü tuşunda. Açılış animasyonu (`Opening`, 1,95 sn) yalnızca LeXia başlarken; tuş onu atlatır, ana ekran arkasında kurulur.
- **Yayın:** APK yalnızca `exxsss/Lxialnch` deposu, `qe46fjffumnk` dalına (`Net.MIRROR`); **ad asla değişmez**. Cloudflare `lexia-tv`; eski `lexialauncher` silinmez. `versionCode` = 2000 + çalıştırma.
- **Bilgi doğruluğu:** kullanıcının bildirdiği her yanlış bilgi (tarih, platform, "yeni") `facts.py` kuralı ya da kalıcı test olur. "Yeni" denecek yer `Arrivals`'tan sorar.
- **Oynatıcı ve kaynak hataları:** bulunan her hata önce `PlayerStartTest`/`ResumeSourceTest`'te kırmızı yanan bir teste dönüşür, sonra düzeltilir. Değişmez: ekran sonsuz beklemez, doğru kaynak suçlanır, doğru bölümden sürülür; elle seçilen kaynak kendiliğinden değiştirilmez ya da kapatılmaz.
- Sırlar: `SIGNING_P12_BASE64` (imza anahtarı; depoda tutulmaz, `build.yml` parmak iziyle doğrular), `KEYSTORE_PASSWORD`, `TMDB_KEY`, `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `DIST_TOKEN`, `GEMINI_KEY` (yalnızca günlük iş ve dosya deposunun sırrı; TV `/ai` üzerinden sorar; **APK'ya asla**).

## Akış
1. `git fetch origin main && git checkout -B <dal> origin/main`
2. `bash scripts/dev-setup.sh`; `ANDROID_HOME=/opt/android-sdk gradle --no-daemon -q -I scripts/mirror.init.gradle :app:compileFullDebugKotlin` (yansıma şart, Maven 429 verir). Ayar değiştiyse `python3 scripts/check_prefs.py`. Ağır yerel test yok.
3. Commit → push → PR → `pr-build` yeşil → squash birleştir (`expectedHeadSha` 40 karakter) → `build.yml` sürüm no. "Yayınlama" derse PR bekler.
