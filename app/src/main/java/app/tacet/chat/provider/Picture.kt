package app.tacet.chat.provider

import java.util.Base64

/** An image as the app stores and sends it: always a JPEG that `PictureReader` has made, so it says nothing about a place. */
class Picture(val jpeg: ByteArray) {

    /** The form in which every provider accepts an image that is part of the request itself. */
    fun base64(): String = Base64.getEncoder().encodeToString(jpeg)

    fun dataUrl(): String = "data:$TYPE;base64,${base64()}"

    override fun equals(other: Any?) = other is Picture && jpeg.contentEquals(other.jpeg)
    override fun hashCode() = jpeg.contentHashCode()

    companion object {
        const val TYPE = "image/jpeg"
    }
}
