package com.bufferbrowser

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/** TV에서는 브라우저를, 태블릿에서는 보내기 화면을 연다. */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        startActivity(Intent(this, if (tv) BrowserActivity::class.java else SendActivity::class.java))
        finish()
    }
}
