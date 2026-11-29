package com.anishanilkumar.zugbuero

import android.app.Application
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.Store

/** The app: one [Store] for everything it keeps, and the network watched for the offline look. */
class ZugApp : Application() {
    lateinit var store: Store
        private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        Net.watch(this)
    }
}
