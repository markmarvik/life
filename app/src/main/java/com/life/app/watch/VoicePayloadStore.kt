package com.life.app.watch

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

object VoicePayloadStore {
    fun write(
        dir: File,
        nowMs: Long,
        audio: ByteArray,
        sampleRate: Int,
        bitDepth: Int,
        channels: Int,
        codec: Int
    ): File {
        dir.mkdirs()
        val audioFile = File(dir, "$nowMs.bin")
        audioFile.writeBytes(audio)
        File(dir, "$nowMs.json").writeText(
            buildJsonObject {
                put("sampleRate", sampleRate)
                put("bitDepth", bitDepth)
                put("channels", channels)
                put("codec", codec)
                put("bytes", audio.size)
            }.toString()
        )
        return audioFile
    }
}
