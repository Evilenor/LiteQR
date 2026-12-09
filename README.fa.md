<div align="center" dir="rtl">

# LiteQR

**اسکنر و سازنده‌ی QR فوق‌سبک برای اندروید.**
سریع. کوچک. خصوصی.

[![Release](https://img.shields.io/github/v/release/Evilenor/LiteQR?style=flat-square&color=4F8EF7)](https://github.com/Evilenor/LiteQR/releases/latest)
[![Android 5.0+](https://img.shields.io/badge/Android-5.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#نیازمندی‌ها)
[![APK size](https://img.shields.io/badge/APK-~175%20KB-informational?style=flat-square)](#چرا-liteqr)
[![Build](https://img.shields.io/github/actions/workflow/status/Evilenor/LiteQR/build-apk.yml?style=flat-square&label=build)](https://github.com/Evilenor/LiteQR/actions)
[![License](https://img.shields.io/badge/license-proprietary-lightgrey?style=flat-square)](LICENSE)

[**دانلود آخرین APK**](https://github.com/Evilenor/LiteQR/releases/latest) · [English](README.md) · [تغییرات](CHANGELOG.md) · [امنیت](docs/SECURITY.md)

<img src="docs/screenshots/result.png" width="200" alt="نتیجه‌ی اسکن">&nbsp;
<img src="docs/screenshots/barcode.png" width="200" alt="نتیجه‌ی بارکد کالا">&nbsp;
<img src="docs/screenshots/create.png" width="200" alt="ساخت QR با پیش‌نمایش زنده">&nbsp;
<img src="docs/screenshots/history.png" width="200" alt="تاریخچه‌ی اسکن">

</div>

<div dir="rtl">

---

## ویژگی‌ها

**اسکن**
- **اسکن تطبیقی، بدون جعبه‌ی ثابت.** کل تصویری که روی صفحه دیده می‌شود بررسی می‌شود، پس کد می‌تواند هرجای صفحه و با هر اندازه‌ای باشد. قاب خودش روی کد می‌نشیند (سفید هنگام جستجو، آبی وقتی کد قفل شد، سبز وقتی خوانده شد).
- **زوم خودکار.** کدِ کوچک، دور یا سخت‌خوان خودکار بزرگ‌نمایی می‌شود و وقتی کد رفت، زوم آرام برمی‌گردد. با لمس صفحه فوکوس می‌کند و با دو انگشت هم زوم می‌شود. زوم خودکار را از منو می‌شود خاموش کرد.
- مستقیم روی اسکنر باز می‌شود. پیش‌نمایش Camera2 با نسبت تصویر درست (بدون کشیدگی) روی همه‌ی گوشی‌ها.
- QR معمولی و وارونه (روشن روی تیره) را می‌خواند. زوم با دو انگشت، دکمه‌ی چراغ‌قوه (فقط روی گوشی‌هایی که فلش دارند).
- بارکدهای رایج را هم می‌خواند: EAN-13، EAN-8، UPC-A، UPC-E، Code 128، Code 39، ITF، Codabar، Data Matrix و Aztec. بارکد افقی یا عمودی هر دو خوانده می‌شود.
- اسکن از عکس گالری، حتی عکس‌های خیلی بزرگ (کدهای کوچک در عکس‌های بزرگ از یک برش با وضوح کامل خوانده می‌شوند).
- لینک، وای‌فای، شماره تلفن، ایمیل، پیامک، مکان، مخاطب (vCard)، بارکد کالا (با دکمه‌ی جستجو در وب) و متن ساده را تشخیص می‌دهد.
- برای گوشی‌های معمولی بهینه شده: روی هر فریم یک بررسی سبک، بررسی‌های سنگین‌تر پخش‌شده در طول زمان، و اگر گوشی کند باشد خودکار سرعت را کم می‌کند.
- برای هر نوع یک دکمه‌ی اصلی واضح: **باز کردن لینک**، **اتصال**، **تماس**، **ارسال ایمیل**، **باز کردن در نقشه**، **افزودن مخاطب**. کپی و اشتراک‌گذاری همیشه یک ضربه فاصله دارند.
- ایمنی: برای لینک‌های رمزنگاری‌نشده (`http`) جایگزین https پیشنهاد می‌شود و لینک‌های مشکوک روی هر دکمه‌ای که آن‌ها را باز می‌کند، نیاز به یک ضربه‌ی دوم دارند.
- متنی که از برنامه‌های دیگر به LiteQR فرستاده شود، نتیجه‌اش را نشان می‌دهد، حتی اگر برنامه از قبل باز باشد.

**ساخت**
- متن، لینک، وای‌فای، تلفن، ایمیل، پیامک، مخاطب و مکان، هرکدام با فرم مخصوص خودش. اگر مقداری اشتباه وارد شود، به‌جای پیش‌نمایش خالی یک راهنمای مشخص نشان داده می‌شود.
- پیش‌نمایش زنده هنگام تایپ. ذخیره در `Pictures/LiteQR` یا اشتراک‌گذاری، بدون پر شدن گالری از عکس‌های تکراری.

**تاریخچه**
- ۲۰۰ اسکن آخر، فقط روی گوشی. حذف تکی همراه با برگرداندن، یا پاک‌کردن همه. خاموش کردن تاریخچه اول سؤال می‌کند و اسکن‌های ذخیره‌شده را هم حذف می‌کند. رمز وای‌فای در لیست پوشیده نشان داده می‌شود. از منو قابل خاموش‌کردن است.

**همه‌جا در دسترس**
- دکمه‌ی قلب روی صفحه‌ی اسکنر، صفحه‌ی حمایت را باز می‌کند (در منو هم هست).
- تایل تنظیمات سریع (اندروید ۷ به بالا): نوار بالا را پایین بکشید و LiteQR را بزنید؛ اگر گوشی قفل باشد، سیستم اول قفل را باز می‌کند و تایل هرگز قفل را دور نمی‌زند.
- طراحی تمام‌صفحه که با نوار وضعیت، نوار ناوبری و کیبورد هماهنگ است. تم تیره، رابط انگلیسی و فارسی (راست‌به‌چپ).
- به‌روزرسانی داخلی (از GitHub Releases؛ قبل از نصب حجم، SHA-256 و هویت بسته را بررسی می‌کند و به‌روزرسانی بدون چکسام را رد می‌کند).

## چرا LiteQR

| | |
|---|---|
| **کوچک** | حدود ۱۷۵ کیلوبایت APK ریلیز. فقط یک وابستگی: [ZXing core](https://github.com/zxing/zxing) نسخه‌ی ۳.۵.۳ (جاوای خالص، بدون کد نیتیو). |
| **خصوصی** | بدون حساب، آنالیتیکس، تبلیغ و سینک. اسکن، ساخت و تاریخچه هرگز از شبکه استفاده نمی‌کنند. |
| **بدون وابستگی اضافه** | بدون ML Kit، CameraX، Play Services و Compose. کوچک‌شده با R8. |
| **پایدار** | مدیریت امن وضعیت دوربین (بدون باز شدن دوباره، بدون نشت هنگام pause)، انتخاب رزولوشن برای هر گوشی، تست یونیت برای تجزیه‌ی محتوا. |

## نصب

1. [آخرین ریلیز](https://github.com/Evilenor/LiteQR/releases/latest) را روی گوشی باز کنید.
2. فایل **`LiteQR.apk`** را دانلود و باز کنید. اندروید یک بار اجازه‌ی نصب از مرورگر یا مدیر فایل را می‌پرسد.
3. اختیاری: تایل تنظیمات سریع را اضافه کنید (نوار بالا را پایین بکشید، ویرایش تایل‌ها، LiteQR).

**تأیید فایل دانلودشده (اختیاری).** هر ریلیز فایل `LiteQR.apk.sha256` هم دارد:

```bash
sha256sum -c LiteQR.apk.sha256
```

در PowerShell ویندوز: `(Get-FileHash LiteQR.apk -Algorithm SHA256).Hash` و مقایسه با محتوای فایل.

### نیازمندی‌ها

اندروید ۵.۰ (API 21) یا بالاتر. گوشی با دوربین.

## دسترسی‌ها

| دسترسی | دلیل |
|---|---|
| `CAMERA` | اسکن زنده. فقط در اولین استفاده پرسیده می‌شود. |
| `VIBRATE` | ویبره‌ی کوتاه هنگام پیدا شدن کد. |
| `FLASHLIGHT` | دکمه‌ی چراغ‌قوه. |
| `ACCESS_WIFI_STATE`، `CHANGE_WIFI_STATE` | افزودن شبکه‌ی وای‌فای اسکن‌شده. |
| `INTERNET` | فقط بررسی به‌روزرسانی از GitHub Releases. هیچ بخش دیگری از شبکه استفاده نمی‌کند. |
| `REQUEST_INSTALL_PACKAGES` | نصب به‌روزرسانی‌ای که شما تأیید کرده‌اید. |
| `WRITE_EXTERNAL_STORAGE` (اندروید ۹ و پایین‌تر) | ذخیره‌ی QR ساخته‌شده در Pictures. روی اندروید ۱۰ به بالا خواسته نمی‌شود. |

بدون دسترسی به مکان، مخاطبین، حساب‌ها یا ردیابی پس‌زمینه. جزئیات در [docs/SECURITY.md](docs/SECURITY.md).

## ساخت از سورس

به **JDK 17** و **Android SDK** (پلتفرم ۳۵، build-tools 35.0.0) نیاز دارید.

```bash
git clone https://github.com/Evilenor/LiteQR.git
cd LiteQR
gradlew.bat assembleDebug testDebugUnitTest lintRelease assembleRelease   # ویندوز
./gradlew assembleDebug testDebugUnitTest lintRelease assembleRelease     # مک / لینوکس
```

مسیر SDK را در `local.properties` (`sdk.dir=...`) یا `ANDROID_HOME` بدهید. خروجی‌ها در `app/build/outputs/apk/` هستند. امضای ریلیز از متغیرهای `QR_KEYSTORE_PATH`، `QR_KEYSTORE_PASSWORD`، `QR_KEY_ALIAS` و `QR_KEY_PASSWORD` خوانده می‌شود، و بدون آن‌ها با کلید دیباگ امضا می‌شود.

## انتشار نسخه

1. `versionCode` و `versionName` را در `app/build.gradle.kts` بالا ببرید، [CHANGELOG.md](CHANGELOG.md) را به‌روز کنید و `release-notes/vX.Y.Z.md` را اضافه کنید.
2. روی `main` مرج کنید و تگ `vX.Y.Z` را پوش کنید (یا از **Actions، Create release tag** استفاده کنید). تگ باید با `versionName` یکی باشد.
3. گردش‌کار **Build & Release** با lint ساخته می‌شود، امضا، نام بسته، نسخه و SHA-256 را بررسی می‌کند، گواهی امضا را با ریلیز قبلی مقایسه می‌کند و `LiteQR.apk` به‌همراه `LiteQR.apk.sha256` را با یادداشت‌های ریلیز منتشر می‌کند.

## ساختار پروژه

```
app/src/main/java/com/evilenor/qr/
  MainActivity.kt       صفحه‌ی اسکنر، منو، دریافت متن اشتراکی
  CameraController.kt   نشست Camera2 با ماشین وضعیت امن باز/بسته شدن
  ResultSheet.kt        صفحه‌ی نتیجه و دکمه‌های هر نوع
  CreateActivity.kt     ساخت QR (۸ نوع، پیش‌نمایش زنده، ذخیره/اشتراک‌گذاری)
  HistoryActivity.kt    تاریخچه‌ی اسکن (HistoryStore.kt = ذخیره روی گوشی)
  QrPayloads.kt         تجزیه‌ی وای‌فای، vCard، geo، mailto، tel و URL
  QrCodec.kt            پوشش ZXing برای کدگذاری/کدگشایی
  update/Updater.kt     به‌روزرسانی خودکار از GitHub Releases
  QrTileService.kt      تایل تنظیمات سریع
app/src/test/           تست‌های یونیت برای تجزیه‌ی محتوا
```

## پشتیبانی

باگ و پیشنهاد: [Issue بسازید](https://github.com/Evilenor/LiteQR/issues). اگر LiteQR به کارتان آمد، از منوی برنامه یا [the-evilenor.vercel.app/support](https://the-evilenor.vercel.app/support) می‌توانید حمایت کنید.

## مجوز

LiteQR نرم‌افزار اختصاصی است. حق نشر (c) ۲۰۲۶ Evilenor. همه‌ی حقوق محفوظ است. استفاده از برنامه‌ی رسمی رایگان است، اما کپی، تغییر نام، بازتوزیع یا ادعای مالکیت مجاز نیست. سورس فقط برای شفافیت و بررسی منتشر شده، به [LICENSE](LICENSE) نگاه کنید.

</div>
