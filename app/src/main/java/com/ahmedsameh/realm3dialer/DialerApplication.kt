package com.ahmedsameh.realm3dialer

import android.app.Application

class DialerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CallSession.bind(this)
        // Best-effort only; registration can require the default-dialer role
        // on some builds, and MainActivity retries it from the role flow.
        TelecomHelper.registerPhoneAccount(this)
    }
}
