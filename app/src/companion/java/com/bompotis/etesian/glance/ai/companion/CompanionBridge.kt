package com.bompotis.etesian.glance.ai.companion

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.bompotis.etesian.companion.client.Companion
import com.bompotis.etesian.glance.ai.AiException
import com.bompotis.etesian.glance.ai.CcAi
import com.bompotis.etesian.glance.ai.CcBridge
import com.bompotis.etesian.glance.ai.CloudCompanion

/**
 * The Etesian Companion app asks Cloud Companion for its AI models (GET /phe/ai), signed as this phone: Glance binds
 * its bridge only for the question and lets go after. Built into the ROM's Glance only (Android.bp), where
 * etesian-companion-client is; found by name ([CloudCompanion.BRIDGE]).
 */
class CompanionBridge : CcBridge {
    override fun ai(ctx: Context, done: (CcAi?, String?) -> Unit) {
        val c = Companion(ctx.applicationContext)
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun finish(ai: CcAi?, err: String?) {
            if (finished) return
            finished = true; main.removeCallbacksAndMessages(null); c.unbind(); done(ai, err)
        }
        if (!c.bind()) return finish(null, "The Companion app is not on this phone")
        main.postDelayed({ finish(null, "Cloud Companion did not answer: is this phone paired and online?") }, TIMEOUT_MS)
        c.rest("GET", "/phe/ai", null) { status, body, err ->
            when {
                err != null -> finish(null, err)
                status !in 200..299 -> finish(null, CloudCompanion.httpError(status))
                else -> try { finish(CloudCompanion.parse(body.orEmpty()), null) } catch (e: AiException) { finish(null, e.message) }
            }
        }
    }

    companion object { const val TIMEOUT_MS = 15_000L }
}
