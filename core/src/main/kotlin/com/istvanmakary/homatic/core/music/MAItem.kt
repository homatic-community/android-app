package com.istvanmakary.homatic.core.music

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import java.util.Locale

/** Music Assistant media types (the `media_type` of MA items / services). */
enum class MAMediaType {
    artist, album, track, playlist, radio, podcast, audiobook;

    val raw: String get() = name

    /** Key in the `search` response. */
    val resultKey: String get() = if (this == radio) "radio" else "${name}s"

    val title: String get() = when (this) {
        artist -> tr("Artists")
        album -> tr("Albums")
        track -> tr("Tracks")
        playlist -> tr("Playlists")
        radio -> tr("Radio")
        podcast -> tr("Podcasts")
        audiobook -> tr("Audiobooks")
    }

    val chip: String get() = when (this) {
        artist -> tr("Artist")
        album -> tr("Album")
        track -> tr("Track")
        playlist -> tr("Playlist")
        radio -> tr("Radio")
        podcast -> tr("Podcast")
        audiobook -> tr("Audiobook")
    }

    /** Placeholder / category icon (the iOS SF Symbol, as an MDI name). */
    val symbol: String get() = when (this) {
        artist -> "mdi:microphone-variant"
        album -> "mdi:album"
        track -> "mdi:music-note"
        playlist -> "mdi:playlist-music"
        radio -> "mdi:radio-tower"
        podcast -> "mdi:microphone"
        audiobook -> "mdi:book-open-variant"
    }

    /** MA API path segment: `music/<plural>/…`. */
    val apiPlural: String get() = if (this == radio) "radios" else "${name}s"

    /** Has children (browse_media drill-down) instead of being played directly. */
    val expands: Boolean get() = this == artist || this == album || this == playlist || this == podcast || this == audiobook

    companion object {
        fun of(raw: String?): MAMediaType? = entries.firstOrNull { it.name == raw }
    }
}

/** One MA media item – from `search` / `get_library` / queue items, or a `browse_media` child. */
class MAItem(
    val uri: String,
    /** Raw MA type / media class (`track`, `album`, … or `directory`). */
    val type: String,
    val name: String,
    val subtitle: String? = null,
    val imageURL: String? = null,
    val favorite: Boolean = false,
    /** Best available audio quality (MA API only). */
    val quality: MAQuality? = null,
    val duration: Double? = null,
    /** MA folder path (recommendation shelves) – browsed with `music/browse`. */
    val path: String? = null,
    /** Other providers' ids of the same item (library items): (provider instance, item id). */
    val mappings: List<Pair<String, String>> = emptyList(),
    /** The performers of a track / album (MA API and HA services), to open their page. */
    val artists: List<MAItem> = emptyList(),
    canExpand: Boolean? = null,
    canPlay: Boolean? = null,
) {
    val id: String get() = uri
    val canExpand: Boolean = canExpand ?: (MAMediaType.of(type)?.expands ?: false)
    val canPlay: Boolean = canPlay ?: true

    val mediaType: MAMediaType? get() = MAMediaType.of(type)
    val isArtist: Boolean get() = type == "artist"

    /** `provider://type/id` → (provider, id). */
    val ref: Pair<String, String>? get() {
        val r = uri.indexOf("://")
        if (r < 0) return null
        val provider = uri.substring(0, r)
        // Swift: split("/", maxSplits 1, omitting empties).last
        val rest = uri.substring(r + 3).trimStart('/')
        if (rest.isEmpty()) return null
        val i = rest.indexOf('/')
        val id = if (i < 0) rest else rest.substring(i + 1).ifEmpty { rest.substring(0, i) }
        return provider to id
    }

    override fun equals(other: Any?) = other is MAItem && other.uri == uri && other.name == name
    override fun hashCode() = uri.hashCode()
    override fun toString() = "MAItem($uri, $name)"

    fun withMappings(mappings: List<Pair<String, String>>) = MAItem(
        uri, type, name, subtitle, imageURL, favorite, quality, duration, path, mappings, artists, canExpand, canPlay)

    companion object {
        /** Built-in name of a provider domain (when MA's own instance names aren't known). */
        fun providerName(domain: String): String = when (domain) {
            "tidal" -> "Tidal"
            "spotify" -> "Spotify"
            "qobuz" -> "Qobuz"
            "deezer" -> "Deezer"
            "ytmusic" -> "YouTube Music"
            "apple_music" -> "Apple Music"
            "soundcloud" -> "SoundCloud"
            "tunein" -> "TuneIn"
            "radiobrowser" -> "Radio Browser"
            "builtin" -> tr("Built-in")
            "library" -> tr("Library")
            else -> if (domain.startsWith("filesystem")) tr("File") else capitalized(domain.replace('_', ' '))
        }

        /** Swift's `capitalized`: every word starts upper case, the rest lower. */
        private fun capitalized(s: String): String =
            s.split(' ').joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.titlecase(Locale.getDefault()) } }

        /** MA search / library item; null without `uri` + `media_type`. */
        fun fromMA(j: JSON, image: (String?) -> String?): MAItem? {
            val uri = j["uri"].string ?: return null
            val type = j["media_type"].string ?: return null
            val version = j["version"].string ?: ""
            val baseName = j["name"].string ?: uri
            val name = if (version.isEmpty()) baseName else "$baseName ($version)"
            val artistList = j["artists"].array.orEmpty()
            val artistNames = artistList.mapNotNull { it["name"].string }.joinToString(", ")
            val subtitle = when (type) {
                "track" -> listOf(artistNames, j["album"]["name"].string ?: "").filter { it.isNotEmpty() }.joinToString(" · ")
                "album" -> artistNames.ifEmpty { null }
                "playlist" -> j["owner"].string
                else -> null
            }
            val imageURL = image(imagePath(j) ?: j["album"]?.let { imagePath(it) })
            val maps = j["provider_mappings"].array.orEmpty()
            val quality = maps.filter { it["available"].bool != false }.mapNotNull { MAQuality.of(it["audio_format"]) }.maxOrNull()
            val mappings = maps.mapNotNull { m ->
                val p = m["provider_instance"].string ?: return@mapNotNull null
                val id = m["item_id"].string ?: return@mapNotNull null
                p to id
            }
            val artists = if (type == "artist") emptyList() else artistList.mapNotNull { fromMA(it, image) }
            val path: String?
            val canExpand: Boolean
            val canPlay: Boolean
            if (type == "folder") {
                path = j["path"].string
                canExpand = path != null
                canPlay = false
            } else {
                path = null
                canExpand = MAMediaType.of(type)?.expands ?: false
                canPlay = j["is_playable"].bool ?: true
            }
            return MAItem(uri, type, name, subtitle, imageURL, j["favorite"].bool ?: false, quality, j["duration"].double, path,
                mappings, artists, canExpand, canPlay)
        }

        /** HA services give `image` as a URL; the MA API as an object or under `metadata.images`. */
        fun imagePath(j: JSON): String? {
            j["image"].string?.let { return it }
            val o = j["image"]
            if (o != null && o["remotely_accessible"].bool != false) o["path"].string?.let { return it }
            val imgs = j["metadata"]["images"].array.orEmpty()
            return (imgs.firstOrNull { it["type"].string == "thumb" && it["remotely_accessible"].bool != false }
                ?: imgs.firstOrNull { it["remotely_accessible"].bool != false })?.get("path").string
        }

        /** `browse_media` child: tracks / albums come as "Artist - Title". */
        fun fromBrowse(j: JSON, image: (String?) -> String?): MAItem? {
            val uri = j["media_content_id"].string ?: return null
            val type = j["media_class"].string ?: "directory"
            val title = j["title"].string ?: uri
            val sep = title.indexOf(" - ")
            val name: String
            val subtitle: String?
            if ((type == "track" || type == "album") && sep >= 0) {
                name = title.substring(sep + 3)
                subtitle = title.substring(0, sep)
            } else {
                name = title
                subtitle = null
            }
            return MAItem(uri, type, name, subtitle, image(j["thumbnail"].string), canExpand = j["can_expand"].bool ?: false,
                canPlay = j["can_play"].bool ?: false)
        }
    }
}

/** Audio format of a provider mapping / stream: "FLAC 24/96", "OGG 320". */
data class MAQuality(val codec: String, val sampleRate: Int, val bitDepth: Int, val bitRate: Int) : Comparable<MAQuality> {
    val isLossless: Boolean get() = codec in losslessCodecs || codec.startsWith("pcm")

    /** Apple's line: lossless above 48 kHz is hi-res. */
    val isHiRes: Boolean get() = isLossless && sampleRate > 48_000

    val label: String get() {
        if (isLossless) {
            val khz = sampleRate / 1000.0
            val rate = if (Math.rint(khz) == khz) khz.toInt().toString() else String.format(Locale.ROOT, "%.1f", khz)
            return "${codec.uppercase()} $bitDepth/$rate"
        }
        return if (bitRate > 0) "${codec.uppercase()} $bitRate" else codec.uppercase()
    }

    private val score: Long get() = (if (isLossless) 1_000_000_000L else 0L) + bitDepth * 1_000_000L + sampleRate + bitRate
    override fun compareTo(other: MAQuality) = score.compareTo(other.score)

    companion object {
        private val losslessCodecs = setOf("flac", "alac", "wav", "aiff", "dsf", "dff", "wavpack", "ape", "pcm")

        fun of(j: JSON?): MAQuality? {
            val c = j["content_type"].string ?: return null
            if (c == "?" || c.isEmpty()) return null
            return MAQuality(c.lowercase(), j["sample_rate"].int ?: 0, j["bit_depth"].int ?: 0, j["bit_rate"].int ?: 0)
        }
    }
}

data class MAQueue(
    val items: List<Item> = emptyList(),
    val currentIndex: Int? = null,
    val total: Int = 0,
    /** What's actually streamed now (`stream_details`). */
    val streamQuality: MAQuality? = null,
) {
    data class Item(val id: String, val item: MAItem?, val name: String, val duration: Double?, val imageURL: String?)
}

enum class MAEnqueue { play, replace, next, add }

/** A music provider instance in MA ("Bence Spotify" = `spotify--a1B2c3D4`). */
data class MAProvider(val id: String, val domain: String, val name: String)
