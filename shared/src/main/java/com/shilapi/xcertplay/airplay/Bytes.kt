package com.shilapi.xcertplay.airplay

import com.shilapi.xcertplay.io.BinaryEncoding

internal fun concatBytes(vararg arrays: ByteArray): ByteArray {
    val output = ByteArray(arrays.sumOf { it.size })
    var offset = 0
    for (array in arrays) {
        array.copyInto(output, offset)
        offset += array.size
    }
    return output
}

internal fun String.asciiBytes(): ByteArray = toByteArray(Charsets.US_ASCII)

internal fun ByteArray.toHexString(): String = BinaryEncoding.toHex(this)
