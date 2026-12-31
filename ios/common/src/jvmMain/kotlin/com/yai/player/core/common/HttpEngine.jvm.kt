// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.cio.CIO

actual fun platformHttpEngine(): HttpClientEngineFactory<*> = CIO
