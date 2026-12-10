package com.example.service

import android.app.PendingIntent
import androidx.compose.ui.graphics.toArgb
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.content.IntentSender
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.view.View
import android.view.autofill.AutofillId
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.example.R

/**
 * How autofill suggestions look: a row in Android's dropdown ([menu]) and, on Android 11+ with a keyboard that shows
 * suggestions in its bar, a chip there ([Inline]).
 */
object AutofillPresentations {

    enum class Kind(val icon: Int) {
        ENTRY(R.drawable.ic_autofill_key),
        UNLOCK(R.drawable.ic_autofill_lock),
        SEARCH(R.drawable.ic_autofill_search),
        GENERATE(R.drawable.ic_autofill_generate),
        CODE(R.drawable.ic_autofill_code)
    }

    /** A dropdown row: icon, [title] and an optional second line ([subtitle]). */
    fun menu(context: Context, title: String, subtitle: String?, kind: Kind): RemoteViews =
        RemoteViews(context.packageName, R.layout.autofill_dropdown_item).apply {
            setImageViewResource(R.id.icon, kind.icon)
            setInt(R.id.icon, "setColorFilter", iconColor(context))
            setTextViewText(R.id.text1, title)
            if (!subtitle.isNullOrBlank()) {
                setTextViewText(R.id.text2, subtitle)
                setViewVisibility(R.id.text2, View.VISIBLE)
            }
        }

    /** A dataset builder shown as a dropdown row and, when [inline] still allows one, a keyboard chip. */
    fun dataset(
        context: Context,
        title: String,
        subtitle: String?,
        kind: Kind,
        inline: Inline?,
        pinned: Boolean = false
    ): Dataset.Builder {
        val builder = Dataset.Builder(menu(context, title, subtitle, kind))
        if (inline != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            inline.next(context, title, subtitle, kind, pinned)?.let { builder.setInlinePresentation(it) }
        }
        return builder
    }

    /** The locked vault's "Unlock VaultPass" on [ids], as a dropdown row and a pinned keyboard chip. */
    fun setUnlock(
        context: Context,
        builder: FillResponse.Builder,
        ids: List<AutofillId>,
        authentication: IntentSender,
        title: String,
        inline: Inline?
    ) {
        val menu = menu(context, title, null, Kind.UNLOCK)
        val chip = if (inline != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            inline.next(context, title, null, Kind.UNLOCK, pinned = true)
        } else {
            null
        }
        if (chip != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAuthentication(ids.toTypedArray(), authentication, menu, chip)
        } else {
            builder.setAuthentication(ids.toTypedArray(), authentication, menu)
        }
    }

    /** [Inline] for a fill request's keyboard request, or null (Android 10 and older, or a keyboard without chips). */
    fun inline(request: Any?): Inline? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && request is InlineSuggestionsRequest) Inline(request) else null

    /**
     * Keyboard chips for one response. Each call to [next] uses the keyboard's next size spec (the last one repeats)
     * and returns null once the keyboard's maximum number of chips is reached or it doesn't support this chip style.
     * A pinned chip stays visible at the end of the bar.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    class Inline(private val request: InlineSuggestionsRequest) {
        private var used = 0
        private var reserved = 0

        /** Keeps one chip for a pinned item made later, so the items before it can't use up the keyboard's maximum. */
        fun reservePinned() {
            reserved++
        }

        fun next(context: Context, title: String, subtitle: String?, kind: Kind, pinned: Boolean = false): InlinePresentation? {
            val specs = request.inlinePresentationSpecs
            val available = if (pinned) request.maxSuggestionCount else request.maxSuggestionCount - reserved
            if (specs.isEmpty() || used >= available) return null
            if (pinned && reserved > 0) reserved--
            val spec = specs[minOf(used, specs.size - 1)]
            if (UiVersions.INLINE_UI_VERSION_1 !in UiVersions.getVersions(spec.style)) return null
            val content = InlineSuggestionUi.newContentBuilder(attributionIntent(context))
                .setTitle(title)
                .apply { if (!subtitle.isNullOrBlank()) setSubtitle(subtitle) }
                .setStartIcon(Icon.createWithResource(context, kind.icon))
                .setContentDescription(if (subtitle.isNullOrBlank()) title else "$title, $subtitle")
                .build()
            used++
            return InlinePresentation(content.slice, spec, pinned)
        }
    }

    // The last icon colour worked out: when, for which mode, and the colour. One fill response builds several rows
    // within a moment, and each would read the setting again.
    @Volatile
    private var lastIconColor: Triple<Long, Boolean, Int>? = null
    private const val ICON_COLOR_KEPT_MS = 2_000L

    /**
     * The colour of a dropdown row's icon: the accent chosen in the app, so the list Android shows inside other
     * apps belongs visibly to VaultPass. Android draws that list in the phone's own light or dark mode, whatever
     * theme the app is set to, so the accent's light or dark tone follows the phone. The setting is read at most
     * once every two seconds; when it can't be read in time it is the default accent, and with an accent name this
     * version doesn't know, the fixed colour from the resources. (A keyboard chip keeps the keyboard's own icon
     * colour: the keyboard has its own theme and tints the icon itself.)
     */
    internal fun iconColor(context: Context): Int {
        val night = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val now = android.os.SystemClock.elapsedRealtime()
        lastIconColor?.let { (at, forNight, color) -> if (forNight == night && now - at in 0 until ICON_COLOR_KEPT_MS) return color }
        val accent = try {
            val name = (context.applicationContext as? com.example.VaultPassApplication)
                ?.container?.settingsRepository?.appearanceForFirstFrame()?.accentColor
            com.example.ui.theme.AccentColor.entries.firstOrNull { it.name == name }
        } catch (e: Exception) {
            null
        }
        val color = if (accent == null) context.getColor(R.color.autofill_icon)
        else (if (night) accent.dark.primary else accent.light.primary).toArgb()
        lastIconColor = Triple(now, night, color)
        return color
    }

    /** Tests: forgets the colour kept by [iconColor]. */
    @androidx.annotation.VisibleForTesting
    internal fun forgetIconColor() {
        lastIconColor = null
    }

    /** Opened when the user long-presses a chip: VaultPass itself (the keyboard shows where the chip comes from). */
    private fun attributionIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, com.example.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}
