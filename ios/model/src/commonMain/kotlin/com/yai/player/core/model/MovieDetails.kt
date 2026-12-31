// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.model

/**
 * Подробная карточка фильма (получаемая из get_vod_info Xtream Codes и аналогичных вызовов).
 * Все поля необязательные, поскольку различные серверы и провайдеры возвращают разный набор данных.
 */
data class MovieDetails(
    val id: String? = null,
    val name: String? = null,
    val description: String? = null,
    val director: String? = null,
    val cast: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val releaseDate: String? = null,
    val year: Int? = null,
    val rating: String? = null,
    val durationSeconds: Long? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val trailerUrl: String? = null,
    val country: String? = null,
    val ageRating: String? = null,
    val tmdbId: String? = null,
)
