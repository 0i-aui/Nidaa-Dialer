<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="108" height="108" alt="أيقونة تطبيق نداء" />

# نداء — Nidaa Dialer

**تطبيق اتصال متكامل وخفيف ومخصص لهاتف Realme 3 (Android 10 / Realme UI 1.0)**

[![Android CI](https://img.shields.io/badge/Android-API%2029%20(Android%2010)-0EA977?style=for-the-badge&logo=android&logoColor=white)](https://github.com/0i-aui/Realme3-Dialer/actions/workflows/android.yml)
[![Language](https://img.shields.io/badge/Kotlin-100%25%20Views-0D5BD9?style=for-the-badge&logo=kotlin&logoColor=white)](#البنية-والتقنيات)
[![Privacy](https://img.shields.io/badge/Network-Offline%20%2F%20No%20Internet-0D2845?style=for-the-badge)](#الأمان-والخصوصية)
[![Version](https://img.shields.io/badge/Release-v1.8.0-3B5BDB?style=for-the-badge)](https://github.com/0i-aui/Realme3-Dialer/releases)

</div>

---

## نظرة عامة

**نداء** (`com.ahmedsameh.realm3dialer`) هو تطبيق هاتف واتصال افتراضي (`ROLE_DIALER`) مبني بالكامل بلغة **Kotlin** وبواجهة برمجية خفيفة (`Android Framework Views` بدون مكتبات ثقيلة)، صُمم خصيصًا ليعمل بسلاسة واستقرار على **Realme 3 (RMX1821)** بنظام **Android 10 / Realme UI 1.0**.

يعمل التطبيق **دون اتصال بالإنترنت تمامًا** (لا يطلب صلاحية `INTERNET`)، ولا يجمع أو يرفع أي بيانات، مع تحكم كامل في الخصوصية وتجربة المكالمات.

---

## المميزات الرئيسية

### 📞 إدارة المكالمات والاتصال
- **لوحة مفاتيح مرنة + قرص دوّار كلاسيكي (Rotary Dialer):** دعم التبديل بين لوحة الأرقام القياسية والقرص الدوّار التفاعلي بفيزياء حركة وصوت واهتزاز واقعي.
- **بحث T9 ذكي واقتراح الحافظة:** بحث فوري في الأسماء والأرقام أثناء الكتابة، مع اقتراح الرقم المنسوخ في الحافظة بضغطة واحدة.
- **دعم شريحتين (Dual SIM):** حفظ الشريحة المفضلة للاتصال أو ترك الاختيار للنظام، مع احترام توجيه مكالمات الطوارئ عبر النظام تلقائيًا.
- **تحكم كامل في حساس القرب (Proximity Sensor):** خيار إبقاء الشاشة مضاءة أثناء المكالمة (`FLAG_KEEP_SCREEN_ON`) مع عدم أخذ قفل إطفاء الشاشة لحل مشاكل حساس القرب أثناء المكالمات.
- **شاشة مكالمات متكاملة:** سحب للرد أو الرفض، كتم، مكبر الصوت، بلوتوث، انتظار المكالمات والتبديل بينها، ولوحة DTMF، مع أزرار كتم ومكبر الصوت وإنهاء مباشرة من الإشعار.
- **وضع الألعاب / الإشعار العائم:** خيار عرض المكالمة الواردة كإشعار علوي (Heads-up) بدلًا من ملء الشاشة عند الحاجة.

### 🎙️ تسجيل المكالمات المحلي
- **تسجيل شفاف وموثوق:** زر تسجيل واضح داخل شاشة المكالمة أو تسجيل تلقائي اختياري، مع مؤشر وعداد زمني ظاهر أثناء المكالمة وفي الإشعار.
- **سلسلة مصادر ذكية لـ Android 10:** يدعم خطط التقاط متعددة (`RecordingPlan` و`AudioPcmRecorder`) مع كشف الصمت/الكتم ومراقبة مستوى الصوت، ومختبر تسجيل (`RecordingLabActivity`) لاختبار البروفايلات الصوتية وتشخيصها.
- **دعم مساعد التسجيل (اختياري):** توافق اختياري عبر `RecorderAccessibilityService` لتحسين التقاط `VOICE_RECOGNITION` على Android 10، وحفظ التسجيلات محليًا بصيغة AAC/M4A مع إمكانية القفل بالبصمة/قفل الجهاز (`USE_BIOMETRIC`).

### 💡 تنبيهات ذكية ورسائل مدمجة
- **تنبيه الفلاش عند الرنين (`CallFlashController`):** وميض فلاش الكاميرا الخلفية بنمط مزدوج عند المكالمات الواردة، مع احترام الوضع الصامت وزر اختبار مباشر.
- **قارئ الإشعارات (`NotificationReaderService`):** قراءة صوتية محلية اختيارية للإشعارات باللهجة المصرية/العربية عبر TTS، مع إخفاء المحتوى الحساس على شاشة القفل تلقائيًا.
- **نطق اسم المتصل (`CallerAnnouncer`):** إعلان اسم المتصل صوتيًا أثناء الرنين مع مراعاة السماعة والوضع الصامت.
- **تبويب الرسائل (SMS):** عرض صندوق الوارد والرد السريع من داخل التطبيق مع تمييز رسائل رموز التحقق (OTP).
- **السجل اليومي وجهات الاتصال:** تجميع المكالمات الفائتة والصادرة والواردة، وإحصائيات يومية محلية، وحظر الأرقام، ونسخ/استعادة الإعدادات غير الحساسة.

---

## الأمان والخصوصية

- **لا يوجد اتصال بالإنترنت:** صلاحية `INTERNET` غير موجودة في [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) أصلًا.
- **خصوصية شاشة القفل:** إخفاء اسم المتصل وصورته ورقمه على شاشة القفل في [`InCallActivity`](app/src/main/java/com/ahmedsameh/realm3dialer/InCallActivity.kt) و[`CallNotification`](app/src/main/java/com/ahmedsameh/realm3dialer/CallNotification.kt) حتى فتح القفل.
- **صلاحيات عند الحاجة فقط:** تُطلب صلاحيات السجل وجهات الاتصال والميكروفون والرسائل عند فتح التبويب أو استخدام الميزة فعليًا.
- **عدم النسخ الاحتياطي السحابي:** `android:allowBackup="false"` و`android:fullBackupContent="false"` لمنع رفع بيانات التطبيق تلقائيًا.
- **التوقيع الآمن:** مفاتيح الإصدار محفوظة في GitHub Secrets فقط (`DIALER_KEYSTORE_B64`، `DIALER_STORE_PASSWORD`، `DIALER_KEY_ALIAS`، `DIALER_KEY_PASSWORD`) ولا تُخزن في الكود المصدري.

---

## قيود معروفة على Android 10

- **تسجيل الطرفين رقميًا:** يمنع Android 10 استخدام `CAPTURE_AUDIO_OUTPUT` للتطبيقات غير النظامية، لذا يلتقط التسجيل الميكروفون (أو `VOICE_RECOGNITION` مع مكبر الصوت). يوضح التطبيق مصدر الصوت الفعلي بصدق ولا يدّعي التقاط الخط المباشر إلا إذا ثبت وجود إشارة فعلية.
- **الإصدار المستهدف:** تم تثبيت `minSdk = 29` و`targetSdk = 29` خصيصًا لتوافق سلوك الاتصال والإشعارات والتسجيل على Realme 3 / Android 10.

---

## البناء والتشغيل

```bash
# تشغيل اختبارات الوحدة
./gradlew testDebugUnitTest --no-daemon

# بناء نسخة Debug (تستخدم debug.keystore تلقائيًا)
./gradlew assembleDebug --no-daemon
```

> لبناء نسخة Release موقّعة، يتم البناء عبر GitHub Actions (`workflow_dispatch`) باستخدام GitHub Secrets الخاصة بالتوقيع. راجع [`signing/README.md`](signing/README.md) للتفاصيل.

---

## البنية والتقنيات

| المسار | الدور |
| --- | --- |
| [`MainActivity.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/MainActivity.kt) | الواجهة الرئيسية والتبويبات (لوحة الاتصال، الأخيرة، جهات الاتصال، التسجيلات، الرسائل، المزيد) |
| [`InCallActivity.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/InCallActivity.kt) | شاشة المكالمة النشطة والواردة وإدارة أزرار التحكم |
| [`DialerInCallService.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/DialerInCallService.kt) | ربط نظام Telecom وإدارة خدمة المقدمة للمكالمات |
| [`CallSession.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/CallSession.kt) | إدارة حالة المكالمات المتعددة والصوت وحساس القرب |
| [`CallRecorder.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/CallRecorder.kt) | محرك تسجيل المكالمات المحلي ومراقبة الإشارة |
| [`ProximityController.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/ProximityController.kt) | التحكم في `PROXIMITY_SCREEN_OFF_WAKE_LOCK` |
| [`CallFlashController.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/CallFlashController.kt) | التحكم في فلاش الكاميرا عند المكالمات الواردة |
| [`NotificationReaderService.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/NotificationReaderService.kt) | خدمة قراءة الإشعارات محليًا عبر TTS |
| [`RotaryDialView.kt`](app/src/main/java/com/ahmedsameh/realm3dialer/RotaryDialView.kt) | القرص الدوّار الكلاسيكي والفيزياء التفاعلية |
