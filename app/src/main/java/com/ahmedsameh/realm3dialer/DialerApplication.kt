package com.ahmedsameh.realm3dialer

import android.app.Application

class DialerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Create the call notification channel at first launch, during
        // setup, so Android 13+'s own permission prompt (targetSdk 29)
        // surfaces then and never mid incoming call (seq 444).
        CallNotification.ensureChannel(this)
        CallSession.bind(this)
        AppShortcuts.publishDynamicShortcuts(this)
        // Deliberately no registerPhoneAccount() call and no ConnectionService:
        // SIM calls use system-managed accounts via TelecomManager.placeCall()
        // and surface through DialerInCallService (Pachat seq 267/273).
    }
}
