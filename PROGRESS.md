# Süren iş: yeni görünüm (31 Aralık)

Kullanıcı afterlight.stream'in görünümünü beğendi, 13 çizimi onayladı ("Bu halini sevdim"): bizim düzen ve özellikler o görünüme uyarlanır, bütün bölümlerde. En sonda bütün ayrıntılar kullanıcıya kısa anlatılır. Arşivi genişletme SONRA konuşulacak (kullanıcı açınca). Dönen renk paleti istenmiyor.

## Dil
- Zemin #0B0C0E, düğme #191A1D, yazı #F9F9F6, vurgu yeşil #D2FC58 (üstünde #151A09). Yazı tipi Manrope (kelime arası genişletilmiş dosyalar). Kenar 84.
- `TopMenu`: solda LeXia, ortada Ana Ekran · Filmler · Diziler · Platformlar · Yerli Diziler (kullanıcı "Yerli"yi açıklayıcı bulmadı) · Kütüphanem (açık bölümde yeşil nokta), sağda düğmeler ve saat. Bölümler OK ile açılır.
- Başlık: `ui.heading` (50/800, sonunda yeşil nokta). İzle yeşil + beyaz halka; öbür düğmeler cam kapsül, seçilince beyaz.
- Afiş 276×414: ad ve bilgi altında, puan solda üstte, işaret sağda üstte, etiket yeşil solda altta (`Badges`). Üstünde durunca genişler, fragman oynar (`OpenPoster`; ikinci sistem kurulmaz).
- Platform kartında gerçek logo (`PlatformMark`; kullanıcı istedi). pick.json'daki "HBO Max" logosu BluTV'nin, kullanılmaz.

## Durum
Kullanıcı (31 Aralık): "görünümü değişmeyen yer kalmasın, her yer daha iyi olmalı"; durmadan, beklemeden; hiçbir özellik atlanmaz, geliştirilebilir. "Takip et" düğmeleri görünür olacak.
- [x] Ana ekran, uygulama çekmecesi, Filmler, Diziler, Platformlar, Yerli Diziler
- [~] "Güncelleme geldi" düğmesi (`UpdateCapsule`) ve bildirim şeridi (`NoticeCapsule`)
- [~] Film/dizi sayfası (`DetailActivity`): açılış kartı kalktı, tek sayfa, `Shades.HOME`; Takip et adıyla durur
- [ ] Kaynaklar (`MediaSourcePickerActivity`), kişi sayfası, fragman sayfası, film oynatıcısı (`LeXiaPlayerUi.kt`)
- [ ] Arama, Kütüphanem, Takvim, Ayarlar, bildirim paneli, pencereler (`Dialogs`, `Glass`)
- [ ] Uyku ekranı (`SaverActivity`, `SaverExtras`, `SaverWords`, `PageSaver`)
- [ ] Sinema Gecesi, Hafta Sonu, Afiş Duvarı, Düello, Sahne, Resmini seç, Platformda bu ay, Eklentiler, Kurulum, Ana ekran rehberi, SafeActivity, `AppsActivity`, uygulama değiştirici
- [ ] CLAUDE.md görünüm kuralları, HISTORY, bütün testler, yayın, kullanıcıya kısa anlatım

Çizim: `LEXIA_LIST=pick.json … --tests '*HomeShotsTest'` → `app/build/shots/ana-*.png`.

## Onaylı çizimler: oynatıcı, fragman, logolar (31 Aralık)
- Logo: 4 numara (yeşil kare, oynat işareti); kondu.
- Ses/görüntü logoları (`QualityBadges`, `LeXiaQualityBadge`) kalır, kendi çizim ve renkleriyle: film sayfasında ve fragman seçeneklerinde bilgi satırının altında; film oynarken çubuğun üstünde sağda; duraklatınca bilgi satırının altında; kaynak kartının en alt satırında (kalite büyük yazılır).
- Fragman: altyazı ortada; altta küçük logo, "RESMİ FRAGMAN", fragmanın kendi kalitesi, "▲ Seçenekler", yeşil çubuk (süreler iki ucunda). ▲: solda logo, bilgi, logolar, hikâye; İzle, Listem, Fragmanlar, ses/altyazı, Oyuncular, Detaylar; sağda sıradaki.
- Film durunca: aynı düzen, bilgi satırında "Bitiş 23:29".
