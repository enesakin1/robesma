package com.robesma.app

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.robesma.app.security.AppLockState

/**
 * Application entry point. Holds no secrets (the token lives in
 * [com.robesma.app.net.SecureStore]); it only tracks when the whole app left
 * the foreground so the child lock can start its five-minute timer.
 */
class RobesmaApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    AppLockState.onAppBackgrounded(SystemClock.elapsedRealtime())
                }
            },
        )
    }
}
