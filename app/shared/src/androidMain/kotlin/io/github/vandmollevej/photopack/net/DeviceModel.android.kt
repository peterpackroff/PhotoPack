package io.github.vandmollevej.photopack.net

import android.os.Build

// Empty in the tests, which run without a phone.
actual fun deviceModel(): String = Build.MODEL ?: "Android"
