package io.github.vandmollevej.photopack.net

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.encodedPath
import kotlin.random.Random
import io.ktor.http.encodeURLPathPart

private const val DeviceNameKey = "photopack_device"

/** What this phone is called on the list of devices, such as "iPhone" or "Pixel 8". */
expect fun deviceModel(): String

/**
 * Tells PhotoPack which phone this is, so that the owner of the account hears of a login from a new one and can choose the
 * devices that may show the photos. Every request has them, also those of the players of videos.
 */
internal fun deviceHeaders(store: SecureStore): Map<String, String> {
    val id = store.read(DeviceNameKey) ?: Random.nextBytes(16).joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
        .also { store.write(DeviceNameKey, it) }
    // Percent-encoded, as a header may only have the letters of ASCII.
    return mapOf("X-PhotoPack-Device" to id, "X-PhotoPack-Device-Name" to deviceModel().encodeURLPathPart())
}

/**
 * The one HTTP client of the app. The engine (OkHttp on Android, NSURLSession on iPhone) is picked by the platform.
 * Nothing is logged, because requests carry passwords. Redirects are not followed: a login must go only to the
 * address the user chose.
 */
fun createHttpClient(store: SecureStore): HttpClient = HttpClient {
    val device = deviceHeaders(store)
    install(createClientPlugin("PhotoPackDevice") {
        onRequest { request, _ ->
            if (request.url.encodedPath.contains("/photopack/")) device.forEach { (name, value) -> request.headers.append(name, value) }
        }
    })
    install(HttpTimeout) {
        connectTimeoutMillis = 5_000
        requestTimeoutMillis = 30_000
        socketTimeoutMillis = 30_000
    }
    followRedirects = false
    expectSuccess = false
}

/**
 * What a failed request means. It goes by the text of the error, because the engines report a certificate that the phone
 * does not trust in different classes and with different numbers (and a plain "cannot connect" the same way).
 */
internal fun Throwable.toProblem(): Problem {
    val text = buildString {
        append(this@toProblem::class.simpleName.orEmpty()).append(' ')
        append(message.orEmpty()).append(' ')
        append(cause?.let { it::class.simpleName.orEmpty() + " " + it.message.orEmpty() }.orEmpty())
    }.lowercase()
    val certificate = listOf("certificate", "certification", "ssl", "tls", "trust anchor", "handshake")
    return if (certificate.any { it in text }) Problem.CertificateNotTrusted else Problem.Unreachable
}
