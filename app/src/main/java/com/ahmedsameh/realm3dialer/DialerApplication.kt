package com.ahmedsameh.realm3dialer

import android.app.Application

class DialerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CallSession.bind(this)
        // Deliberately no registerPhoneAccount() call and no ConnectionService:
        // SIM calls use system-managed accounts via TelecomManager.placeCall()
        // and surface through DialerInCallService (Pachat seq 267/273).
    }
}
