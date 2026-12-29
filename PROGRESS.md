# Süren iş

Yalnızca birden çok oturuma yayılan işler için. Bitince ilgili madde silinmez, "Bitti" olarak işaretlenir ve kısa tutulur.

## Büyük geliştirme (9 Aralık, kullanıcı onayladı; sırayla, her adım ayrı güncelleme, her adımdan sonra kullanıcı onayı)

1. **Sağlam içerik kimliği + izleme durumu** (`TitleIds`, `WatchState`): bitti (#186).
2. Kaynak seçimi: süreli ceza, takılma hafızası, seçim nedeni: bitti (#186).
3. **Bitti (#187):** oynatıcı ve fragman (Nuvio motoru ve çalışan özellikler yeniden yazılmaz): sonraki bölüm geri sayımı ayarı (aç/kapa, süre); fragman ekranı tuş/odak/geri/oynat/sarma davranışı ana oynatıcıyla aynı; fragman açılırken resim korunur; hafif çizim modu (cihaza ve ölçülen çizim hızına göre, iki mod arasında güvenli geçiş); altyazı kutusu koyuluğu ve kenar kalınlığı. **Asla:** resimli zaman çizelgesi, küçük resimli sarma, video kareleri; klasik çubuk kalır.
4. **Bitti (#188):** Devam Et: "Eskiler" bölümü, geçmişi silmeden listeden kaldırma, yedekte kayıt kayıt birleştirme (#187); yeni sezon bildirimi (`SeasonWatch`, izlenen 25 dizi günde bir), başka kurgu/süre farkında kalınan yer orantılı kayar (`LeXiaResume`).
5. **Bitti (#188):** Keşif: oyuncu/yönetmen/benzer sinyalleri ve gerekçesi (`ForYou`), "Senin için" satırı, "Zevkimi sıfırla", cümleyle arama yeni cümleler ("X tarzında", "sonu şaşırtan", "temposu yüksek", film/dizi).
6. **Bitti (#188):** Keşfet › Süz'e Oyuncu/Yönetmen/Dil (ülke vardı); aynı IMDb kimlikli tekrarlar ayıklanır; film sayfasında "Kaynak aranacak yerler"; kendi listeler (`MyLists`: film sayfasında "Listeme ekle" basılı tut, Keşfet › Listelerim).
7. **Bitti (#188):** film sayfasında senaryo/görüntü/müzik/kurgu/yapımcı ve film serisi satırı; bölüme basılı tut: izlendi/izlenmedi/buraya kadar; kişi sayfasında "Takip et" (`Follow`, TMDB kimliğiyle); "Yeni fragman çıktı" bildirimi (`TrailerWatch`, Listem, Ayarlar › Bildirimler).
8. **Bitti (#188):** yeni satırlar "Yeni sezonlar", "Takip ettiklerin", "Kendi listelerin" (boşken gizli); elle sıralanmadıysa son izlenenlerin çoğu diziyse Top 10 dizi üste (`seriesHabit`); varsayılana dön "rowsByHand"ı da siler. Sekiz adım TV'de henüz denenmedi.

## Bekleyenler (1 Aralık 2026)

- **Kabul edildi (9 Aralık), hepsi bitti (10 Aralık; 10 "Platformda var" rozeti olarak, "Netflix'te aç" kullanıcı istemedi; 13 ve 16 zaten vardı):** (1) hazır derleme profili; (2) APK küçültme; (10) film sayfasında "Netflix'te var" rozeti + tek tuşla o uygulamada aç; (11) afişte "TR Dublaj / TR Altyazı" cam rozeti; (13) canlı afiş (odakta hafif eğilme + ışık yansıması); (15) cam bildirim kapsülü (üstten kayar, 3 sn); (16) yaylı hareket; (26) kaynak kartında "Bu siteyi önerme" (Ayarlar'dan geri); (28) sonraki bölüme oynatıcı kapanmadan geçiş; (29) Türkçe altyazı kaynak sayfasında önceden hazır; (30) iki kaynak yarışı (ilk ikisi birlikte açılır, önce görüntü veren kalır). Ayrıca 5 Aralık'tan (a) ve (b). "Film 3,5 sn'de başlasın" gerekmedi: oynatıcı zaten 3 sn tamponla başlıyor. Renkli tuşlar zaten vardı; Yeşil = Yarım kalanlar yapıldı.


- **İmza anahtarı depodan çıkarıldı:** Bitti (#131 birleşti, sonraki derlemeler imzalı geçti). Anahtarı yenileme kararı kullanıcıda.
- **Güvenilirlik turu (#130, sürüm 120):** yayınlandı; TV'de henüz denenmedi.
- **Altı küçük iş (bildirim, kişi sayfası, dizide kalan süre, TV'ye uygun kaynak, altyazı görünümü, fragman ayarı):** yayınlandı; TV'de henüz denenmedi.
- **Sürüm 75–85 ve TV geri bildirimleri:** Bitti.
- **Ertelenen kod sağlamlığı turu:** Bitti (#130).
- **Diğer ekranlar yeni görünüm (1 Aralık):** fragman, hafta sonu, arama, kütüphane, kaynak listesi, afiş duvarı, düello, platformlar, takvim, ayarlar HomeLook diline geçti. **TV'de henüz denenmedi.**
- **Diğer ekranlar ikinci tur ve cila (1 Aralık):** kaynak süzgeci ve kartları taslağa birebir, Kütüphanem yatay kartlar, film gecesi, film sayfası sekmeleri; hizalama ve renk hataları düzeldi. **TV'de henüz denenmedi.**


## 4 güncelleme (6 Aralık, kullanıcı kabul etti; bu sırayla)

1. **Hız:** sonraki bölüm son 5 dk'da aranır; arama film sayfası açılınca; son 10 aramada sonuç vermeyen sağlayıcı beklenmez; kaynak sayfasında oynatıcı + siteye bağlantı önceden. **Yayınlandı, sürüm 147 (#160).**
2. **Oynatıcılar:** Ses ve Altyazı tek panel; Ses/Altyazı/Kaynak/Bölümler panelleri LeXia camında (PlayerScreen'de yeni "LeXia:" yeri izinli); ortadaki 10 sn/Oynat düğmeleri kalkar; fragman ve film oynatıcısı tek görünüm (yuvarlak cam düğmeler, tuşlar aynı); fragmanda da Ses ve Altyazı paneli. **Yayınlandı, sürüm 148 (#161).**
3. **Apple TV hissi:** afiş büyüyerek film sayfasına dönüşür; ana ekran ve Keşfet'te derinlik (arka resim hafif ters kayar); Yarım kalanlar yatay sahne kartları. **Yayınlandı, sürüm 149 (#163).**
4. **Özellik:** film sayfasında sahne resimleri yavaşça değişir; aramada yazım hatası affı; "Türkçe dublajı çıktı" bildirimi; yanlış dosya kalkanı; film sayfasında orijinal ad; sezona göre değişen dizi sayfası. **Yayınlandı, sürüm 150 (#164).**

Dördü de TV'de henüz denenmedi.

Film başlama süresi: oynatıcı zaten 3 sn tamponla başlıyor, değişiklik gerekmedi (9 Aralık).
- **Canlı TV kaldırıldı (9 Aralık, kullanıcı istedi):** bütün kodu silindi; LeXia film/dizi üzerine. Geri istenirse git geçmişinde (#174, #176, kapatılan #182).

## Akıllı veri: Gemini (13 Aralık, kullanıcı onayladı; ücretsiz anahtar `GEMINI_KEY`, az token; anahtar APK'da değil, dosya deposunun `/ai` kapısında)

Kurallar: ayar satırı yok; kaynak sayfasında yapay zekâ yok (çok token); her yapım bir kez sorulur, işin çoğu günlük işte (GitHub), TV yalnızca açtığı ve dosyada olmayan yapımı sorar (günde en çok 25).

1. **Veri (bu güncelleme):** `scripts/enrich.py` (pick.py'den sonra): TMDB'den ücretsiz düzeltmeler (başka ülkenin yaş sınırı, başka dilde fragman/logo, okunmayan alfabedeki ad, fazla boşluk) + Gemini: boş Türkçe özet/slogan (İngilizceden), Türkiye'deki ad, tür/anime, hava, konu, aile notu → `pick.json` ve `ai.json`; TV `Smart.kt` (film sayfasında "Aile için", boş bölüm adları/özetleri). **TV'de henüz denenmedi.**
2. Kategoriler: satır temizliği, Keşfet › Süz'e "Ruh hali" ve "Konu" (ai.json'daki etiketlerle).
3. Keşif: akıllı arama, "Senin için"de gerekçe, akıllı benzerler, doğru fragman.
4. Platformlar (yalnızca gelenler, gelecekler değil): #212 sonucuna bakılır; TOD/Tabii/Exxen/Gain'de eksik kalırsa sitelerini okuma denemesi (önce token'sız).

## Öneri listesi (23 Aralık, kullanıcı onayladı: "Onunu da yap"; üç güncelleme: 1-2-9-10, 3-4-7, 5-6-8)

1. (Yapıldı) **Türkiye'de Netflix'in en çok izlenenleri:** ana ekrana satır. Kaynak: Netflix'in haftalık açık dosyası `netflix.com/tudum/top10/data/all-weeks-countries.tsv` (34 MB; `country_iso2` = TR, film ve dizi 10'ar; 23 Aralık'ta denendi, son hafta 20 Aralık). Günlük iş okur, `pick.json`'a yalnızca liste girer. Şimdiki Top 10 TMDB `trending`.
2. (Yapıldı) **Uyuyakaldığın yer:** kumandaya son basılan bölüm ve dakika saklanır; ertesi gün "Devam et"in yanında önerilir, uyurken geçen bölümler izlendi sayılmaz. Film sırasında soru yok.
3. (Yapıldı) **Nereden tanıyorum?:** film sayfasında oyuncunun altında "Dexter'da izledin" (yalnızca izlenenlerden; oynatıcıda yok).
4. (Yapıldı) **Resmini sen seç:** film/dizinin büyük resmi TMDB sahneleri arasından elle seçilir, her yerde o görünür (şimdi `Looks` kendisi seçiyor).
5. (Yapıldı) **Rakamla arama:** rakam tuşlarıyla (3-8-6-3 = Dune), en bilinen birkaç bin yapımda. Önce kumandada rakam tuşu var mı sorulur.
6. (Yapıldı) **Kendi satırın:** Keşfet › Süz'de yapılan seçim (ör. Kore, gerilim, IMDb 7+) ana ekrana kendini yenileyen satır olarak eklenir.
7. (Yapıldı) **Birlikte yaptıkları:** kişi sayfasında, gelinen filmin yönetmeni/oyuncusuyla ortak yapımları (TMDB `discover`, iki kişi birden).
8. (Yapıldı) **Öğrenen "Girişi atla":** giriş zamanı bilinmeyen dizide elle atlanan yer öğrenilir, sonraki bölümde düğme çıkar; emin değilse çıkmaz.
9. (Yapıldı) **Bir bölüm daha?:** sonraki bölüm kartında bitiş saati ("00.50'de biter").
10. (Yapıldı) **Geri al:** "Bana önerme", "Listeden kaldır", "İzlendi say" sonrası cam kapsülde birkaç saniye "Geri al".

## Oynatıcının sesi (26 Aralık, kullanıcı kabul etti; bu sırayla)

1. OK tuşu, hatırlanan gecikme ve yükseltme, "Ses tarzı", LeXia Sinema Sesi: bitti. **TV'de henüz denenmedi.**
2. Salon hissi (filmin türüne göre; konuşma kuru kalır) ve TV'nin sesi kapanınca Türkçe altyazı, açılınca gitmesi: bitti. **TV'de henüz denenmedi.**

## Kapsamlı denetim (29 Aralık, kullanıcı istedi; küçük ve kanıtlı düzeltmeler uygulanır, veri biçimi değişikliği onaya sunulur)

1. **Harita:** `app/` (ana ekran, film, kaynak sayfası, yedek, güncelleme) → `NuvioSearch`/`LeXiaNuvio` (eklenti ve sağlayıcı araması) → `LeXiaPlayerActivity`. 4 TODO var, hepsi dış kaynaklı `MatroskaExtractor.java`'da.
2. **Güvenlik (bakılan):** `PluginManager`, `PluginRuntime`, `PluginDataStore`, `LeXiaPlaybackSecurity`, `MediaAddonRepository`, `Backup`, `Updater`, `SpeedHints`, `Net`, `AndroidManifest`, WebView sayfaları, `functions/ai.js`, iş akışları. Kırmızı testle kanıtlanıp düzeltilenler: sonsuz dönen sağlayıcı kodu hiç durmuyordu; sağlayıcı kodu modeme/ev aygıtlarına istek atabiliyordu; depo, eklenti, canlı kaynak listesi, altyazı, yedek ve hız listesi indirmelerinde gerçek boy sınırı yoktu; `Net.postText`/`post` bağlantıyı açık bırakıyordu. Açık çıkmayanlar: sağlayıcı adıyla klasör dışına çıkma (testi var), yönlendirmede başlık sızması, güncelleme imzası.
3. **Performans (bakılan):** `Perf`, `Img`, `Net` önbelleği, `Workers`, sayfa kapanışları, `HeroTrailer`. Yeni darboğaz kanıtlanmadı; optimizasyon yapılmadı.
4. **Oynatıcı ve kaynak (bakılan):** `LeXiaPlayerActivity`, `LeXiaRescue*`, `SourceMemory`, `MediaPlaybackStore` ve `MediaSourcePickerActivity`'nin akış kısımları. Yeni hata bulunmadı.
5. **Test:** `LeXiaPluginGuardTest` (gerçek sağlayıcı motoru: `scripts/quickjs_here.py`, `LEXIA_QUICKJS`), `BackupBackTest`, `SpeedHintsTest`, `NetResilienceTest` ekleri.
6. (Yapıldı, 29 Aralık; kullanıcı: "Çözülmemiş riskleri de çöz") **Yedek adresi:** koddan tek SHA-256 ile çıkıyordu, adresi gören kodu dakikalarda deneyerek bulabilirdi. Adres artık yavaş anahtardan çıkar, yeni kodlar 12 harf. 8 harfli kodlar çalışır, eski adresteki yedek okunur; eski kopya 90 günde kendiliğinden ya da yedek silinince gider. Eski kodu olan, yedeği kapatıp açarsa 12 harfli kod alır.
7. **Koşular (29 Aralık, son hâli):** `nuvio` 266 test geçti; `app` 1389 testin 1387'si geçti. Kalan ikisi bu bulut makinesinden, değişmemiş kodda da aynı: `NetTogetherTest.aSilentServerIsLeftAloneForAMoment` (vekil sunucu), `PlayerStartTest.nothingClosesWhileTheViewerChooses` (açılış 4 sn'yi geçiyor). Python 197, node 101, iki deneme paketi derlendi, `app` lint'i temiz; `nuvio` lint'i eski bulgularla kırmızı. `pr-build` ve imzalı sürüm derlemesi henüz çalışmadı.
8. (Yapıldı) **minSdk 26:** `nuvio` `java.time` ve `java.util.Base64` kullanıyor, Android 7'de çalışmıyordu. Android 7 TV artık güncellenemez; Google TV'yi etkilemez.
9. (Yapıldı) **Altı büyük sayfa + `SaverActivity` + `PlayerActivity`** baştan sona okundu (salt görünüm satırları süzülerek). Kırmızı testle kanıtlanıp düzeltilenler: "Senin için" internet yokken durmadan yeniden soruyordu (`ForYouOfflineTest`); eklentinin çok büyük bölüm numarası okunan her yerde hata veriyordu (`HugeEpisodeNumberTest`); geçmiş akşam planı "Yarın" yazıyordu ve saat yazısı iki yerden sorulunca karışıyordu (`MovieNightWordsTest`); fragman çevirisinde sayıyla yazılan işaret bozuluyordu (`TrailerWordsTest`). TV'de henüz denenmedi.
