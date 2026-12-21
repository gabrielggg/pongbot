package com.pongbot.controller.ios

import com.pongbot.controller.model.KeyValueStore
import com.pongbot.controller.ui.PlatformServices
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

/** Presets, calibration and the last robot, kept in the app's user defaults. */
class UserDefaultsStore(private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults) : KeyValueStore {
    override fun getString(key: String, fallback: String?): String? = defaults.stringForKey(key) ?: fallback

    override fun putString(key: String, value: String) = defaults.setObject(value, forKey = key)
}

object IosPlatform : PlatformServices {
    override fun keepScreenOn(on: Boolean) {
        UIApplication.sharedApplication.idleTimerDisabled = on
    }

    override fun openSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
    }
}
