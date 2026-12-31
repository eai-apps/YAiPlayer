// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

/** Способ входа на портал Stalker/Ministra по логину и паролю. */
enum class StalkerAuthMode {
    /** Стандартный способ: stb/do_auth. По умолчанию. */
    DO_AUTH,
    /** Упрощённый способ: stb/auth_simple (используется на некоторых версиях порталов). */
    AUTH_SIMPLE,
    /** Попробовать по очереди: сначала do_auth, при неудаче — auth_simple. */
    TRY_BOTH,
}

/** Единица измерения параметра period в запросе get_simple_data_table. */
enum class SimpleDataTablePeriodUnit {
    /** Период в часах (например, 24). По умолчанию. */
    HOURS,
    /** Период в секундах (например, 86400). */
    SECONDS,
}
