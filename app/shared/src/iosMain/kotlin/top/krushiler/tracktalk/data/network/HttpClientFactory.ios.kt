package top.krushiler.tracktalk.data.network

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.DEFAULT

internal actual val platformHttpLogger: Logger = Logger.DEFAULT

actual fun createHttpEngine(): HttpClientEngine = Darwin.create()
