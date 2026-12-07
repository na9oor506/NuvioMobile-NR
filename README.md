<div align="center">

  <h1>NuvioMobile-NR (Unofficial Fork)</h1>

  <p>
    <strong>إصدار مطوّر غير رسمي (Unofficial Fork)</strong> مبني على مشروع <a href="https://github.com/NuvioMedia/NuvioMobile">Nuvio</a> مفتوح المصدر (فرع <code>cmp-rewrite</code>) لأجهزة <strong>Android Mobile</strong>، مع طبقة حلّ DNS عبر HTTPS واتصال مرن (<code>SmartDPI + DoH</code>)، دعم إضافات CloudStream3 (<code>.cs3</code>)، مصادر عبر خدمات debrid التي يضبطها المستخدم، ومحرك ترجمات مع تشفير المفاتيح عبر Android Keystore.
  </p>

  <p><em>تنويه: هذا المشروع فورك مستقل وليس إصدارًا رسميًا من فريق Nuvio.</em></p>

  [Releases (الإصدارات)](https://github.com/na9oor506/NuvioMobile-NR/releases) · [Source Code](https://github.com/na9oor506/NuvioMobile-NR)

</div>

---

## أبرز المزايا والإضافات (Enhanced Features)

### 1. طبقة الشبكة وحلّ DNS عبر HTTPS (`SmartDPI + DoH`)
- حلّ أسماء النطاقات عبر **DNS-over-HTTPS (Cloudflare / Google)** مع تمرير عناوين `IPv4` مباشرة عبر `Socks5SocketFactory`.
- تكامل داخلي مع مكتبة **ByeDPI (`libnuvio_byedpi.so`)** لتفادي انقطاع اتصالات TLS عند الحاجة بدون تطبيق VPN خارجي.
- قفل فحص تسلسلي (`probeLock`) + `ReentrantReadWriteLock` وربط مع عميل الشبكة والإضافات ومشغّل **ExoPlayer**.

### 2. منظومة إضافات CloudStream3 DEX والتشخيص المتقدّم
- دعم تشغيل إضافات **CloudStream3 (`.cs3` / DEX)** مباشرة على Android مع طبقة التوافق (`OpenSubtitlesApi` وباقي واجهات CloudStream3).
- نافذة **«البحث في الملحقات»** لعرض حالة كل مزوّد (وجدت مصادر / بلا نتائج / فشل / مهلة / إصدار أحدث).
- ميزة **الضغط على أي مزوّد لإعادة المحاولة** ودمج روابطه الجديدة فوراً في قائمة المصادر.
- **فحص صحة جميع المزوّدين** من الإعدادات + إعداد **مهلة الملحقات** القابل للتعديل (`15s` – `120s`, الافتراضي `60s`).

### 3. ترتيب المصادر ودعم خدمات Debrid
- دعم مصادر عبر خدمات **debrid** (`TorBox` / `Real-Debrid`) التي يضبطها المستخدم وموفّري المصادر المدمجين.
- **ترتيب صارم للمصادر**: الدقة تنازلياً (`4K` → `1080p` → `720p` → `SD`) ثم الحجم تنازلياً، مع دعم خيارات Dolby Vision / HDR.
- **مطابقة الحلقات**: دعم ترقيم الحلقات المطلق (`EP137` / `S01E138`) واستبعاد المواسم والحلقات غير المطابقة.

### 4. محرك الترجمات الذكي (`Smart Subtitles`)
- جلب الترجمات من `SubDL` / `SubSource` / `OpenSubtitles` مع فك حزم `ZIP` للأنمي واستخراج الحلقة الصحيحة تلقائياً.
- استبعاد الحزم خارج النطاق وعرض شارات `[EPxxx]`، وإصلاح الترميز العربي واتجاه النص (`RTL/RLE`) وإزالة الإعلانات.

---

## الخصوصية (Privacy)

- **DNS-over-HTTPS (DoH):** عند تفعيل أو استخدام مسار DoH الاحتياطي، تُرسل أسماء النطاقات المطلوبة إلى مزوّدي DoH (Cloudflare أو Google) لحل العناوين.
- **خدمات Debrid:** عند ضبط مفتاح `Real-Debrid` من قِبل المستخدم، يُرسَل المفتاح ضمن رابط الطلب إلى خادم الموفّر الخارجي المهيّأ لحل الروابط.
- **الترجمة بالذكاء الاصطناعي:** عند تفعيل ميزة الترجمة بالذكاء الاصطناعي وتزويد مفتاح DeepSeek، تُرسل نصوص الترجمة إلى `api.deepseek.com` لغرض الترجمة.
- **التخزين المحلي:** تُحفظ مفاتيح الخدمات محليًا مشفّرة باستخدام Android Keystore.

---

## ملاحظات مهمة وحدود معروفة

- **تطبيق مستقل (`com.nuvio.nr`):** يستخدم هذا الفورك معرّف حزمة مستقلًا (`com.nuvio.nr`)، لذلك يُثبّت كتطبيق مستقل بجانب نسخ Nuvio الرسمية أو نسخ `beta` ولا يحدّث فوقها.
- **أمان إضافات CloudStream (`.cs3`):** تعمل إضافات `.cs3` داخل عملية التطبيق نفسها وبنفس صلاحياته؛ لا تُضف إلا مستودعات تثق بها. يتضمن التطبيق تثبيت بصمة `SHA-256` المرتبط برقم الإصدار للتنبيه عند تغيّر الملف دون رفع الإصدار.
- **حد معروف في ByeDPI:** قد ينقطع البث مؤقتًا إذا تغيّرت استراتيجية ByeDPI لموقع آخر أثناء تشغيل فيديو يمرّ عبر البروكسي نفسه.
- **تخزين المفاتيح:** تُحفظ مفاتيح `SubDL` و`SubSource` و`OpenSubtitles` و`DeepSeek` و`TorBox` و`Real-Debrid` مشفّرة عبر Android Keystore.

---

## البناء من المصدر (Android)

```bash
git clone https://github.com/na9oor506/NuvioMobile-NR.git
cd NuvioMobile-NR
./gradlew :androidApp:assembleFullDebug
```

## License & Attribution

Licensed under the [GNU General Public License v3.0](./LICENSE), forked from the upstream [Nuvio](https://github.com/NuvioMedia/NuvioMobile) project.
