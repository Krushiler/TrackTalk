package top.krushiler.tracktalk.data.network

import android.util.Log
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.logging.Logger

internal actual val platformHttpLogger: Logger = object : Logger {
    override fun log(message: String) {
        Log.d("Ktor", message)
    }
}

actual fun createHttpEngine(): HttpClientEngine = OkHttp.create()
