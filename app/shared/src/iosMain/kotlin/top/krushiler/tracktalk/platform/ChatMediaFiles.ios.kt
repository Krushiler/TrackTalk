@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package top.krushiler.tracktalk.platform

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberIntType
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.dataWithBytes
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.getBytes
import platform.Foundation.writeToURL
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation

internal class IosChatTemporaryFile private constructor(private val directory: NSURL, val url: NSURL) {
    fun close() {
        NSFileManager.defaultManager.removeItemAtURL(directory, error = null)
    }

    fun write(bytes: ByteArray) {
        val data = bytes.usePinned {
            NSData.dataWithBytes(if (bytes.isEmpty()) null else it.addressOf(0), bytes.size.toULong())
        }
        if (!data.writeToURL(url, atomically = true)) throw ChatMediaException()
    }

    fun toLocalFile(filename: String, contentType: String, size: Long): ChatLocalFile = ChatLocalFile(
        filename = filename,
        contentType = contentType,
        size = size,
        read = {
            withContext(Dispatchers.IO) {
                val data = NSData.dataWithContentsOfURL(url) ?: throw ChatMediaException()
                if (data.length.toLong() != size) throw ChatMediaException()
                data.toChatBytes()
            }
        },
        close = ::close,
    )

    companion object {
        fun create(filename: String): IosChatTemporaryFile {
            val name = filename.substringAfterLast('/').substringAfterLast('\\')
                .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "attachment"
            val directory = NSURL.fileURLWithPath(NSTemporaryDirectory(), isDirectory = true)
                .URLByAppendingPathComponent("chat-${NSUUID().UUIDString}", isDirectory = true)
                ?: throw ChatMediaException()
            val url = directory.URLByAppendingPathComponent(name, isDirectory = false) ?: throw ChatMediaException()
            if (!NSFileManager.defaultManager.createDirectoryAtURL(directory, false, null, null)) {
                throw ChatMediaException()
            }
            return IosChatTemporaryFile(directory, url)
        }
    }
}

internal fun iosChatFileSize(url: NSURL): Long {
    val path = url.path ?: throw ChatMediaException()
    val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null) ?: throw ChatMediaException()
    if (attributes[NSFileType] != NSFileTypeRegular) throw ChatMediaException()
    val size = attributes[NSFileSize]
    return (size as? Number)?.toLong() ?: (size as? NSNumber)?.longLongValue ?: throw ChatMediaException()
}

internal fun stageIosChatFile(source: NSURL, filename: String, contentType: String, budget: Long): ChatLocalFile {
    val size = iosChatFileSize(source)
    if (size <= 0L || size > budget) throw ChatMediaException()
    val file = IosChatTemporaryFile.create(filename)
    try {
        if (!NSFileManager.defaultManager.copyItemAtURL(source, file.url, error = null)) throw ChatMediaException()
        if (iosChatFileSize(file.url) != size) throw ChatMediaException()
        return file.toLocalFile(filename, contentType, size)
    } catch (failure: Throwable) {
        file.close()
        throw failure
    }
}

internal fun iosChatThumbnail(bytes: ByteArray, maxDimension: Int): UIImage? {
    if (bytes.isEmpty()) return null
    val data = bytes.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), bytes.size.toLong()) } ?: return null
    try {
        val source = CGImageSourceCreateWithData(data, null) ?: return null
        try {
            return memScoped {
                val dimension = alloc<IntVar>().apply { value = maxDimension }
                val limit = CFNumberCreate(null, kCFNumberIntType, dimension.ptr) ?: return@memScoped null
                try {
                    val options = CFDictionaryCreateMutable(null, 3, null, null) ?: return@memScoped null
                    try {
                        CFDictionarySetValue(options, kCGImageSourceThumbnailMaxPixelSize, limit)
                        CFDictionarySetValue(options, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
                        CFDictionarySetValue(options, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue)
                        val image = CGImageSourceCreateThumbnailAtIndex(source, 0uL, options) ?: return@memScoped null
                        try {
                            UIImage.imageWithCGImage(image)
                        } finally {
                            CFRelease(image)
                        }
                    } finally {
                        CFRelease(options)
                    }
                } finally {
                    CFRelease(limit)
                }
            }
        } finally {
            CFRelease(source)
        }
    } finally {
        CFRelease(data)
    }
}

internal fun UIImage.toChatImageBitmap(): ImageBitmap? = UIImagePNGRepresentation(this)
    ?.toChatBytes()
    ?.decodeToImageBitmap()

private fun NSData.toChatBytes() = ByteArray(length.toInt()).apply {
    if (isNotEmpty()) usePinned { getBytes(it.addressOf(0), length) }
}
