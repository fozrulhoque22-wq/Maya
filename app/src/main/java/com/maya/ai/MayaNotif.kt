package com.maya.ai

import android.service.notification.NotificationListenerService

class MayaNotif : NotificationListenerService() {
    companion object {
        @Volatile var instance: MayaNotif? = null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }
}
