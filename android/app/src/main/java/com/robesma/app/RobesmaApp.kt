package com.robesma.app

import android.app.Application

/**
 * Application entry point. Kept intentionally tiny: no global mutable state and
 * no secrets are held here (the token lives in [com.robesma.app.net.SecureStore]).
 */
class RobesmaApp : Application()
