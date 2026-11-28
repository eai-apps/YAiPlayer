// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.core.mip

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.text.InputType
import android.widget.EditText
import kotlinx.coroutines.suspendCancellableCoroutine
import tv.own.owntv.core.R
import kotlin.coroutines.resume

private fun Context.activity(): Activity? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()

/** One choice out of [items] in the system dialog (D-pad friendly); null = closed. */
private suspend fun pick(a: Activity, title: String, items: List<String>): Int? = suspendCancellableCoroutine { cont ->
    val d = AlertDialog.Builder(a).setTitle(title)
        .setItems(items.toTypedArray()) { _, i -> if (cont.isActive) cont.resume(i) }
        .setNegativeButton(android.R.string.cancel, null)
        .setOnDismissListener { if (cont.isActive) cont.resume(null) }
        .create()
    cont.invokeOnCancellation { runCatching { d.dismiss() } }
    d.show()
}

/** A text box typed with the remote's on-screen keyboard or the phone's keyboard; null = cancelled. */
private suspend fun ask(a: Activity, title: String, okText: String, multiline: Boolean): String? = suspendCancellableCoroutine { cont ->
    val input = EditText(a).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if (multiline) { minLines = 3; maxLines = 6 } else setSingleLine()
    }
    val d = AlertDialog.Builder(a).setTitle(title).setView(input)
        .setPositiveButton(okText) { _, _ -> if (cont.isActive) cont.resume(input.text.toString().trim()) }
        .setNegativeButton(android.R.string.cancel, null)
        .setOnDismissListener { if (cont.isActive) cont.resume(null) }
        .create()
    cont.invokeOnCancellation { runCatching { d.dismiss() } }
    d.show()
    input.requestFocus()
}

private suspend fun say(a: Activity, text: String) = suspendCancellableCoroutine<Unit> { cont ->
    val d = AlertDialog.Builder(a).setMessage(text).setPositiveButton(android.R.string.ok, null)
        .setOnDismissListener { if (cont.isActive) cont.resume(Unit) }.create()
    cont.invokeOnCancellation { runCatching { d.dismiss() } }
    d.show()
}

/**
 * Settings → «Сообщить оператору» (owner 28.11): a short questionnaire. First what it is about (a channel does not
 * work / lags / a film does not work / new channels / new films / other), then which channel or film, then the
 * words; the message arrives in the panel's «Сообщения от абонентов».
 */
suspend fun MipService.feedbackFlow(context: Context) {
    val a = context.activity() ?: return
    val kinds = listOf(
        "channel" to R.string.mip_fb_k_channel, "slow" to R.string.mip_fb_k_slow, "movie" to R.string.mip_fb_k_movie,
        "wish_channels" to R.string.mip_fb_k_wish_channels, "wish_movies" to R.string.mip_fb_k_wish_movies, "other" to R.string.mip_fb_k_other,
    )
    val idx = pick(a, a.getString(R.string.mip_fb_kind), kinds.map { a.getString(it.second) }) ?: return
    val kind = kinds[idx].first
    val send = a.getString(R.string.mip_fb_send)
    var target = ""
    if (kind == "channel" || kind == "movie") {
        target = ask(a, a.getString(if (kind == "channel") R.string.mip_fb_t_channel else R.string.mip_fb_t_movie), a.getString(android.R.string.ok), false) ?: return
    }
    val textTitle = a.getString(when (kind) {
        "channel", "slow", "movie" -> R.string.mip_fb_x_problem
        "other" -> R.string.mip_fb_x_other
        else -> R.string.mip_fb_x_wish
    })
    val text = ask(a, textTitle, send, true) ?: return
    if (target.isBlank() && text.isBlank()) { say(a, a.getString(R.string.mip_fb_empty)); return }
    val version = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull().orEmpty()
    val lang = java.util.Locale.getDefault().language
    val ok = runCatching { sendFeedback(kind, target, text, version, lang) }
    say(a, a.getString(if (ok.isSuccess) R.string.mip_fb_sent else R.string.mip_fb_failed))
}

/**
 * Settings / chooser → «Выход» (owner 28.11): sign out, by default remembering the login and the password so
 * they need not be typed again; «forget» clears them too.
 */
suspend fun MipService.logoutFlow(context: Context) {
    val a = context.activity() ?: return
    val choice = pick(a, a.getString(R.string.mip_logout_q), listOf(a.getString(R.string.mip_logout_keep), a.getString(R.string.mip_logout_forget), a.getString(R.string.mip_logout_wipe))) ?: return
    logout(mode = choice)
}

/** Error log → «Отправить оператору» (owner 28.11): the same report as the export, to the panel. */
suspend fun MipService.sendLogFlow(context: Context, report: String) {
    val a = context.activity() ?: return
    val version = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull().orEmpty()
    val ok = runCatching { sendLog(report, version) }
    say(a, a.getString(if (ok.isSuccess) R.string.mip_log_sent else R.string.mip_log_failed))
}

/**
 * Owner 28.11: the first entry into the playlist or the portal loads all channels and the whole TV guide, which takes
 * minutes and makes the menu slower meanwhile — say so once per source instead of leaving the person puzzled.
 */
suspend fun MipService.firstLoadNotice(context: Context, profileId: Long) {
    if (!takeFirstLoadNotice(profileId)) return
    val a = context.activity() ?: return
    suspendCancellableCoroutine<Unit> { cont ->
        val d = AlertDialog.Builder(a).setTitle(R.string.mip_first_load_title).setMessage(R.string.mip_first_load_body)
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { if (cont.isActive) cont.resume(Unit) }.create()
        cont.invokeOnCancellation { runCatching { d.dismiss() } }
        d.show()
    }
}
