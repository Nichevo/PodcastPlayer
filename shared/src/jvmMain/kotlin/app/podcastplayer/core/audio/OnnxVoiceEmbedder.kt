package app.podcastplayer.core.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.FloatBuffer
import java.security.MessageDigest

/** Runs the [VoiceModel] with ONNX Runtime (each app brings the build for its own platform). */
class OnnxVoiceEmbedder(model: File, threads: Int) : VoiceEmbedder, AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(threads)
        env.createSession(model.path, o)
    }
    private val input = session.inputNames.first()

    override fun embed(features: FloatArray, frames: Int): FloatArray {
        val shape = longArrayOf(1, frames.toLong(), VoiceFeatures.BANDS.toLong())
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(features), shape).use { t ->
            session.run(mapOf(input to t)).use { r ->
                val out = (r.get(0) as OnnxTensor).floatBuffer
                FloatArray(out.remaining()).also { out.get(it) }
            }
        }
    }

    override fun close() = session.close()
}

/** The model file on this device. */
object VoiceModelFile {
    fun of(dir: File): File = File(dir, VoiceModel.FILE_NAME)

    /** Saves a download, and only keeps it if it's exactly the expected file. */
    fun save(from: InputStream, dir: File): File {
        dir.mkdirs()
        val part = File(dir, VoiceModel.FILE_NAME + ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            part.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = from.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
            val sum = digest.digest().joinToString("") { "%02x".format(it) }
            if (sum != VoiceModel.SHA256) throw IOException("The voice model didn't download properly")
            val file = of(dir)
            if (!part.renameTo(file)) throw IOException("Couldn't save the voice model")
            return file
        } finally {
            part.delete()
        }
    }
}
