package io.github.vandmollevej.photopack.net

import platform.UIKit.UIDevice

actual fun deviceModel(): String = UIDevice.currentDevice.model
