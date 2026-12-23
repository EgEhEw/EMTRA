# EMTRA 1.5.0 ekran betikleri

## Paketi ve ekranı seçme

Betikler etkin kaynak paketinden yüklenir. Depo yalnızca kaynak kimliğini saklar. Her istemcinin aynı görseli üretmesi için paketi her istemcide etkinleştir. Yeni dosya eklediğinde **F3+T** kullan.

| Yüzey | Örnek paket yolu | Çizim alanı |
| --- | --- | --- |
| Multimedya | `assets/emtra/multimedia/scripts/next_station.js` | 640 × 360 |
| GIF üzerine bilgi şeridi | `assets/emtra/multimedia/scripts/route_banner.js` | 640 × 360 |
| Güzergâh tabelası | `assets/emtra/route_maps/scripts/line_stops.js` | 1440 × 160 |

**Multimedia → Screens** düğmesinden **All screens** ile ortak içeriği düzenleyebilir veya oklarla vagon değiştirip **Left 01**, **Right 01** gibi bir ekran seçebilirsin. Seçimle birlikte önizleme başlar. **Preview** görüntüyü büyütür. **Restart** açılışı baştan oynatır. Önizleme, ABB gibi model ve çerçeve kimliği tanımlayan paketlerde ekranın bulunduğu model grubunu karşıdan gösterir. Model verisi eksikse ekran içeriği tek başına gösterilir.

**GIF playlist** ve **Script** seçilen ekranı düzenler. İlk değişiklikte o ekrana ortak liste ve betik kopyalanır. Yıldızlı ekranlar kendi ayarlarını kullanır. **Use shared content** seçilen ekranı ortak ayara döndürür. Tüm ekranları ortak ayara döndürmek için **All screens → Reset overrides → Confirm reset** seç. Açılış ve parlaklık her zaman ortaktır.

**Route Map** sekmesinde **Automatic** veya **Manual** seç. **Panel** düğmesini **Scripted** konumuna getir ve **Select route script** listesinden betiği seç. Otomatik modda **Select route script** kısayolundan da doğrudan betik seçebilirsin. Scripted dijital ekran gibi seferde çalışır. Saydam bölümlerde standart harita görünür. **PNG** sabit pano olarak kalır.

Betik listesinde **Back** seçimi korur. **Clear selection** betiği kaldırır. **Save** ile değişiklikleri depoya uygula. Multimedya önizlemesi örnek T4 verisinde kapıların açılışını gösterir. Güzergâh önizlemesi seçilen rotada beş saniyede bir sonraki durağa geçer.

## Sandbox ve izinler

Varsayılan **Local sandbox ON** modunda EMTRA yalnızca aşağıda tanımlanan JavaScript alt kümesini yorumlar. JCM gerekmez. Betik salt okunur MTR sefer bilgilerini kullanır ve EMTRA ekranına çizim yapar. Genel Java veya eklenti sınıflarına, dosyalara, ağa ve oyun nesnelerine erişim sağlanmaz. Tanınmayan komutlar, döngüler ve değişken tanımları reddedilir. Betik eksikse veya çalışmazsa normal ekran akışı devam eder.

**Local sandbox OFF** için uyumlu JCM gerekir. Bu seçenek seçili dosyayı JCM’nin Rhino motorunda **tam Java yetkisiyle** çalıştırır. Dosyalara ve ağa erişebilir. Yalnızca kodunu incelediğin bir dosyaya izin ver. Mod listesinden **EMTRA → Config → Genel → Yolcu ekranları · Yerel sandbox** bölümünü aç. İlgili betiğin **Açık** düğmesine bas, dosya kimliğini ve özetini kontrol ederek onayla. Onay aynı dosyayı kullanan bütün ekranlar için bu istemcide hemen geçerlidir. Depo ve hazır ayar dosyaları izin taşımaz. Sandbox’ı tekrar açmak için aynı bölümde betiğin **Kapalı** düğmesine bas. Kaynaklar yeniden yüklenince veya oyun kapanınca bütün izinler sıfırlanır. Daha önce çalışmış bir kodun etkileri otomatik geri alınmaz.

## Betik yazma

Dosya UTF-8, en fazla 32 KiB olmalı. Yalnızca bir `function render(screen, trip)` tanımla. Parametreleri bu sırada ve bu isimlerle kullan. Koordinatlar sol üstten başlar. Metin için y değeri yazının taban çizgisidir. Aşağıdaki örnek GIF’in üstüne hareketli bir şerit çizer.

```js
function render(screen, trip) {
    screen.rect(0, screen.tween(360, 264, 450), 640, 96, "#ed102436")
    if (trip.doorsOpen) {
        screen.text(trip.station, 24, 319, 32, "#ffffff")
    } else {
        screen.text(trip.nextStop, 24, 319, 32, "#ffffff")
    }
}
```

| Komut | Davranış |
| --- | --- |
| `screen.rect(x, y, w, h, color)` | Dikdörtgen doldurur. |
| `screen.circle(x, y, radius, color)` | Merkezi x ve y olan daire çizer. |
| `screen.text(value, x, y, size, color)` | En fazla 128 karakter yazar. Boyut 8–96 aralığındadır. |
| `screen.stops(x, y, width, size, color)` | Rota tabelasında durakları ve hat rengini çizer. Aktif durak çevresinde en fazla 24 durak gösterir. |
| `screen.tween(from, to, ms)` | Sayısal bir argümanın yerine kullan. Değer, belirtilen sürede yavaşlayarak hedefe ilerler. Üst sınır 10 saniyedir. |

Renkleri `"#RRGGBB"`, `"#AARRGGBB"` veya `trip.color` olarak ver. Sayılarda tamsayı kullan. Sandbox en fazla 64 komut ve dört iç içe koşul kabul eder. Koşullar için `if (trip.doorsOpen)`, `if (trip.terminating)` ve `if (trip.nextStop)` kullanılabilir. `!` ve süslü parantezli `else` desteklenir.

| Alan | İçerik |
| --- | --- |
| `trip.route`, `trip.destination`, `trip.color` | Hat numarası, yön ve hat rengi |
| `trip.station`, `trip.nextStop`, `trip.followingStop` | MTR’nin hedef durağı, yolcuya gösterilecek sıradaki durak ve hedefin ardından gelen durak |
| `trip.doorsOpen`, `trip.terminating` | Kapı ve son durak durumu |
| `trip.stops`, `trip.stopIndex` | Rota betiklerinde durak listesi ve sıfırdan başlayan hedef indeksi. Eşleşme yoksa indeks -1 olur. Sandbox bu iki alanı `screen.stops` üzerinden kullanır. |

Birden fazla manuel rota seçilirse betik eşleşen aktif hattı kullanır. Eşleşme yoksa ilk geçerli seçim kullanılır. Standart alt harita seçili bütün hatları korur.

Multimedya betiği üç saniyelik giriş ekranından sonra başlar. GIF yoksa zemin siyahtır. Windows 10 filigranı en üstte kalır. Animasyon en fazla 20 kare/sn ile güncellenir. Sefer verileri değiştiğinde animasyon yeniden başlar. Sabit çizim önbellekte kalır. Dijital ekranların 64 blok sınırı betikler için de geçerlidir.
