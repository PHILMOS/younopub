package fr.younopub.tv

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.atomic.AtomicLong

/** Transforme les flux trouvés par NewPipeExtractor en sources lisibles par ExoPlayer. */
@OptIn(UnstableApi::class)
object Streams {
    private const val TAG = "YouNoPub"
    private val requestNumber = AtomicLong()

    /** Corps attendu par les serveurs vidéo pour les requêtes POST des clients mobiles. */
    private val POST_BODY = byteArrayOf(0x78, 0)

    /** Les sources possibles, de la meilleure à la plus dégradée. Bloquant (réseau). */
    fun candidates(info: StreamInfo, maxHeight: Int): List<() -> MediaSource> {
        val result = ArrayList<() -> MediaSource>()
        runCatching { adaptive(info, maxHeight) }
            .onFailure { Log.w(TAG, "Flux adaptatifs inutilisables", it) }
            .getOrNull()?.let { result += it }

        info.hlsUrl?.takeIf { it.isNotEmpty() }?.let { url ->
            result += { HlsMediaSource.Factory(http()).createMediaSource(MediaItem.fromUri(url)) }
        }
        info.videoStreams.filter { it.isUrl }.maxByOrNull { shortSide(it) }?.let { stream ->
            result += { progressive(stream) }
        }
        return result
    }

    /** Vidéo et audio séparés : le seul moyen de dépasser 360p sur les vidéos classiques. */
    private fun adaptive(info: StreamInfo, maxHeight: Int): (() -> MediaSource)? {
        val video = pickVideo(info.videoOnlyStreams, maxHeight) ?: return null
        val audio = pickAudio(info.audioStreams) ?: return null
        val videoSource = dash(video, info.duration)
        val audioSource = dash(audio, info.duration)
        return { MergingMediaSource(videoSource(), audioSource()) }
    }

    /**
     * YouTube bride les gros téléchargements continus : on décrit donc le fichier par un manifeste
     * DASH pour qu'ExoPlayer le demande par petits morceaux.
     */
    private fun dash(stream: Stream, durationSec: Long): () -> MediaSource {
        val itag = requireNotNull(stream.itagItem) { "itag absent" }
        val xml = if (stream.deliveryMethod == DeliveryMethod.DASH) {
            YoutubeOtfDashManifestCreator.fromOtfStreamingUrl(stream.content, itag, durationSec)
        } else {
            YoutubeProgressiveDashManifestCreator
                .fromProgressiveStreamingUrl(stream.content, itag, durationSec)
        }
        val uri = Uri.parse(stream.content)
        val manifest = DashManifestParser().parse(uri, xml.byteInputStream())
        return {
            DashMediaSource.Factory(chunked()).createMediaSource(manifest, MediaItem.fromUri(uri))
        }
    }

    private fun progressive(stream: Stream): MediaSource =
        ProgressiveMediaSource.Factory(chunked()).createMediaSource(MediaItem.fromUri(stream.content))

    // --- Choix des pistes ---

    private fun pickVideo(streams: List<VideoStream>, maxHeight: Int): VideoStream? {
        val playable = streams
            .filter { it.itagItem != null && it.deliveryMethod in SUPPORTED_DELIVERY }
            .mapNotNull { stream -> decoderScore(stream)?.let { stream to it } }
        // Un décodage logiciel en haute définition saccade sur la plupart des TV.
        val smooth = playable.filter { (stream, score) -> score > 0 || shortSide(stream) <= 720 }
        val allowed = smooth.filter { shortSide(it.first) <= maxHeight }
            .ifEmpty { listOfNotNull(smooth.minByOrNull { shortSide(it.first) }) }
        return allowed.maxWithOrNull(
            compareBy(
                { shortSide(it.first) },
                { it.first.fps },
                { it.second },
                { it.first.bitrate },
            ),
        )?.first
    }

    private fun pickAudio(streams: List<AudioStream>): AudioStream? = streams
        .filter { it.itagItem != null && it.deliveryMethod in SUPPORTED_DELIVERY }
        .maxWithOrNull(
            compareBy(
                {
                    when (it.audioTrackType) {
                        AudioTrackType.ORIGINAL -> 2 // la version originale avant les doublages auto
                        null -> 1
                        else -> 0
                    }
                },
                { it.averageBitrate },
            ),
        )

    private val SUPPORTED_DELIVERY = setOf(DeliveryMethod.PROGRESSIVE_HTTP, DeliveryMethod.DASH)

    /** Le petit côté, pour que « 1080p » ait le même sens sur une vidéo verticale. */
    private fun shortSide(stream: VideoStream) = minOf(stream.width, stream.height)

    /** 1 si un décodeur matériel sait lire ce flux, 0 si c'est un décodeur logiciel, null sinon. */
    private fun decoderScore(stream: VideoStream): Int? {
        val codec = stream.codec.orEmpty()
        val mime = when {
            codec.startsWith("avc1") -> "video/avc"
            codec.startsWith("vp9") || codec.startsWith("vp09") -> "video/x-vnd.on2.vp9"
            codec.startsWith("av01") -> "video/av01"
            else -> return null
        }
        val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                supportsSize(info, mime, stream)
        }
        if (decoders.isEmpty()) return null
        return if (decoders.any { isHardware(it) }) 1 else 0
    }

    private fun supportsSize(info: MediaCodecInfo, mime: String, stream: VideoStream): Boolean {
        val video = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
            ?: return false
        val fps = stream.fps.coerceAtLeast(1).toDouble()
        return video.areSizeAndRateSupported(stream.width, stream.height, fps)
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")

    // --- Réseau ---

    private fun http() = DefaultHttpDataSource.Factory()
        .setUserAgent(YoutubeParsingHelper.getVisionOsUserAgent(null))
        .setAllowCrossProtocolRedirects(true)
        .setKeepPostFor302Redirects(true)

    private fun chunked(): DataSource.Factory =
        ResolvingDataSource.Factory(http()) { toYoutubeRequest(it) }

    /**
     * Les serveurs vidéo de YouTube attendent l'intervalle d'octets dans l'URL (&range=) plutôt que
     * dans l'en-tête HTTP Range, un numéro de requête (&rn=), et une requête POST.
     */
    private fun toYoutubeRequest(spec: DataSpec): DataSpec {
        if (spec.uri.path?.startsWith("/videoplayback") != true) return spec
        val url = StringBuilder(spec.uri.toString())
        if (!url.contains("&rn=")) url.append("&rn=").append(requestNumber.getAndIncrement())
        val hasLength = spec.length != C.LENGTH_UNSET.toLong()
        if (spec.position != 0L || hasLength) {
            url.append("&range=").append(spec.position).append('-')
            if (hasLength) url.append(spec.position + spec.length - 1)
        }
        return spec.buildUpon()
            .setUri(url.toString())
            .setPosition(0)
            .setLength(C.LENGTH_UNSET.toLong())
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(POST_BODY)
            .build()
    }
}
