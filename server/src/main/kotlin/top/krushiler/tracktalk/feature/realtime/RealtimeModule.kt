package top.krushiler.tracktalk.feature.realtime

import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import org.koin.dsl.onClose

internal fun realtimeModule(redisUrl: String?) = module {
    singleOf(::RealtimeEventBus)
    singleOf(::RealtimeService)
    single { PresenceService(get(), get(), redisUrl?.let(::RedisPresenceCache)) } onClose { it?.close() }
    singleOf(::RealtimeHandler)
}
