package app.frank.providers

/** URL schemes are case-insensitive: compare case-insensitively. Cleartext
 *  http:// is rejected up front — it is forbidden by the network security config
 *  in every build type (debug included), so it would only surface later as a
 *  misleading "unreachable" error. Callers validate the trimmed string that
 *  gets saved. */
fun String.isHttpsUrl(): Boolean = startsWith("https://", ignoreCase = true)

/** The provider-URL rule: https anywhere, or plain http to the device itself —
 *  the network security config permits cleartext on the loopback interface only,
 *  so a local model server on the device is exactly the http:// address that
 *  passes here. */
fun String.isProviderUrlValid(): Boolean {
    val url = trim()
    if (url.isHttpsUrl()) return true
    return url.isLoopbackHttpUrl()
}

/** A loopback http endpoint (a server on this device): the one place a
 *  provider runs without an API key. */
fun String.isLoopbackHttpUrl(): Boolean {
    val lowered = trim().lowercase()
    return lowered.startsWith("http://localhost:") ||
        lowered.startsWith("http://127.0.0.1:") ||
        lowered.startsWith("http://[::1]:")
}
