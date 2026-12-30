package ir.familyroute.installtest

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

class InstallTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this)
        text.text = "نصب آزمایشی موفق بود.\n\nاگر این پیام را می‌بینید، امضای APK و تنظیمات نصب تبلت درست است و مشکل از خود FamilyRoute.apk نیست. حالا نسخهٔ اصلی را دوباره دانلود و نصب کنید."
        text.gravity = Gravity.CENTER
        text.setPadding(64, 64, 64, 64)
        text.textSize = 18f
        setContentView(text)
    }
}
