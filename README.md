<div align="center">

  <h1>NuvioMobile-NR (Unofficial Fork)</h1>

  <p>
    <strong>إصدار مطوّر غير رسمي (Unofficial Fork)</strong> مبني على مشروع <a href="https://github.com/tapframe/NuvioMobile">Nuvio</a> مفتوح المصدر (فرع <code>cmp-rewrite</code>) لأجهزة <strong>Android Mobile</strong>، مع دعم مدمج لتجاوز الحجب (SmartDPI + DoH)، إضافات CloudStream3 DEX، محرك التورنت والترجمات الذكي، وتشفير المفاتيح عبر Android Keystore.
  </p>

  <p><em>تنويه: هذا المشروع فورك مستقل وليس إصدارًا رسميًا من فريق Nuvio.</em></p>

  [Releases (الإصدارات)](https://github.com/na9oor506/NuvioMobile-NR/releases) · [Source Code](https://github.com/na9oor506/NuvioMobile-NR)

</div>

---

## أبرز المزايا والإضافات (Enhanced Features)

### 1. تجاوز الحجب والشبكة الذكية (`SmartDPI + DoH`)
- محرك **ByeDPI (`libnuvio_byedpi.so`)** مدمج داخل التطبيق بدون الحاجة لتطبيق VPN خارجي.
- حل أسماء النطاقات عبر **DNS-over-HTTPS (Cloudflare / Google)** مع تمرير عناوين `IPv4` مباشرة عبر `Socks5SocketFactory`.
- قفل فحص تسلسلي (`probeLock`) + `ReentrantReadWriteLock` + ربط كامل مع عميل الشبكة والإضافات ومشغّل **ExoPlayer**.

### 2. منظومة إضافات CloudStream3 DEX والتشخيص المتقدّم
- دعم تشغيل إضافات **CloudStream3 (`.cs3` / DEX)** مباشرة على Android مع طبقة التوافق (`OpenSubtitlesApi` وباقي واجهات CloudStream3).
- نافذة **«البحث في الملحقات»** لعرض حالة كل مزوّد (وجدت مصادر / بلا نتائج / فشل / مهلة / إصدار أحدث).
- ميزة **الضغط على أي مزوّد لإعادة المحاولة** ودمج روابطه الجديدة فوراً في قائمة المصادر.
- **فحص صحة جميع المزوّدين** من الإعدادات + إعداد **مهلة الملحقات** القابل للتعديل (`15s` – `120s`, الافتراضي `60s`).

### 3. محرك المصادر الذكي والترتيب (`Smart Torrents`)
- محرك تورنت مدمج (`Torrentio` / `Comet` / `MediaFusion`) مع فلترة نسخ الـ CAM والدبلجات غير المطلوبة.
- **ترتيب صارم للمصادر**: الدقة تنازلياً (`4K` → `1080p` → `720p` → `SD`) ثم الحجم تنازلياً.
- **مطابقة الأنمي المطلقة**: دعم ترقيم الحلقات المطلق (`EP137` / `S01E138`) واستبعاد المواسم والحلقات غير المطابقة.

### 4. محرك الترجمات الذكي (`Smart Subtitles`)
- جلب الترجمات من `SubDL` / `SubSource` / `OpenSubtitles` مع فك حزم `ZIP` للأنمي واستخراج الحلقة الصحيحة تلقائياً.
- استبعاد الحزم خارج النطاق وعرض شارات `[EPxxx]`، وإصلاح الترميز العربي واتجاه النص (`RTL/RLE`) وإزالة الإعلانات.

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

Licensed under the [GNU General Public License v3.0](./LICENSE), forked from the upstream [Nuvio](https://github.com/tapframe/NuvioMobile) project.
