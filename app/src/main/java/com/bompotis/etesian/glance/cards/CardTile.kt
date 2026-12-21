package com.bompotis.etesian.glance.cards

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.widget.LinearLayout
import android.widget.TextView
import com.bompotis.etesian.glance.CardActivity
import com.bompotis.etesian.glance.Ui

/**
 * Who draws the cards. The Etesian launcher shows them on its News screen (through GlanceProvider) and asks for their
 * refresh; Glance on its own (the GitHub APK on another ROM, or a desktop window) draws and refreshes them itself.
 */
object CardsHost {
    /** The Etesian launcher's package: where it is, the phone's News screen is the launcher's. */
    const val LAUNCHER = "com.bompotis.etesian.launcher"

    /** Whether Glance's own screen shows the cards: always on a desktop; on a phone only without the Etesian launcher. */
    fun glanceDraws(desktop: Boolean, launcherInstalled: Boolean) = desktop || !launcherInstalled

    fun launcherInstalled(ctx: Context) =
        runCatching { ctx.packageManager.getPackageInfo(LAUNCHER, 0); true }.getOrDefault(false)
}

/** A card as a small tile, as on the desktop's Today pane and the phone's row of cards: tapping it opens its page. */
object CardTile {
    fun make(activity: Activity, card: Card): LinearLayout {
        val d = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun c(id: Int) = Ui.color(activity, id)
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(c(Ui.SURFACE)); cornerRadius = 14 * d }
            elevation = 1 * d
            setPadding(px(14), px(12), px(14), px(12))
            contentDescription = "card:" + card.title
            setOnClickListener { activity.startActivity(Intent(activity, CardActivity::class.java).putExtra("key", card.key)) }
            addView(TextView(activity).apply {
                text = listOf(card.title, card.detail).filter { it.isNotEmpty() }.joinToString(" · ")
                textSize = 12f; setTextColor(c(Ui.SECONDARY)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(activity).apply {
                text = card.value; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c(Ui.PRIMARY))
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, px(2), 0, 0)
            })
        }
    }
}
