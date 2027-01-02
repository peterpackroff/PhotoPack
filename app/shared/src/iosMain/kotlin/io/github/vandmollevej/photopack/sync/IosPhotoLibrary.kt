@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.vandmollevej.photopack.sync

import kotlinx.cinterop.reinterpret
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
import platform.Foundation.CFBridgingRetain
import platform.ImageIO.CGImageDestinationAddImageFromSource
import platform.ImageIO.CGImageDestinationCreateWithURL
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.CGImageSourceCreateWithURL
import platform.ImageIO.kCGImageDestinationLossyCompressionQuality
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSLocale
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSUUID
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.valueForKey
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Photos.PHAccessLevelReadWrite
import platform.Photos.PHAsset
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHAssetMediaSubtypePhotoLive
import platform.Photos.PHAssetMediaSubtypePhotoScreenshot
import platform.Photos.PHAssetMediaTypeImage
import platform.Photos.PHAssetMediaTypeVideo
import platform.Photos.PHAssetResource
import platform.Photos.PHAssetResourceManager
import platform.Photos.PHAssetResourceRequestOptions
import platform.Photos.PHAssetResourceTypePairedVideo
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHAssetResourceTypeVideo
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHImageContentModeAspectFit
import platform.Photos.PHImageManager
import platform.Photos.PHImageRequestOptions
import platform.Photos.PHImageRequestOptionsDeliveryModeHighQualityFormat
import platform.Photos.PHPhotoLibrary
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIImageJPEGRepresentation
import platform.darwin.dispatch_queue_create
import platform.posix.memcpy
import platform.Photos.PHAuthorizationStatusDenied
import platform.Photos.PHAuthorizationStatusRestricted

/** The folder of the app's own camera: `camera` in Documents. */
internal fun iosCameraFolder(): String? =
    (NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String)?.let { "$it/camera" }

/** The photos of an iPhone (PhotoKit). iOS itself asks the user before anything is deleted. */
class IosPhotoLibrary : PhotoLibrary {
    /** Name and size of each photo: reading them from PhotoKit takes long for a big library. */
    private val known = HashMap<String, Pair<String, Long>>()

    private var expensive = false
    private val monitor = nw_path_monitor_create()

    init {
        nw_path_monitor_set_update_handler(monitor) { path -> expensive = nw_path_is_expensive(path) }
        nw_path_monitor_set_queue(monitor, dispatch_queue_create("photopack.network", null))
        nw_path_monitor_start(monitor)
    }

    override val hasLivePhotos: Boolean get() = true

    override fun accessDenied(): Boolean = PHPhotoLibrary.authorizationStatusForAccessLevel(PHAccessLevelReadWrite).let {
        it == PHAuthorizationStatusDenied || it == PHAuthorizationStatusRestricted
    }

    override fun openSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
    }

    override fun access(): PhotoAccess = when (PHPhotoLibrary.authorizationStatusForAccessLevel(PHAccessLevelReadWrite)) {
        PHAuthorizationStatusAuthorized -> PhotoAccess.Full
        PHAuthorizationStatusLimited -> PhotoAccess.Limited
        else -> PhotoAccess.None
    }

    private fun asset(id: String): PHAsset? = PHAsset.fetchAssetsWithLocalIdentifiers(listOf(id), null).firstObject as? PHAsset

    private fun resources(asset: PHAsset): List<PHAssetResource> =
        PHAssetResource.assetResourcesForAsset(asset).filterIsInstance<PHAssetResource>()

    /** The original file: the still picture or the video, or with [livePart] the video of a Live Photo. */
    private fun resource(asset: PHAsset, livePart: Boolean): PHAssetResource? {
        val wanted = when {
            livePart -> PHAssetResourceTypePairedVideo
            asset.mediaType == PHAssetMediaTypeVideo -> PHAssetResourceTypeVideo
            else -> PHAssetResourceTypePhoto
        }
        return resources(asset).firstOrNull { it.type == wanted }
    }

    override suspend fun assets(): List<LocalAsset> = withContext(Dispatchers.IO) {
        val format = NSDateFormatter()
        format.locale = NSLocale(localeIdentifier = "en_US_POSIX")
        format.dateFormat = "yyyy-MM-dd_HH.mm.ss"
        val result = PHAsset.fetchAssetsWithOptions(null)
        val out = ArrayList<LocalAsset>(result.count.toInt())
        for (i in 0 until result.count.toInt()) {
            val asset = result.objectAtIndex(i.toULong()) as? PHAsset ?: continue
            if (asset.mediaType != PHAssetMediaTypeImage && asset.mediaType != PHAssetMediaTypeVideo) continue
            val id = asset.localIdentifier
            val (name, size) = known[id] ?: run {
                val file = resource(asset, livePart = false) ?: return@run null
                val bytes = (file.valueForKey("fileSize") as? NSNumber)?.longLongValue ?: 0L
                (file.originalFilename to bytes).also { known[id] = it }
            } ?: continue
            val date: NSDate = asset.creationDate ?: NSDate()
            out += LocalAsset(
                id = id,
                name = name,
                takenAtEpochMillis = (date.timeIntervalSince1970 * 1000).toLong(),
                size = size,
                stamp = format.stringFromDate(date),
                isLive = (asset.mediaSubtypes and PHAssetMediaSubtypePhotoLive) != 0uL,
                isVideo = asset.mediaType == PHAssetMediaTypeVideo,
                isScreenshot = (asset.mediaSubtypes and PHAssetMediaSubtypePhotoScreenshot) != 0uL,
                width = asset.pixelWidth.toInt(),
                height = asset.pixelHeight.toInt(),
            )
        }
        out
    }

    override suspend fun export(id: String, livePart: Boolean): ExportedFile? {
        val asset = asset(id) ?: return null
        val resource = resource(asset, livePart) ?: return null
        val path = NSTemporaryDirectory() + NSUUID().UUIDString
        val options = PHAssetResourceRequestOptions()
        // A photo that is only in iCloud is fetched first.
        options.networkAccessAllowed = true
        val done = CompletableDeferred<Boolean>()
        PHAssetResourceManager.defaultManager().writeDataForAssetResource(resource, NSURL.fileURLWithPath(path), options) { error ->
            done.complete(error == null)
        }
        val size = if (done.await()) {
            (NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue
        } else {
            null
        }
        if (size == null) {
            NSFileManager.defaultManager.removeItemAtPath(path, null)
            return null
        }
        return ExportedFile(path, size, resource.originalFilename.substringAfterLast('.', ""))
    }

    override suspend fun toJpeg(file: ExportedFile): ExportedFile? {
        // ImageIO carries the date, the place and the turn of the picture over to the JPG.
        val path = file.path + ".jpg"
        val from = CFBridgingRetain(NSURL.fileURLWithPath(file.path))
        val to = CFBridgingRetain(NSURL.fileURLWithPath(path))
        val type = CFBridgingRetain("public.jpeg")
        val quality = CFBridgingRetain(NSNumber(double = 0.95))
        val options = CFDictionaryCreateMutable(null, 1, null, null)
        CFDictionaryAddValue(options, kCGImageDestinationLossyCompressionQuality, quality)
        val source = CGImageSourceCreateWithURL(from?.reinterpret(), null)
        val destination = CGImageDestinationCreateWithURL(to?.reinterpret(), type?.reinterpret(), 1u, null)
        val written = if (source != null && destination != null) {
            CGImageDestinationAddImageFromSource(destination, source, 0u, options)
            CGImageDestinationFinalize(destination)
        } else {
            false
        }
        listOf(source, destination, options, from, to, type, quality).forEach { if (it != null) CFRelease(it) }
        val size = if (written) {
            (NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue
        } else {
            null
        }
        if (size == null) {
            NSFileManager.defaultManager.removeItemAtPath(path, null)
            return null
        }
        return ExportedFile(path, size, "jpg")
    }

    override fun release(file: ExportedFile) {
        NSFileManager.defaultManager.removeItemAtPath(file.path, null)
    }

    override suspend fun location(id: String): Pair<Double, Double>? =
        asset(id)?.location?.coordinate?.useContents { latitude to longitude }

    override suspend fun thumbnail(id: String): ByteArray? {
        val asset = asset(id) ?: return null
        val options = PHImageRequestOptions()
        options.networkAccessAllowed = true
        // One answer only, and the good one.
        options.deliveryMode = PHImageRequestOptionsDeliveryModeHighQualityFormat
        val done = CompletableDeferred<ByteArray?>()
        PHImageManager.defaultManager().requestImageForAsset(
            asset,
            CGSizeMake(600.0, 600.0),
            PHImageContentModeAspectFit,
            options,
        ) { image, _ ->
            done.complete(image?.let { UIImageJPEGRepresentation(it, 0.85) }?.toBytes())
        }
        return done.await()
    }

    private fun NSData.toBytes(): ByteArray {
        val bytes = ByteArray(length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
        return bytes
    }

    override suspend fun delete(ids: List<String>): Boolean {
        val assets = PHAsset.fetchAssetsWithLocalIdentifiers(ids, null)
        val done = CompletableDeferred<Boolean>()
        PHPhotoLibrary.sharedPhotoLibrary().performChanges({ PHAssetChangeRequest.deleteAssets(assets) }) { success, _ ->
            done.complete(success)
        }
        return done.await()
    }

    override fun onWifi(): Boolean = !expensive

    override fun cameraFolder(): String? = iosCameraFolder()

    override fun stampOf(millis: Long): String {
        val format = NSDateFormatter()
        format.locale = NSLocale(localeIdentifier = "en_US_POSIX")
        format.dateFormat = "yyyy-MM-dd_HH.mm.ss"
        return format.stringFromDate(NSDate.dateWithTimeIntervalSince1970(millis / 1000.0))
    }

    // iOS decides when the app gets time in the background; the Swift host asks for it (see PhotoPackApp.swift).
    override fun schedule(enabled: Boolean, mobileData: Boolean) = Unit
}
