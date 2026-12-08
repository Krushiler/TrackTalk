package top.krushiler.tracktalk.platform.avatar

import top.krushiler.tracktalk.platform.AvatarPick
import top.krushiler.tracktalk.platform.AvatarPicker
import top.krushiler.tracktalk.platform.AvatarSource

class AndroidAvatarPicker : AvatarPicker {
    override suspend fun pick(source: AvatarSource): AvatarPick = imagePicker.pick(source)
}
