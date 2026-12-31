# EMTRA 1.5.0 araç içi yolcu bilgilendirme kılavuzu

**Passenger Information** ile bir depoya bağlı araçların güzergâh tabelalarını, multimedya ekranlarını ve afişlerini ayarlayabilirsin. Ayarları bir aracın yapılandırma ekranından açarsın. **Save**, değişiklikleri deponun tamamına uygular.

Bu kılavuzdaki örnekler Minecraft 1.20.1 ve MTR 4.0.5 içindir. Oyuncular ilk dört bölümle başlayabilir. Kaynak paketi veya hazır ayar üreten bir araç ya da dil modeli için 5. ve 6. bölümlerde dosya biçimleri ve örnekler var.

## 1. İlk kurulum

1. Minecraft sürümüne ve mod yükleyicine uygun MTR ile EMTRA'yı kur. Çok oyunculuda sunucu ve istemcilerde EMTRA bulunmalı.
2. Yolcu panoları tanımlı bir araç paketi etkinleştir. Araç modelinde hangi yüzeylerin kullanılabildiğini bu paket belirler.
3. Kendi görsellerini kullanacaksan [içerik paketi şablonunu](../examples/passenger-pack/) profilinin `resourcepacks` dizinine kopyala. ZIP kullanırsan `pack.mcmeta` ile `assets/` arşivin kökünde olsun. Şablon boş gelir. Otomatik harita için ayrıca görsel gerekmez.
4. Paketi Minecraft'ta etkinleştir. Dosyaları değiştirdikten sonra **F3+T** ile kaynakları yenile. Çok oyunculuda her istemci aynı görsellere erişebilmeli.
5. MTR panosunda depoyu aç. Depoya bağlı bir park hattının (siding) hız ve ivme ayarlarına gir. Araç seçme düğmesinin yanındaki **Passenger Information** düğmesine bas. Dar ekranlarda **Passengers** veya **PIS** yazar.
6. **Route Map → Mode Automatic → Paper** seç. Depoya en az bir rota ata. **Preview** ile haritayı kontrol et, **Back** ile dön ve **Save** düğmesine bas. Araç hareket etmeden önce ilk rotanın görünmesi gerekir.

## 2. Rota tabelası

| İstenen sonuç | Ayar | Beklenen davranış |
| --- | --- | --- |
| Seferi otomatik takip et | **Automatic** | Araç yön veya rota değiştirdiğinde harita aktif rotayı izler. |
| Depoda da haritayı göster | **Automatic → Paper** | Kalkıştan önce deponun ilk rotası görünür. |
| Sefer başlayınca ekranı aç | **Automatic → Digital** | Depoda ekran siyahtır. **Progress** geçilen durakları soluk gösterir. |
| Betikle çiz | **Panel → Scripted → Select route script** | Geniş ekranda paket içindeki rota betiğini çalıştırır. |
| Tek rota sabitle | **Manual → Select routes** | MTR listesinden bir rota seç. Karşı yön bulunursa **Switch direction** ile değiştir. |
| Birden fazla hat çiz | **Manual → Select routes** | En fazla dört rota seç. **Rotate line order** ile sıralamayı değiştir. |
| Hazır çizim kullan | **PNG → Select PNG** | Galeriden bir PNG seç ve **Resize** ile yerleşimi ayarla. 9:1 görseller panoyu tam kaplar. |
| Haritayı kapat | **Off** | Tabelada rota çizilmez. |

**Paper** modunda her tabela kendi boş `LINEDEST` yüzeyindeki rengi ve deseni kullanır. Rota aynı zemine çizilir. Rengi değiştirmek için etkin araç paketinin `texture` alanında belirtilen PNG’de ilgili yüzeyin `atlasXYWH` bölgesini boya. Paketi kaydedip **F3+T** ile yeniden yükle. Önizleme, dizideki ilk rota tabelasını gösterir. Araçta kabin ışığı ve tabelanın eğimi görünen tonu etkiler.

**PNG** sabit bir kâğıt panodur. **Fit** görselin tamamını ortalar ve kenarlarda aracın boş pano dokusunu korur. **Stretch** görseli pano boyutlarına esnetir. **Crop** oranı koruyarak ortadan kırpar. Rota seçimi ve yazı ayarları bu modda gizlenir.

**Digital** kendi ekran zeminini kullanır. Tanımlı bir doku bölgesi bulunmayan veya tamamen saydam olan kağıt panolarda EMTRA, `assets/emtra/textures/passenger/paper.png` dosyasını yedek zemin olarak kullanır.

**T4 örneği.** Gidiş ve dönüş aynı hat numarasını taşıyor ve istasyon dizileri birbirinin tam tersiyse ikisini birlikte seçtiğinde tek çizgi görünür. Araç aktif yönü kullanır. Gerçek çatallarda ortak MTR peronları birleşir. Aynı istasyonda farklı peron kullanan ayrı hatlar yan yana çizilir.

**Direction** çizimin okuma yönünü değiştirir. **Badge** daire, kapsül veya kapalı seçeneklerini sunar. **Labels** tek hat üzerindeki adların yerini, **Font** yazı boyutunu, **Transfers** aktarma işaretlerini ayarlar. **Next route** önizlemedeki rotayı değiştirir.

## 3. Multimedya ve afişler

Rota ayarlarının altında değişiklikleri görebilirsin. **Preview** ile önizlemeyi büyüt.

### Multimedia

1. **Display** seçeneğini aç. **GIF playlist** içinde önce kaynak paketini seç. GIF’in üzerine gelerek büyüt, tıklayarak listeye ekle. **Back to packs** ile başka bir pakete geçip aynı listeye ekleme yapabilirsin. Köşedeki sayı oynatma sırasıdır. Aynı öğeye tekrar tıklarsan listeden çıkar.
2. **System** ile açılış görünümünü seç. **Preview → Restart** açılışı baştan oynatır. **Boot** açıkken NO SIGNAL, Searching TX ve Check TX evrelerinden sonra seçtiğin sistem görünür.
3. **Linux** altında **Bootloader** düğmesiyle **systemd-boot** (varsayılan) veya **GRUB** seç. Geri sayımdan sonra Linux günlüğü ve **USER** hesabının **Plasma (X11)** giriş ekranı görünür. **SDDM wallpaper** giriş arka planını değiştirir.
4. **Windows XP** hareketli yükleme çubuğunu, **Windows 10** dönen noktaları gösterir. Yalnız Windows 10’da isteğe bağlı **Activation watermark** bulunur. Açılış tamamlanınca “Activate Windows” ve “Go to Settings to activate Windows.” yazıları sabit çözünürlükte sağ altta görünür. Siyah geçişlerde de görünür kalır.
5. **Screens** ile vagon seçiciyi aç. **All screens** ortak içeriği düzenler. Vagonu oklarla değiştir, **Left** veya **Right** ekranına tıkla. **GIF playlist** ile oynatma listesini, **Script** ile animasyon betiğini ayarla. Tekil ekranı ortak ayara döndürmek için **Use shared content** seç. **Preview** seçtiğin ekranı büyütür. Uyumlu Blockbench ve OBJ modellerinde ekranı araç içindeki çerçevesiyle karşıdan görürsün.
6. Oynatma listesi ve betik boşsa giriş ekranı açık kalır. İçerik varsa **Boot** kapalıyken bile giriş ekranı üç saniye görünür. Her GIF başlamadan önce ekran 200 ms kararır. Her biri son karesine kadar oynar. Tek GIF kesintisiz döner. Eski kayıtlardaki PNG öğeleri atlanır.

[Betik kılavuzunda](passenger-scripts.tr.md) dosya yolları, durak verileri, animasyon komutları ve yerel sandbox izinleri açıklanmıştır.

### Posters

- Her kart aynı ölçüdeki panolardan birini araç içinde gösterir. Yeşil tik gruptaki bütün panoların dolu olduğunu, sarı ~ ise bazı panoların boş olduğunu gösterir. Aynı ölçüdeki tüm panolara tek görsel atamak için karta tıkla. **Individual** ile farklı vagonlardaki panoları birlikte seç. Vagon adına tıklarsan o vagondaki bütün panoların seçimi değişir. **Select PNG** ile kaynak paketini ve ardından görseli seç. 3×3 galeride görselin üzerine gelince sağda araç içindeki görünümü açılır. Grup seçtiğinde oklarla panoları gezebilirsin. Seçim grubun tamamına uygulanır.
- **Fit** tüm görseli oranını koruyarak sığdırır. Boşluklarda panelin özgün dokusu görünür. **Stretch** görseli esnetir. **Crop** ortadan kırpar. **Resize all** tüm diziyi, **Resize** açık grubu veya tek panoyu etkiler.
- **Image pool** içinde dağıtılacak PNG'leri seç. **Back to packs → Back → Randomize all → Save** ile dağıtımı kaydet. Aynı havuzdaki her görsel bir kez kullanılana kadar tekrar yapılmaz. **Clear** boş panelin görünümünü geri getirir.

## 4. Hazır ayar kaydetme

**General** sekmesinde bir ad yazıp **Save preset** düğmesine bas. Aynı adı tekrar kullanırsan üzerine yazmak için ikinci kez basman gerekir. Başka bir depoda **Load preset** ile yükle, önizlemeyi kontrol et ve **Save** ile uygula.

Hazır ayarlar istemcide `config/emtra/passenger-presets/` altında tutulur. Dosyalar görsellerin kaynak kimliklerini saklar. Başka bir dünyaya taşırken rota kimliklerini, vagon sırasını ve araç modelini yeniden kontrol et.

## 5. Dil modelleri ve araçlar için dosya biçimleri

Tüm yollar Minecraft profilinin köküne veya tabloda belirtildiği gibi kaynak paketi köküne göredir. Kaynak kimliği oluştururken `assets/emtra/` önekini `emtra:` ile değiştir. Dosya uzantısını koru. Dosya adlarında küçük İngilizce harf, rakam, alt çizgi veya tire kullan.

| Kullanım | Paket içindeki örnek dosya | JSON alanı |
| --- | --- | --- |
| Rota haritası | `assets/emtra/route_maps/custom/t4.png` | `map` |
| Açılış arka planı | `assets/emtra/multimedia/wallpapers/gece.png` | `wallpaper` |
| GIF oynatma listesi | `assets/emtra/multimedia/media/tanitim.gif` | `media` |
| Rota betiği | `assets/emtra/route_maps/scripts/line_stops.js` | `routeScript` |
| Multimedya betiği | `assets/emtra/multimedia/scripts/next_station.js` | `script` |
| Afiş | `assets/emtra/posters/portrait/duyuru.png` | `posters` veya `posterPool` |

Aşağıdaki JSON'u `config/emtra/passenger-presets/Sefer.json` olarak kaydedebilirsin. Örnek, depodaki rotayı otomatik izler ve yukarıdaki GIF'i kullanır. Görseli paketine ekle veya `media` alanını boş dizi yap. Hazır ayar dosyasını UTF-8 olarak yaz. Adı 1–48 karakter arasında tut. Harf, rakam, boşluk, alt çizgi ve tire kullanılabilir.

```json
{
  "enabled": true,
  "mode": "AUTO",
  "routes": [],
  "digital": true,
  "progress": true,
  "badges": true,
  "roundBadge": true,
  "alternating": true,
  "font": 100,
  "screen": true,
  "boot": true,
  "bootStyle": "LINUX",
  "bootloader": "SYSTEMD",
  "activation": false,
  "seconds": 20,
  "ips": 2,
  "brightness": 100,
  "media": ["emtra:multimedia/media/tanitim.gif"],
  "posters": {},
  "posterSizing": {}
}
```

| Alan | Tür ve geçerli değerler |
| --- | --- |
| `mode` | `AUTO`, `MANUAL`, `IMAGE`, `OFF`. Eski `MULTIPLE` kayıtları `MANUAL` olarak yüklenir. Özel PNG için `IMAGE` ile `map` alanını birlikte kullan. |
| `routes` | `MANUAL` için bir ile dört arasında sayısal MTR rota kimliği kullan. 64 bit tamsayıları yuvarlama. Rota numarası T4, kimlik yerine geçmez. |
| `map`, `mapSizing` | `IMAGE` için örneğin `emtra:route_maps/custom/t4.png` ve `FIT` (varsayılan), `STRETCH` veya `CROP`. |
| `bootStyle`, `activation` | `LINUX` (varsayılan), `WINDOWS_XP` veya `WINDOWS_10`. `activation` yalnızca Windows 10 filigranını yönetir. Varsayılan `false`. |
| `bootloader` | `SYSTEMD` (varsayılan) veya `GRUB`. Eski `bootStyle` değeri `GRUB` olan kayıtlar Linux ve GRUB olarak yüklenir. |
| `scripted`, `routeScript` | Scripted panel için `scripted` alanını `true`, `routeScript` alanını örneğin `emtra:route_maps/scripts/line_stops.js` yap. |
| `script`, `screens` | Ortak multimedya betiğinin kimliği ve tekil ekran ayarları. Örnek `"screens":{"0/abb_sgp/pinfo_R_01":{"media":[],"script":"emtra:multimedia/scripts/next_station.js"}}`. |
| `digital`, `progress`, `reverse`, `transfers` | JSON boolean. `progress` dijital panoda çalışır. |
| `font`, `seconds`, `ips`, `brightness` | Sırasıyla 60–140, 5–60, 0–3 ve 10–100 aralığında tamsayılar. `seconds` açılış süresini belirler. |
| `media` | Sıralı GIF kimlikleri dizisi. Sabit öğe limiti yoktur. Oynatma süresi GIF'ten gelir. |
| `posterPool` | `null` tüm afişleri, `[]` boş havuzu, PNG kimlikleri dizisi seçili havuzu belirtir. Dağıtımı **Randomize all** yapar. |
| `posters`, `posterSizing` | Aynı panel anahtarını kullanan iki nesne. Birincisi PNG kimliğini, ikincisi `FIT`, `STRETCH` veya `CROP` değerini saklar. Varsayılan `FIT`. |

Panel anahtarı `<sıfırdan başlayan vagon indeksi>/<küçük harfli araç kimliği>/<yüzey kimliği>` biçimindedir. Örneğin ilk vagonda `0/demo_car/sframe_L_01`. Kimlikleri aracın yüzey dosyasından veya oyunda kaydedilen bir hazır ayardan al. Rota kimlikleri bilinmiyorsa `AUTO` kullan veya kullanıcıdan rota seçmesini iste.

## 6. Araç paketi için yüzey tanımı

Araç paketi zaten yüzey tanımı içeriyorsa bu adımı atla. Yeni bir araç için paket kökünde `assets/mtr/emtra/demo_surfaces.json` oluştur. Aşağıdaki örnek tek bir afiş yüzeyinin veri yapısını gösterir. `demo_car`, `poster_left`, doku yolu, atlas bölgesi ve köşeler örnek değerlerdir. Bunları modelden ölçülen gerçek değerlerle değiştir.

```json
{
  "version": 1,
  "unitsPerBlock": 16,
  "texture": "mtr:textures/vehicle/demo_car.png",
  "vehicles": {
    "demo_car": {
      "groupPositions": { "SFRAME": ["poster_left"] }
    }
  },
  "surfaces": [
    {
      "id": "sframe_L_01",
      "kind": "SFRAME",
      "group": "SFRAME",
      "face": "west",
      "sizePx": [24, 16],
      "atlasXYWH": [0, 0, 24, 16],
      "cornersTL_TR_BR_BL": [[16, 32, 12], [16, 32, -12], [16, 16, -12], [16, 16, 12]]
    }
  ]
}
```

- `kind` için güzergâhta `LINEDEST`, multimedya ekranında `PINFO`, afişte `SFRAME` kullan. Römork afişlerinde grup `SFRAME_TRAILER` olabilir. Tür yine `SFRAME` kalır.
- Önizleme için yüzey dosyasındaki `model` alanına `.obj` veya `.bbmodel` kaynağını yaz. Blockbench’te `frameUuid` çerçeveyi belirtir. OBJ’de `model` eksikse EMTRA, `assets/mtr/mtr_custom_resources.json` içinde aynı araç kimliği ve atlasla eşleşen ilk OBJ gövdesini bulur. Önizleme tek atlas kullanır. Model çözülemezse içerik tek başına görünür.
- MTR modelinde içerik grubunu çerçeveden ayır. İlk Blockbench modelinde her içerik parçası `NORMAL` tipinde olmalı. Tek grup, tek konum kimliği ve sıfır konum kayması kullan. Doku, grup ve konum kimliklerini birebir eşleştir.
- Her yüzeye benzersiz bir `id` ver. Köşeleri yolcunun baktığı yönden sol üst, sağ üst, sağ alt, sol alt sırasıyla Blockbench birimlerinde yaz. Afiş ve rota tabelalarında `atlasXYWH` alanı boş panelin atlas üzerindeki x, y, genişlik ve yüksekliğini piksel olarak verir.

## 7. Sorun giderme

| Belirti | Kontrol |
| --- | --- |
| Passenger Information düğmesi yok | Park hattının bir depoya bağlı olduğunu kontrol et. Hız ayarlarında **Passengers** veya **PIS** yazısını ara. |
| Afiş listesi boş | Araç kimliğini, yüzey tanımını, doku yolunu ve `SFRAME` konumunu kontrol et. |
| GIF listesi boş | Kaynak paketini etkinleştir. Gerçek GIF dosyasının `multimedia/media/` altında olduğunu kontrol et ve **F3+T** kullan. |
| GIF açılmıyor | Tuval ve her kare en fazla 4.194.304 piksel olabilir. 640 × 360 önerilir. Uzun GIF'lerde çözünürlük belleğe göre düşürülür. |
| Ekran depoda siyah | Manuel sürüşe izin verilen araçta sürücü olarak kumandayı devral. ATO seçili olsa da ekranlar açılır. Sürücüsüz araçta ekranlar seferle açılır. Depoda sürekli harita için **Paper** seç. |
| Uzakta ekran görünmüyor | Multimedya ve dijital rota için sınır kamera ile vagon merkezi arasında 64 bloktur. Merkez kameranın 18 bloktan fazla gerisindeyken de ekran atlanır. Kâğıt harita ve afişler aracın çizim mesafesini kullanır. |
| Başka oyuncu görselleri göremiyor | İstemcilerin aynı kaynak kimliklerine sahip dosyaları yüklediğini doğrula. **Save** ile depoya uygulandığını kontrol et. |

Alanların güncel karşılıkları için [PassengerSettings.java](../src/main/java/com/egehew/emtra/passenger/PassengerSettings.java), [SurfaceLayout.java](../src/main/java/com/egehew/emtra/passenger/SurfaceLayout.java) ve [örnek paket](../examples/passenger-pack/README.md) dosyalarına bakabilirsin.
