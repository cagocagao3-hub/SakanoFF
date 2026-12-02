package com.sakano.ff

import android.media.*
import android.media.projection.MediaProjection
import android.os.Build
import android.view.Surface
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/** Captura H.264/AAC em memória. Nenhum MP4 é criado até saveClip(). */
class ClipReplayCapture(
    private val projection: MediaProjection,
    private val width: Int,
    private val height: Int,
    private val fps: Int = 30,
    private val bitrate: Int = 2_800_000
) {
    private data class Sample(val track: Int, val ptsUs: Long, val flags: Int, val bytes: ByteArray)

    private val running = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private val lock = Any()
    private val samples = ArrayDeque<Sample>()
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var surface: Surface? = null
    @Volatile private var videoFormat: MediaFormat? = null
    @Volatile private var audioFormat: MediaFormat? = null
    @Volatile private var error: String? = null
    private var videoThread: Thread? = null
    private var audioThread: Thread? = null
    private var audioPtsUs = 0L
    private var audioPtsReady = false
    private var bytesInBuffer = 0L

    fun prepare(): Surface {
        check(Build.VERSION.SDK_INT >= 29) { "Áudio interno exige Android 10 ou superior." }
        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate.coerceIn(1_500_000, 4_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps.coerceIn(24, 30))
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        }
        videoCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
            it.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = it.createInputSurface()
            it.start()
        }

        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
            it.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            it.start()
        }
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .build()
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "O Android não disponibilizou a captura de áudio interno." }
        audioRecord = AudioRecord.Builder()
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
            .setBufferSizeInBytes(maxOf(minBuffer * 3, 24 * 1024))
            .setAudioPlaybackCaptureConfig(config)
            .build()
        check(audioRecord?.state == AudioRecord.STATE_INITIALIZED) { "Não foi possível iniciar o áudio interno." }
        return surface!!
    }

    fun start() {
        check(running.compareAndSet(false, true))
        audioRecord?.startRecording()
        videoThread = Thread({ drainVideo() }, "SakanoClip-Video").also { it.start() }
        audioThread = Thread({ captureAudio() }, "SakanoClip-Audio").also { it.start() }
    }

    private fun addSample(track: Int, ptsUs: Long, flags: Int, buffer: ByteBuffer, offset: Int, size: Int) {
        if (size <= 0) return
        val data = ByteArray(size)
        val copy = buffer.duplicate()
        copy.position(offset)
        copy.limit(offset + size)
        copy.get(data)
        synchronized(lock) {
            samples.addLast(Sample(track, ptsUs, flags, data))
            bytesInBuffer += data.size
            val newest = ptsUs
            val cutoff = newest - BUFFER_US
            while (samples.isNotEmpty() && (samples.first.ptsUs < cutoff || bytesInBuffer > MAX_BUFFER_BYTES)) {
                bytesInBuffer -= samples.removeFirst().bytes.size
            }
        }
    }

    private fun drainVideo() {
        val codec = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        var idleAfterStop = 0
        try {
            while (true) {
                val index = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> videoFormat = codec.outputFormat
                    index >= 0 -> {
                        val out = codec.getOutputBuffer(index)
                        if (out != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            addSample(TRACK_VIDEO, info.presentationTimeUs, info.flags, out, info.offset, info.size)
                        }
                        val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        codec.releaseOutputBuffer(index, false)
                        if (eos) break
                    }
                }
                if (stopping.get() && index < 0) {
                    idleAfterStop++
                    if (idleAfterStop >= 80) break
                    Thread.sleep(5)
                } else idleAfterStop = 0
            }
        } catch (e: Exception) { if (running.get()) error = e.message ?: "Falha ao codificar vídeo." }
    }

    private fun captureAudio() {
        val codec = audioCodec ?: return
        val recorder = audioRecord ?: return
        val info = MediaCodec.BufferInfo()
        val pcm = ShortArray(2048)
        try {
            while (running.get()) {
                val read = recorder.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                if (read > 0) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val input = codec.getInputBuffer(index)!!
                        input.clear()
                        val count = minOf(read, input.remaining() / 2).let { it - (it % CHANNELS) }
                        val frames = count / CHANNELS
                        input.asShortBuffer().put(pcm, 0, count)
                        if (!audioPtsReady) { audioPtsUs = System.nanoTime() / 1_000L; audioPtsReady = true }
                        val pts = audioPtsUs
                        audioPtsUs += frames.toLong() * 1_000_000L / SAMPLE_RATE
                        codec.queueInputBuffer(index, 0, count * 2, pts, 0)
                    }
                }
                drainAudio(codec, info)
            }
            val eos = codec.dequeueInputBuffer(10_000)
            if (eos >= 0) codec.queueInputBuffer(eos, 0, 0, audioPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            val until = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < until) drainAudio(codec, info)
        } catch (e: Exception) { if (running.get()) error = e.message ?: "Falha ao capturar áudio." }
    }

    private fun drainAudio(codec: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> audioFormat = codec.outputFormat
                index >= 0 -> {
                    val out = codec.getOutputBuffer(index)
                    if (out != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        addSample(TRACK_AUDIO, info.presentationTimeUs, info.flags, out, info.offset, info.size)
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(index, false)
                    if (eos) return
                }
                else -> return
            }
        }
    }

    /** Cria o MP4 somente após o toque. Começa em um keyframe para evitar vídeo corrompido. */
    fun saveClip(fd: java.io.FileDescriptor): Long {
        check(running.get()) { "O Clipador não está ativo." }
        check(error == null) { error ?: "Falha na captura." }
        val vf = videoFormat ?: throw IllegalStateException("Aguarde alguns segundos para o buffer ficar pronto.")
        val af = audioFormat ?: throw IllegalStateException("O áudio interno ainda está inicializando.")
        val snapshot: List<Sample>
        synchronized(lock) {
            val all = samples.toList()
            val latest = all.maxOfOrNull { it.ptsUs } ?: 0L
            val earliestVideo = all.filter { it.track == TRACK_VIDEO }.minOfOrNull { it.ptsUs } ?: latest
            check(latest - earliestVideo >= 29_000_000L) { "O buffer ainda está enchendo. Aguarde 30 segundos antes do primeiro Clip." }
            val cutoff = latest - CLIP_US
            val start = all.firstOrNull { it.track == TRACK_VIDEO && (it.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 && it.ptsUs >= cutoff }
                ?: all.firstOrNull { it.track == TRACK_VIDEO && (it.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 }
                ?: throw IllegalStateException("O buffer ainda não possui um quadro-chave. Aguarde um instante.")
            snapshot = all.filter { it.ptsUs >= start.ptsUs }.sortedBy { it.ptsUs }
        }
        val videoSamples = snapshot.filter { it.track == TRACK_VIDEO }
        check(videoSamples.isNotEmpty()) { "Ainda não há vídeo suficiente para criar o Clip." }
        val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val vt = muxer.addTrack(vf)
            val at = muxer.addTrack(af)
            muxer.start()
            val origin = videoSamples.first().ptsUs
            val info = MediaCodec.BufferInfo()
            snapshot.forEach { sample ->
                if (sample.track == TRACK_AUDIO || sample.track == TRACK_VIDEO) {
                    val buffer = ByteBuffer.wrap(sample.bytes)
                    info.set(0, sample.bytes.size, (sample.ptsUs - origin).coerceAtLeast(0L), sample.flags)
                    muxer.writeSampleData(if (sample.track == TRACK_VIDEO) vt else at, buffer, info)
                }
            }
            muxer.stop()
            return (videoSamples.last().ptsUs - origin).coerceAtLeast(0L) / 1000L
        } finally { muxer.release() }
    }

    fun stop() {
        if (!running.getAndSet(false) && videoCodec == null && audioCodec == null) return
        stopping.set(true)
        try { audioRecord?.stop() } catch (_: Exception) {}
        try { videoCodec?.signalEndOfInputStream() } catch (_: Exception) {}
        try { audioThread?.join(1800) } catch (_: Exception) {}
        try { videoThread?.join(1800) } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}; audioRecord = null
        try { videoCodec?.stop(); videoCodec?.release() } catch (_: Exception) {}; videoCodec = null
        try { audioCodec?.stop(); audioCodec?.release() } catch (_: Exception) {}; audioCodec = null
        try { surface?.release() } catch (_: Exception) {}; surface = null
        synchronized(lock) { samples.clear(); bytesInBuffer = 0 }
        if (error != null) throw IllegalStateException(error)
    }

    companion object {
        private const val TRACK_VIDEO = 0
        private const val TRACK_AUDIO = 1
        private const val SAMPLE_RATE = 48000
        private const val CHANNELS = 2
        private const val CLIP_US = 30_000_000L
        private const val BUFFER_US = 32_000_000L
        // Limite rígido para aparelhos com pouca RAM; bitrate também é limitado a 2,8 Mbps.
        private const val MAX_BUFFER_BYTES = 14L * 1024L * 1024L
    }
}
