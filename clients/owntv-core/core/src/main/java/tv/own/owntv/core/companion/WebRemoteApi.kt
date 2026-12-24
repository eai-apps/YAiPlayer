// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.companion

import org.json.JSONObject

/**
 * What the web remote page (`res/raw/web_remote.html`, [CompanionMode.WEB_REMOTE]) may ask the app. Every call has passed
 * the PIN already. Paths come without `/api`.
 */
interface WebRemoteApi {
    /** JSON text, or null for an unknown path. */
    suspend fun get(path: String, query: Map<String, String>): String?

    /** True when it was done. */
    suspend fun post(path: String, body: JSONObject): Boolean

    /** A playlist to add at once; one sent as a file is saved by now and [CompanionPayload.server] is its path. */
    suspend fun playlist(payload: CompanionPayload): Boolean
}
