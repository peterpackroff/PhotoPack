package io.github.vandmollevej.photopack.ui

import platform.Foundation.NSBundle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import platform.UIKit.UIPickerView
import platform.UIKit.UIPickerViewDataSourceProtocol
import platform.UIKit.UIPickerViewDelegateProtocol
import platform.darwin.NSInteger
import platform.darwin.NSObject
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.vandmollevej.photopack.sync.PhotoLibrary
import io.github.vandmollevej.photopack.sync.iosDataFolder
import io.github.vandmollevej.photopack.sync.iosPhotoLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import platform.Photos.PHAccessLevelReadWrite
import platform.Photos.PHPhotoLibrary

@Composable
actual fun rememberPhotoLibrary(): PhotoLibrary = iosPhotoLibrary

@Composable
actual fun rememberDataFolder(): String = remember { iosDataFolder() }

@Composable
actual fun rememberPhotoAccess(library: PhotoLibrary): PhotoAccessRequest {
    var answered by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    // Read again after every answer, and while this is open: it can also be changed in the settings of the phone.
    var access by remember(answered) { mutableStateOf(library.access()) }
    LaunchedEffect(answered) {
        while (true) {
            delay(1000)
            access = library.access()
        }
    }
    return PhotoAccessRequest(access) {
        PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelReadWrite) { _ ->
            // The answer comes on another thread.
            scope.launch(Dispatchers.Main) { answered++ }
        }
    }
}

private class WheelSource(var labels: List<String>, var onSelect: (Int) -> Unit) :
    NSObject(), UIPickerViewDataSourceProtocol, UIPickerViewDelegateProtocol {
    override fun numberOfComponentsInPickerView(pickerView: UIPickerView): NSInteger = 1

    override fun pickerView(pickerView: UIPickerView, numberOfRowsInComponent: NSInteger): NSInteger = labels.size.toLong()

    @ObjCSignatureOverride
    override fun pickerView(pickerView: UIPickerView, titleForRow: NSInteger, forComponent: NSInteger): String? =
        labels.getOrNull(titleForRow.toInt())

    @ObjCSignatureOverride
    override fun pickerView(pickerView: UIPickerView, didSelectRow: NSInteger, inComponent: NSInteger) {
        onSelect(didSelectRow.toInt())
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun NumberWheel(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    // The picker holds its source weakly, so it is kept here.
    val source = remember { WheelSource(labels, onSelect) }
    source.labels = labels
    source.onSelect = onSelect
    UIKitView(
        factory = {
            UIPickerView().apply {
                dataSource = source
                delegate = source
                selectRow(selected.toLong(), inComponent = 0, animated = false)
            }
        },
        modifier = Modifier.fillMaxWidth().height(216.dp),
    )
}

@Composable
actual fun appVersion(): String = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: ""
