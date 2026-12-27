package com.shilapi.xcertplay.airplay

import java.io.IOException

/** Shared RTP ChaCha20-Poly1305 decryption for realtime and buffered audio streams. */
internal object AudioRtpCipher {
    const val RTP_HEADER_LEN = 12
    const val TAG_LEN = 16
    const val NONCE_LEN = 8
    const val TAIL_LEN = TAG_LEN + NONCE_LEN
    const val MIN_PACKET_LEN = RTP_HEADER_LEN + TAIL_LEN
    private const val AAD_OFFSET = 4
    private const val AAD_LEN = RTP_HEADER_LEN - AAD_OFFSET

    /**
     * Opens one wired RTP packet directly into a single header+payload array using [nonceScratch]
     * to avoid intermediate slices for AAD, ciphertext, nonce, and header concatenation.
     */
    fun openToRtp(
        key: ByteArray,
        wire: ByteArray,
        wireLength: Int = wire.size,
        nonceScratch: ByteArray = ByteArray(12),
    ): ByteArray {
        if (wireLength < MIN_PACKET_LEN) {
            throw IOException("audio packet shorter than RTP header plus tail")
        }
        nonceScratch[0] = 0
        nonceScratch[1] = 0
        nonceScratch[2] = 0
        nonceScratch[3] = 0
        val sealedEnd = wireLength - NONCE_LEN
        wire.copyInto(nonceScratch, 4, sealedEnd, wireLength)

        val sealedLen = sealedEnd - RTP_HEADER_LEN
        val plainLen = sealedLen - TAG_LEN
        val rtp = ByteArray(RTP_HEADER_LEN + plainLen)
        wire.copyInto(rtp, 0, 0, RTP_HEADER_LEN)
        val written = AirPlayCrypto.chachaOpenInto(
            key = key,
            nonce = nonceScratch,
            ciphertextAndTag = wire,
            offset = RTP_HEADER_LEN,
            length = sealedLen,
            aad = wire,
            aadOffset = AAD_OFFSET,
            aadLength = AAD_LEN,
            output = rtp,
            outputOffset = RTP_HEADER_LEN,
        )
        return if (written == plainLen) rtp else rtp.copyOf(RTP_HEADER_LEN + written)
    }
}
