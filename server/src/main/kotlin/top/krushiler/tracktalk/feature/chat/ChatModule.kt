package top.krushiler.tracktalk.feature.chat

import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import top.krushiler.tracktalk.config.S3AvatarConfig

internal fun chatModule(storage: S3AvatarConfig?, chatBucket: String) = module {
    require(storage == null || chatBucket != storage.bucket) { "S3_CHAT_BUCKET must be separate from S3_BUCKET" }
    single<ChatAttachmentStorage> {
        if (storage == null) InMemoryChatAttachmentStorage() else S3ChatAttachmentStorage(storage, chatBucket)
    }
    single { VoiceAudioProcessor() }
    singleOf(::ChatRepository)
    singleOf(::ChatService)
}
