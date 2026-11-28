// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.core.mip

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.text.InputType
import android.widget.EditText
import kotlinx.coroutines.launch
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

/** Builds the device's diagnostic report (set by the app at start: the report lives in a module the core cannot see). */
object MipReport {
    @Volatile var build: (suspend (Context) -> String?)? = null
}

private val uiScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

/** Starts [feedbackFlow] outside the caller's lifetime — from a menu that closes as soon as an item is picked. */
fun MipService.reportLater(context: Context, kind: String? = null, target: String? = null) {
    uiScope.launch { runCatching { feedbackFlow(context, kind, target) } }
}

/** The kinds of message, in the order the menu shows them (owner 28.11 23:47). */
private val KINDS = listOf(
    "channel" to R.string.mip_fb_k_channel, "sound" to R.string.mip_fb_k_sound, "wish_channels" to R.string.mip_fb_k_wish_channels,
    "movie" to R.string.mip_fb_k_movie, "series" to R.string.mip_fb_k_series,
    "wish_movies" to R.string.mip_fb_k_wish_movies, "wish_series" to R.string.mip_fb_k_wish_series,
    "message" to R.string.mip_fb_k_other,
)
private val PROBLEMS = setOf("channel", "sound", "slow", "movie", "series")

/**
 * «Сообщение оператору» (owner 28.11): from the round tile on «Что смотрим?», from Settings, or — with [kind] and [target]
 * already known — from holding OK on a channel or a movie. Every field is typed on the remote's or phone's keyboard; a
 * problem report carries the device log by itself. Arrives in the panel's «Сообщения от абонентов».
 */
suspend fun MipService.feedbackFlow(context: Context, kind: String? = null, target: String? = null) {
    val a = context.activity() ?: return
    val chosen = kind ?: run {
        val idx = pick(a, a.getString(R.string.mip_fb_kind), KINDS.map { a.getString(it.second) }) ?: return
        KINDS[idx].first
    }
    val send = a.getString(R.string.mip_fb_send)
    val ok = a.getString(android.R.string.ok)
    val targetTitle = when (chosen) {
        "channel", "sound" -> R.string.mip_fb_t_channel
        "movie" -> R.string.mip_fb_t_movie
        "series" -> R.string.mip_fb_t_series
        "wish_channels" -> R.string.mip_fb_t_add_channel
        "wish_movies" -> R.string.mip_fb_t_add_movie
        "wish_series" -> R.string.mip_fb_t_add_series
        else -> null
    }
    val what = target ?: targetTitle?.let { ask(a, a.getString(it), ok, false) ?: return } ?: ""
    val textTitle = when {
        chosen in PROBLEMS -> R.string.mip_fb_x_problem
        chosen == "message" -> R.string.mip_fb_x_other
        else -> R.string.mip_fb_x_wish
    }
    val text = ask(a, a.getString(textTitle), send, true) ?: return
    if (what.isBlank() && text.isBlank()) { say(a, a.getString(R.string.mip_fb_empty)); return }
    val version = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull().orEmpty()
    val lang = java.util.Locale.getDefault().language
    val log = if (chosen in PROBLEMS) runCatching { MipReport.build?.invoke(a) }.getOrNull().orEmpty() else ""
    val sent = runCatching { sendFeedback(chosen, what, text, version, lang, log) }
    say(a, a.getString(if (sent.isSuccess) R.string.mip_fb_sent else R.string.mip_fb_failed))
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
