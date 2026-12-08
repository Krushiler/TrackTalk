package top.krushiler.tracktalk.feature.user

import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import top.krushiler.tracktalk.config.S3AvatarConfig

internal fun userModule(storage: S3AvatarConfig?) = module {
    singleOf(::UserRepository)
    single<AvatarStorage> {
        if (storage == null) InMemoryAvatarStorage() else S3AvatarStorage(storage)
    }
    singleOf(::Profiles)
    singleOf(::UserService)
}
