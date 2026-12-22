package app.frank.capture

data class PhotoAttachment(
    val uri: String,
    val mimeType: String = "image/jpeg",
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0,
    val dataUrl: String? = null,
    val barcode: String? = null,
    val pending: Boolean = false,
)

/** True while any attachment still awaits its encode (no dataUrl yet). One shared
 *  predicate for the send guard and the composer's encoding flag: if these drift
 *  apart, the button re-enables while a send would still silently refuse. */
internal val List<PhotoAttachment>.awaitingEncode: Boolean
    get() = any { it.dataUrl == null }
