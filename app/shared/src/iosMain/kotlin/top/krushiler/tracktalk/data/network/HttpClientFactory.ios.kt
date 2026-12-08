package top.krushiler.tracktalk.data.network

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.logging.Logger

internal actual val platformHttpLogger: Logger = Logger.DEFAULT

actual fun createHttpEngine(): HttpClientEngine = Darwin.create()
