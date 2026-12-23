package com.maya.ai

import android.app.Activity
import android.os.Bundle

class AskPermActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = intent.getStringArrayExtra("perms")
        if (perms == null || perms.isEmpty()) {
            finish()
            return
        }
        requestPermissions(perms, 9)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finish()
    }
}
