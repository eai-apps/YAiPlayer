// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.settings

/**
 * «Добавить плейлист» on the guest's own screen (п.506): enter the profile and open «add a source» at once.
 * One shot, as [ResumeRequest]: set by the chooser, read by the shell that opens.
 */
object AddSourceRequest {
    @Volatile private var pending = false

    fun request() { pending = true }

    /** True once after [request]. */
    fun consume(): Boolean = pending.also { pending = false }
}
