package com.example.memorycalendar

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Large selections must fit Android's saved-state Binder budget, including pending trash requests. */
internal fun encodePhotoSelection(sources: Set<String>): ByteArray = ByteArrayOutputStream().use { bytes ->
    DataOutputStream(GZIPOutputStream(bytes)).use { output ->
        output.writeInt(sources.size)
        sources.forEach { output.writeUTF(it) }
    }
    bytes.toByteArray()
}

internal fun decodePhotoSelection(bytes: ByteArray): Set<String> =
    DataInputStream(GZIPInputStream(bytes.inputStream())).use { input ->
        val count = input.readInt()
        require(count in 0..1_000_000)
        buildSet { repeat(count) { add(input.readUTF()) } }
    }
