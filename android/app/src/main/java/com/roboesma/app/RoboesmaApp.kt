package com.roboesma.app

import android.app.Application

/**
 * Application entry point. Kept intentionally tiny: no global mutable state and
 * no secrets are held here (the token lives in [com.roboesma.app.net.SecureStore]).
 */
class RoboesmaApp : Application()
