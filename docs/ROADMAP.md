# LeXia Yol Haritası

Son güncelleme: 29 Kasım 2026 · Kaynak: `docs/HISTORY.md`, `PROGRESS.md`, kullanıcı istekleri.
Kurallar: ID'ler kalıcı, silinmez, yeniden kullanılmaz. Reddedilenler `HISTORY.md` "Reddedilenler"de; buraya yeniden yazılmaz.
Kısaltmalar: **Ö** öncelik (P0–P3) · **B** büyüklük (S/M/L/XL) · **D** durum · **Bağ** bağımlılık · **Test**: O = otomatik (birim testi / pr-build), TV = kullanıcının TV'de elle denemesi.
Genel not: hiçbir özellik TV'de tam doğrulanmadı; "DONE" = kodda var + derlendi. TV onayı gelince "✓TV" eklenir.

## Durum özeti (var olanlar, yeniden TODO yapılmaz)

Ana ekran (hero, uygulama rafı, satırlar taşı/gizle, sol panel), Keşfet (Süz, Akıllı bul, TMDB'den daha fazla), film/dizi sayfası (bölümler, oyuncular, benzerler, nerede izlenir), Takvim, Hafta sonu rehberi, Sinema Gecesi, İzlediklerim, Listem/takip, bildirimler, genel arama, fragman sayfası (yerel oynatıcı + YouTube yedeği, Streailer, Türkçe altyazı, HUD, bitiş kartı), ekran koruyucu (fragman maratonu), Nuvio kaynak araması + oynatıcı (LeXia görünümü, perde, kare hızı, sinema sesi), favori kaynak, akıllı kaynak hafızası, 1080p alt sınır, çökme kalkanı, hafif mod, güncelleyici.

---

## 1. Stability & Security

**LX-001 — Depo güvenlik denetimi (açık depo + imza dosyası)** · Ö P0 · B S · D REVIEW (denetim 29 Kasım)
- Sonuç: geçmişte (103 commit) açık anahtar/şifre yok; `.pem`ler herkese açık kök sertifikalar; APK kaynağında kullanıcı adı/e-posta yok (yalnızca izinli `Net.MIRROR`). Gizli depo önerilmez: Actions ~16 günde 516 çalıştırma (~4 dk) ≈ ayda 3.900 dk, gizli depo ücretsiz sınırı 2.000 dk. `signing.p12` geçmişte zaten açık; silmek koruma sağlamaz, tek koruma şifre gücü.
- Bulunan tehlike → **LX-001a**: `build.yml` (55–61) `signing.p12` yoksa **yeni anahtar üretip depoya ekliyor** → TV güncelleme alamaz. Dosya yoksa derleme durmalı. · Ö P0 · B S · D TODO (onay bekliyor)
- Kullanıcıya: `KEYSTORE_PASSWORD` uzun ve rastgele mi (≥20 karakter)? Zayıfsa anahtar değişimi yalnızca Android imza döndürme (APK v3 rotation) planıyla, ayrı iş.
- Durum: depo **herkese açık**; `app/signing.p12` depoda. Şifre sırda (`KEYSTORE_PASSWORD`), yine de dosya + zayıf şifre = risk.
- Yapılacak: (1) depoyu gizliye almanın etkisi: yayın `exxsss/Lxialnch` + Cloudflare'den, `Updater` bu depoya bakmıyor mu doğrula; Actions dakika sınırı (gizli depoda ücretsiz dakika azalır) hesapla. (2) git geçmişinde açık anahtar/şifre taraması. (3) APK'da kullanıcı adı/e-posta/depo adresi yok kontrolü.
- **İmza anahtarı değiştirilmez/silinmez/döndürülmez** (güncellemeler kırılır). Yalnızca erişim daraltılır.
- Başarı: risk listesi + kullanıcı onayıyla uygulanan en az riskli adım. Test: O (pr-build, sürüm derlemesi imzası aynı: `apksigner verify --print-certs` eşleşir).

**LX-002 — Eski arama kodunun kaldırılması** · Ö P2 · B S · D DEFERRED
- `MediaAddonRepository.fetchStreams`, `NuvioJsRepository.fetchStreams`, kullanılmayan Nuvio ekran dosyaları. Kullanıcı Nuvio yolunu TV'de onaylayınca. Bağ: TV onayı. Test: O + TV (Oynat).

**LX-003 — Eski oynatma yolunun (PlaybackHttp) kaldırılması** · Ö P3 · B S · D DEFERRED
- "Nuvio oynatma motoru" ayarı + eski yol; kullanıcı "tamam" deyince. `PlayerActivity` bilerek kalır. Test: O + TV.

**LX-004 — Ertelenen kod sağlamlığı turu** · Ö P2 · B M · D DEFERRED
- `PROGRESS.md`: kullanıcı TV'den sorun bildirirse. Çökme kayıtları (`Guard`, Hakkında › son hata) üzerinden, tahminle değil.

**LX-005 — Çevrimdışı ve kötü veri dayanıklılığı** · Ö P2 · B M · D TODO
- İnternet yokken ana ekran/Keşfet/film sayfası: boş satır yerine son önbellek + tek, sakin "Bağlantı yok" durumu; eksik görsel/özet/puan olan kayıtlar düzgün görünür.
- Bağ: LX-012 (boş/hata görünümü). Test: O (eksik alanlı `pick.json` örnekleriyle birim testi) + TV (Wi-Fi kapat-aç).

## 2. Premium Design System

**LX-010 — Tasarım belirteçleri envanteri** · Ö P1 · B M · D TODO
- Renk (zemin/yüzey katmanları, `Fx.accent`/`LeXiaCinema.accent`), yazı boyutları, boşluk, köşe yarıçapı, gölge/parıltı, odak çerçevesi değerlerini tek dosyada topla (`Fx` genişletilir, yeni kütüphane yok). Kod değiştirmeden önce mevcut kullanım çıkarılır; sonra sapmalar düzeltilir.
- Başarı: ekranlar aynı değerleri kullanır; "seçili düğme beyaz zemin + koyu yazı" her yerde. Test: O (derleme) + TV (5 ekran fotoğrafı).

**LX-011 — Düğme ve odak bileşenlerinin tekleştirilmesi** · Ö P1 · B M · D PARTIAL
- Yapılan: ana düğmeler, fragman/oynatıcı cam düğmeleri, cila turu (24 Kasım). Kalan: Ayarlar, bildirim paneli, Takvim, Hafta sonu rehberi, diyaloglarda aynı düğme/odak stili. Bağ: LX-010.

**LX-012 — Ortak yükleniyor / boş / hata görünümleri** · Ö P1 · B M · D TODO
- Tek bileşen: iskelet afiş (yükleniyor), sakin boş durum, "Tekrar dene" düğmeli hata. Ana ekran satırları, Keşfet, film sayfası, kaynak sayfası, fragman. Bağ: LX-010.

**LX-013 — Diyalog ve açılır pencere stili** · Ö P2 · B S · D TODO
- Basılı tut menüleri, onaylar, seçim listeleri aynı cam panel, aynı açılış. Bağ: LX-010, LX-031.

## 3. Focus Engine & Navigation

**LX-020 — Odak denetimi (ekran ekran)** · Ö P0 · B M · D TODO
- Her ekranda: odak görünür mü, yükleme sonrası sıçrıyor mu, Geri doğru yere dönüyor mu, sayfa yeniden açılınca eski yer. Çıktı: sorun listesi → LX-021… alt işleri. Kök kutu odaklanabilir yapılmaz.
- Test: O (Robolectric odak testleri; mevcut test dizini `app/src/test`) + TV (kullanıcıya kısa kontrol listesi).

**LX-021 — İçerik yüklenince odak koruma** · Ö P1 · B M · D TODO
- Satır/ızgara geç dolunca odak seçilen öğede kalır; satır yer değiştirmesi (layout kayması) yok. Bağ: LX-020.

**LX-022 — Ekranlar arası odak geri yükleme** · Ö P1 · B S · D PARTIAL
- Yapılan: geri tuşunda ana ekranda yer (#64). Kalan: Keşfet, Takvim, İzlediklerim, arama sonuçları, film sayfası satırları. Bağ: LX-020.

## 4. Animation & Feedback

**LX-030 — Animasyon standardı** · Ö P2 · B S · D TODO
- Süreler (odak 150 ms, sayfa 250 ms, perde mevcut), eğriler, ölçek (afiş 1.08 gibi) tek yerde (`Fx`). Hafif modda kısalır/kapanır. Bağ: LX-010.

**LX-031 — Sayfa geçişleri** · Ö P2 · B S · D TODO
- Ana ekran → film sayfası → kaynak → oynatıcı geçişleri tutarlı (solma + hafif ölçek). Bağ: LX-030. Test: TV (akıcılık).

## 5. Home Screen

**LX-040 — Satır yönetimi tamamlama** · Ö P2 · B S · D PARTIAL
- Var: taşı/gizle. Kalan: "Varsayılan düzene dön", boş satırın kendiliğinden gizlenmesi, satırlar arası aynı yapım tekrar kontrolü.
- Test: O (tekrar/boş satır mantığı birim testi) + TV.

**LX-041 — Ana ekranda yükleme ve kayma** · Ö P1 · B S · D TODO
- Açılışta satırlar sabit yükseklikle yer tutar (iskelet), görseller gelince ekran zıplamaz. Bağ: LX-012.

## 6. Hero Experience

**LX-050 — Hero fragman ayarları** · Ö P2 · B S · D PARTIAL
- Var: sessiz fragman, hafif modda kapalı, 1080p, satırda gezerken dönmez. Kalan: Ayarlarda "Hero fragmanı: açık/kapalı/yalnızca beklerken", ses davranışı netliği. (Önceden yükleme reddedildi, eklenmez.)

**LX-051 — Hero hata/yükleme durumu** · Ö P3 · B S · D TODO
- Görsel/fragman gelmezse yumuşak geçişle sabit görsel; boş alan kalmaz. Bağ: LX-012.

## 7. Movies

**LX-060 — Film sayfası bilgi hiyerarşisi** · Ö P2 · B M · D REVIEW
- Var: logo, özet, oyuncular, benzerler, platform, renk. Yapılacak: TV fotoğrafıyla gözden geçirme; tekrarlanan bilgi, sıra (Oynat · Fragman · Listem), ekip (yönetmen/senarist) satırı. Bağ: LX-010.

## 8. TV Series

**LX-070 — Dizi sayfası sezon/bölüm gezintisi** · Ö P1 · B M · D PARTIAL
- Var: bölümler film sayfasında, resim/özet, izleme çubukları, "Devam et", sonraki bölüm, yeni bölüm bildirimi. Kalan: sezon değiştirince odak, izlenen bölüme otomatik konumlanma, "izlendi" işareti tutarlılığı. Bağ: LX-021.

**LX-071 — Otomatik sonraki bölüm tercihi** · Ö P2 · B S · D REVIEW
- Nuvio'nun sonraki bölüm ayarı var; LeXia Ayarlar'ında görünür mü, varsayılanı ne, kontrol et.

**LX-072 — Kanal dizileri (yerli TV dizileri) bölümü** · Ö P1 · B L · D REVIEW (tasarım aşaması)
- İstek (29 Kasım, kullanıcı "evet"): Show TV, ATV, Kanal D, Star, NOW, TRT gibi kanalların haftalık dizilerini tek yerde takip edip izlemek: hangi akşam hangisi, yeni bölüm çıktı mı, kaçan bölümü açmak.
- Sınır: **canlı TV reddedildi** → yayından sonra izleme. Kaynak sorusu kullanıcıda: resmî YouTube bölümleri / kanal uygulaması / kanal sitesi.
- Alt işler (tasarım onayından sonra kesinleşir): LX-072a yayın takvimi verisi (`pick.py`, TMDB `with_origin_country=TR` + `with_networks`), LX-072b "Kanal dizileri" sayfası/satırı, LX-072c bölümü açma yolu, LX-072d mevcut takip/bildirimle birleştirme.
- Bağ: kullanıcı cevabı. Test: O (veri ayrıştırma) + TV.

## 9. Trailer Experience

**LX-080 — Fragman listesi ve seçimi** · Ö P2 · B M · D TODO
- Film sayfasından birden fazla fragman (fragman, teaser, Türkçe dublaj) listesi; oynarken değiştirme. Mevcut oynatıcı kullanılır, ikinci sistem yok.

**LX-081 — Fragman hata/tekrar dene ekranı** · Ö P2 · B S · D PARTIAL
- Var: YouTube yedeği, 30 dk dinlenme. Kalan: premium hata kartı + "Tekrar dene" + "Film sayfası". Bağ: LX-012.

**LX-082 — Fragmandan çıkış ve odak dönüşü** · Ö P2 · B S · D REVIEW
- Fragmanı açan ekrana, açan öğeye dönüş (ana ekran, Keşfet, takvim, koruyucu). Bağ: LX-022.

## 10. Source Selection

**LX-090 — Kaynak kartlarında karşılaştırma** · Ö P2 · B M · D PARTIAL
- Var: rozetler, otomatik en iyi kaynak, favori, hafıza, 1080p alt sınır. Kalan: ses dili/Türkçe altyazı/boyut tek bakışta; süzgeç (yalnızca Türkçe, yalnızca 4K). Nuvio kodu değişmez; LeXia görünümünde.

## 11. Content Discovery

**LX-100 — Keşfet cila ve odak** · Ö P3 · B S · D REVIEW
- Son düzeltmelerden (üst üste binme, sıralama) sonra TV fotoğrafıyla kontrol.

## 12. LeXia Intelligence

**LX-110 — İzleme istatistikleri** · Ö P2 · B M · D TODO
- `WatchHistory` verisinden: film/dizi/bölüm sayısı, toplam süre, en çok tür, aylık. İzlediklerim sayfasının üstünde sade bir bölüm; ayrı panel kalabalığı yok. ("LeXia Özet" reddedildi: yıllık özet kartı yapılmaz.)

**LX-111 — Önerinin nedeni** · Ö P3 · B S · D TODO
- "Sana göre" satırlarında kısa neden ("X'i beğendiğin için"). ("Senin için" satırı reddedildi; yalnızca mevcut satırlara neden yazısı.)

**LX-112 — Özel listeler** · Ö P3 · B M · D TODO
- Listem dışında adlandırılmış listeler (ör. "Hafta sonu"). Yedeğe dahil.

Not: Sinema Gecesi (film gecesi/rastgele seçim) var; Movie Night için yeni iş açılmaz, geri bildirim gelirse onun üstüne.

## 13. Personalization

**LX-120 — Ayarlar düzeni gözden geçirme** · Ö P3 · B S · D TODO
- Yeni ayarlar (LX-050, LX-110) mevcut kategorilere; sekme/arama/renkli ikon eklenmez (reddedildi). İzleme geçmişini silme/duraklatma (gizlilik) Bakım altında.

## 14. Performance

**LX-130 — Ölçüm temeli** · Ö P1 · B S · D TODO
- Açılış süresi, bellek, görsel yükleme süresi için hafif kayıt (yalnızca test modunda, Hakkında › 7 kez OK). Ölçmeden optimizasyon yapılmaz. ("Açılışı hızlandırma" ayrı iş olarak reddedildi; bu yalnızca ölçüm.)

**LX-131 — Görsel bellek ve uzun oturum** · Ö P2 · B M · D TODO
- `Img.run` kuyruğu, bitmap boyutları, saatlerce açık kalan ana ekran/koruyucu. Bağ: LX-130.

## 15. Testing & QA

**LX-140 — TV kontrol listesi** · Ö P1 · B S · D TODO
- Kullanıcının telefondan izleyebileceği 10 maddelik kısa liste (ana ekran, film, dizi, fragman, kaynak, oynat, geri, ayarlar). Her sürümde değişen bölüm işaretlenir.

**LX-141 — Odak ve mantık birim testleri** · Ö P2 · B M · D TODO
- Mevcut `app/src/test` üstüne: satır tekrar/boş, odak geri yükleme, eksik veri. pr-build'de çalışır. Bağ: LX-020.

## 16. Release Quality

**LX-150 — Sürüm kontrol listesi** · Ö P2 · B S · D TODO
- pr-build yeşil + imza aynı + değişen ekranın TV maddesi + bilinen sorunlar + kısa sürüm notu. Bu dosyaya ek.

---

## Fazlar

1. **Temel** (1. hafta): LX-001, LX-020, LX-140, LX-130
2. **Premium dil** (2. hafta): LX-010, LX-012, LX-011, LX-021, LX-022
3. **Ana ekran ve dizi** (3. hafta): LX-041, LX-040, LX-070, LX-072 (tasarım onaylıysa)
4. **Sinema** (4. hafta): LX-081, LX-082, LX-080, LX-090
5. **Zekâ ve cila** (sonra): LX-110, LX-111, LX-112, LX-030/031, LX-050/051, LX-060, LX-131, LX-150

## Bağımlılıklar (kritik yol)

LX-020 → LX-021/LX-022 → LX-070, LX-082
LX-010 → LX-011, LX-012, LX-030 → LX-041, LX-051, LX-081, LX-005
LX-130 → LX-131
Paralel: LX-001, LX-140, LX-072 tasarımı, LX-090.

## 4 haftalık plan

| Hafta | Hedef | İşler | Doğrulama |
|---|---|---|---|
| 1 | Güvenlik + odak sorunlarının listesi | LX-001, LX-020, LX-140, LX-130 | pr-build, imza aynı; kullanıcı TV listesiyle 1 tur |
| 2 | Tek tasarım dili, odak düzeltmeleri | LX-010, LX-012, LX-021, LX-022 | Birim testleri; TV fotoğrafları |
| 3 | Ana ekran kayması, dizi gezintisi, kanal dizileri | LX-041, LX-070, LX-072a–b | TV: açılış, sezon değiştirme |
| 4 | Fragman ve kaynak cilası | LX-081, LX-082, LX-090 | TV: fragman hata/çıkış, kaynak seçimi |

## Değişiklik kaydı

- 29 Kasım 2026: ilk sürüm (LX-001…LX-150). LX-072 kanal dizileri eklendi.
