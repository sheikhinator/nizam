package com.sheikhinator.seal

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.sheikhinator.seal.data.Importer
import com.sheikhinator.seal.data.Prefs
import com.sheikhinator.seal.data.Vault

class SealApp : Application() {
    lateinit var prefs: Prefs
        private set
    val vault: Vault by lazy { Vault(this) }
    val importer: Importer by lazy { Importer(this) }
    val ai: com.sheikhinator.seal.ai.Ai by lazy { com.sheikhinator.seal.ai.Ai(this) }
    val describer: com.sheikhinator.seal.ai.Describer by lazy { com.sheikhinator.seal.ai.Describer(this) }
    val userTags: com.sheikhinator.seal.ai.UserTags by lazy { com.sheikhinator.seal.ai.UserTags(this) }

    /** Background work that should outlive a screen (saving progress, covers). */
    val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** True until the PIN or fingerprint is given. */
    var locked by mutableStateOf(true)

    /** Photos and videos shared in from another app, waiting for a collection to go into. */
    var shared by mutableStateOf<List<android.net.Uri>>(emptyList())

    /** Set while a system screen we opened (picker, camera, delete prompt) is on top, so it doesn't lock. */
    var holdLock = false
    private var leftAt = 0L

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                leftAt = SystemClock.elapsedRealtime()
                if (!holdLock && prefs.autoLock == 0) locked = true
            }

            override fun onStart(owner: LifecycleOwner) {
                if (holdLock) return
                val away = SystemClock.elapsedRealtime() - leftAt
                if (leftAt > 0 && prefs.autoLock > 0 && away > prefs.autoLock * 1000L) locked = true
            }
        })
    }
}
