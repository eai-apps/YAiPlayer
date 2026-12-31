// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

/**
 * Разобранный адрес портала.
 *
 * @property baseUrl корень портала, всегда с косой чертой на конце
 * @property endpoints адреса API в порядке проверки (первый ответивший запоминается)
 * @property referer адрес страницы портала, отправляется в заголовке Referer
 */
data class StalkerPortalAddress(
    val baseUrl: String,
    val endpoints: List<String>,
    val referer: String,
) {
    companion object {
        /**
         * Понимает любые привычные формы адреса:
         * http://host/c/, http://host/stalker_portal/c/, …/server/load.php, …/portal.php, просто host:port.
         */
        fun parse(input: String): StalkerPortalAddress {
            var url = input.trim()
            require(url.isNotEmpty()) { "Portal address is empty" }
            if (!url.contains("://")) url = "http://$url"
            url = url.substringBefore('?').substringBefore('#')

            val schemeEnd = url.indexOf("://") + 3
            val pathStart = url.indexOf('/', schemeEnd)
            val origin = if (pathStart < 0) url else url.substring(0, pathStart)
            var path = if (pathStart < 0) "/" else url.substring(pathStart)
            path = path.replace(Regex("/{2,}"), "/")

            val lower = path.lowercase()
            val explicit: String?
            when {
                lower.endsWith("/server/load.php") -> {
                    explicit = "load"
                    path = path.dropLast("server/load.php".length)
                }
                lower.endsWith("/portal.php") -> {
                    explicit = "portal"
                    path = path.dropLast("portal.php".length)
                }
                lower.endsWith("/load.php") -> {
                    explicit = "load"
                    path = path.dropLast("load.php".length).removeSuffix("server/")
                }
                else -> {
                    explicit = null
                    path = path.removeSuffixIgnoreCase("index.html").removeSuffixIgnoreCase("index.php")
                    if (!path.endsWith("/")) path += "/"
                    if (path.lowercase().endsWith("/c/")) path = path.dropLast(2)
                }
            }
            if (!path.endsWith("/")) path += "/"
            val base = origin + path

            val load = base + "server/load.php"
            val portal = base + "portal.php"
            val endpoints = when {
                explicit == "load" -> listOf(load, portal)
                explicit == "portal" -> listOf(portal, load)
                path.lowercase().contains("stalker_portal") -> listOf(load, portal)
                else -> listOf(portal, load, base + "stalker_portal/server/load.php")
            }
            return StalkerPortalAddress(base, endpoints, base + "c/")
        }

        private fun String.removeSuffixIgnoreCase(suffix: String): String =
            if (endsWith(suffix, ignoreCase = true)) dropLast(suffix.length) else this
    }
}
