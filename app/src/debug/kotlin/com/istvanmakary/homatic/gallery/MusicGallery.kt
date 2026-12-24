package com.istvanmakary.homatic.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.ui.music.MusicRoot
import com.istvanmakary.homatic.ui.music.MusicRoute
import com.istvanmakary.homatic.ui.music.MusicSettingsPage
import com.istvanmakary.homatic.ui.music.MusicSettingsSheet
import com.istvanmakary.homatic.ui.music.MusicGroupingScreen
import com.istvanmakary.homatic.ui.music.MusicProvider
import com.istvanmakary.homatic.ui.music.MusicSourcesScreen
import com.istvanmakary.homatic.ui.music.NowPlayingSheetContent
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.theme.AppBackground
import kotlinx.serialization.json.JsonObject

/**
 * The music stories' fixed world (iOS `MusicMock` + `MusicStory`): speakers, accounts and a small library behind the
 * Music Assistant API mock, and which screen / player / sources each story id shows.
 */
object MusicGallery {
    sealed interface Screen {
        data class Home(val query: String = "") : Screen
        data object Settings : Screen
        data object Sources : Screen
        data object Grouping : Screen
        data class NowPlaying(val volumeExpanded: Boolean, val expanded: Boolean = true) : Screen
        data class Detail(val item: MAItem) : Screen
    }

    class Preset(val screen: Screen, val selected: String = "media_player.nappali", val hidden: Set<String> = emptySet(), val height: Double = 844.0)

    val speakers = listOf(
        Triple("media_player.nappali", "RINCON_N", "Nappali"), Triple("media_player.konyha", "RINCON_K", "Konyha"),
        Triple("media_player.terasz", "RINCON_T", "Terasz"), Triple("media_player.szauna", "RINCON_S", "Szauna"),
        Triple("media_player.furdo", "RINCON_F", "Fürdő"),
    )
    /** Plays with MA but can't sync with the others – in the volume list, not in grouping. */
    val hifi = Triple("media_player.hifi", "up_hifi", "Hifi")

    val registry: List<JSON> = (speakers.map { it.first } + hifi.first).map { jsonOf("ei" to it, "pl" to "music_assistant", "di" to "dev-$it") }

    val providers: List<JSON> = listOf(
        jsonOf("instance_id" to "spotify--bence", "domain" to "spotify", "name" to "Bence Spotify", "type" to "music"),
        jsonOf("instance_id" to "spotify--anna", "domain" to "spotify", "name" to "Anna Spotify", "type" to "music"),
        jsonOf("instance_id" to "tidal--bence", "domain" to "tidal", "name" to "Bence Tidal", "type" to "music"),
        jsonOf("instance_id" to "sonos", "domain" to "sonos", "name" to "Sonos", "type" to "player"),
    )

    private val players: List<JSON> get() {
        val ids = speakers.map { it.second }
        return speakers.map { (_, id, name) ->
            jsonOf("player_id" to id, "provider" to "sonos", "type" to "player", "name" to name, "enabled" to true,
                "hide_player_in_ui" to listOf("when_unavailable", "when_synced"), "can_group_with" to ids.filter { it != id })
        } + jsonOf("player_id" to hifi.second, "provider" to "universal_player", "type" to "player", "name" to hifi.third, "enabled" to true,
            "can_group_with" to emptyList<String>())
    }

    private fun format(source: String): JSON =
        if (source.startsWith("tidal")) jsonOf("content_type" to "flac", "sample_rate" to 96000, "bit_depth" to 24)
        else jsonOf("content_type" to "ogg", "sample_rate" to 44100, "bit_depth" to 16, "bit_rate" to 320)

    /** A library item (`library://…`) in the given provider instances. */
    private fun item(type: String, id: String, name: String, artist: String? = null, album: String? = null, owner: String? = null,
                     favorite: Boolean = false, sources: List<String>): JSON {
        val o = linkedMapOf<String, Any?>("uri" to "library://$type/$id", "media_type" to type, "name" to name, "favorite" to favorite,
            "provider_mappings" to sources.map { jsonOf("provider_instance" to it, "item_id" to "$it-$id", "available" to true, "audio_format" to format(it)) })
        artist?.let { o["artists"] = listOf(jsonOf("name" to it)) }
        album?.let { o["album"] = jsonOf("name" to it) }
        owner?.let { o["owner"] = it }
        if (type == "track") o["duration"] = 245
        return json(o)
    }

    /** An item straight from one provider (search results, mixes). */
    private fun providerItem(type: String, source: String, id: String, name: String, artist: String? = null): JSON {
        val o = linkedMapOf<String, Any?>("uri" to "$source://$type/$id", "media_type" to type, "name" to name,
            "provider_mappings" to listOf(jsonOf("provider_instance" to source, "item_id" to id, "available" to true, "audio_format" to format(source))))
        artist?.let { o["artists"] = listOf(jsonOf("name" to it)) }
        return json(o)
    }

    private val albums = listOf(
        item("album", "ram", "Random Access Memories", artist = "Daft Punk", favorite = true, sources = listOf("tidal--bence", "spotify--bence")),
        item("album", "rumours", "Rumours", artist = "Fleetwood Mac", favorite = true, sources = listOf("spotify--anna", "spotify--bence")),
        item("album", "folklore", "folklore", artist = "Taylor Swift", favorite = true, sources = listOf("spotify--anna")),
        item("album", "kob", "Kind of Blue", artist = "Miles Davis", favorite = true, sources = listOf("tidal--bence")),
        item("album", "abbey", "Abbey Road", artist = "The Beatles", sources = listOf("spotify--anna")),
    )
    private val playlists = listOf(
        item("playlist", "liked-bence", "Liked Songs Bence", owner = "Bence", favorite = true, sources = listOf("spotify--bence")),
        item("playlist", "liked-anna", "Liked Songs Anna", owner = "Anna", favorite = true, sources = listOf("spotify--anna")),
        item("playlist", "esti", "Esti chill", owner = "Bence", favorite = true, sources = listOf("tidal--bence")),
    )
    private val artists = listOf(
        item("artist", "daft", "Daft Punk", favorite = true, sources = listOf("tidal--bence", "spotify--bence")),
        item("artist", "taylor", "Taylor Swift", favorite = true, sources = listOf("spotify--anna")),
    )
    private val tracks = listOf(
        item("track", "lucky", "Get Lucky", artist = "Daft Punk", album = "Random Access Memories", sources = listOf("tidal--bence", "spotify--bence")),
        item("track", "dreams", "Dreams", artist = "Fleetwood Mac", album = "Rumours", sources = listOf("spotify--anna")),
        item("track", "cardigan", "cardigan", artist = "Taylor Swift", album = "folklore", sources = listOf("spotify--anna")),
        item("track", "sowhat", "So What", artist = "Miles Davis", album = "Kind of Blue", sources = listOf("tidal--bence")),
    )

    /** Random Access Memories, Get Lucky (what's on in the stories) eighth. */
    private val ramTracks: List<JSON> =
        listOf("Give Life Back to Music", "The Game of Love", "Giorgio by Moroder", "Within", "Instant Crush", "Lose Yourself to Dance", "Touch").map {
            item("track", it.lowercase().replace(" ", "-"), it, artist = "Daft Punk", album = "Random Access Memories", sources = listOf("tidal--bence"))
        } + tracks[0] + listOf("Beyond", "Motherboard").map {
            item("track", it.lowercase(), it, artist = "Daft Punk", album = "Random Access Memories", sources = listOf("tidal--bence"))
        }

    /** MA's monochrome provider logos (Inkscape SVGs, as `providers/icon` sends them). */
    private val tidalIcon =
        "data:image/svg+xml;base64,PD94bWwgdmVyc2lvbj0iMS4wIiBlbmNvZGluZz0iVVRGLTgiIHN0YW5kYWxvbmU9Im5vIj8+PH" +
        "N2ZyAgIHZpZXdCb3g9IjAgMCA1MS4yIDUxLjIiICAgZmlsbD0ibm9uZSIgICB2ZXJzaW9uPSIxLjEiICAgaWQ9InN2ZzQiICAgc2" +
        "9kaXBvZGk6ZG9jbmFtZT0iaWNvbl9tb25vY2hyb21lLnN2ZyIgICB3aWR0aD0iNTEyIiAgIGhlaWdodD0iNTEyIiAgIGlua3NjYX" +
        "BlOnZlcnNpb249IjEuMy4yICgwOTFlMjBlLCAyMDIzLTExLTI1LCBjdXN0b20pIiAgIHhtbG5zOmlua3NjYXBlPSJodHRwOi8vd3" +
        "d3Lmlua3NjYXBlLm9yZy9uYW1lc3BhY2VzL2lua3NjYXBlIiAgIHhtbG5zOnNvZGlwb2RpPSJodHRwOi8vc29kaXBvZGkuc291cm" +
        "NlZm9yZ2UubmV0L0RURC9zb2RpcG9kaS0wLmR0ZCIgICB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciICAgeG1sbn" +
        "M6c3ZnPSJodHRwOi8vd3d3LnczLm9yZy8yMDAwL3N2ZyI+ICA8ZGVmcyAgICAgaWQ9ImRlZnM0IiAvPiAgPHNvZGlwb2RpOm5hbW" +
        "VkdmlldyAgICAgaWQ9Im5hbWVkdmlldzQiICAgICBwYWdlY29sb3I9IiNmZmZmZmYiICAgICBib3JkZXJjb2xvcj0iIzAwMDAwMC" +
        "IgICAgIGJvcmRlcm9wYWNpdHk9IjAuMjUiICAgICBpbmtzY2FwZTpzaG93cGFnZXNoYWRvdz0iMiIgICAgIGlua3NjYXBlOnBhZ2" +
        "VvcGFjaXR5PSIwLjAiICAgICBpbmtzY2FwZTpwYWdlY2hlY2tlcmJvYXJkPSIwIiAgICAgaW5rc2NhcGU6ZGVza2NvbG9yPSIjZD" +
        "FkMWQxIiAgICAgaW5rc2NhcGU6em9vbT0iMS43MzI0MjE5IiAgICAgaW5rc2NhcGU6Y3g9IjI1NiIgICAgIGlua3NjYXBlOmN5PS" +
        "IyNTYiICAgICBpbmtzY2FwZTp3aW5kb3ctd2lkdGg9IjE5MjAiICAgICBpbmtzY2FwZTp3aW5kb3ctaGVpZ2h0PSIxMTI5IiAgIC" +
        "AgaW5rc2NhcGU6d2luZG93LXg9Ii04IiAgICAgaW5rc2NhcGU6d2luZG93LXk9Ii04IiAgICAgaW5rc2NhcGU6d2luZG93LW1heG" +
        "ltaXplZD0iMSIgICAgIGlua3NjYXBlOmN1cnJlbnQtbGF5ZXI9InN2ZzQiIC8+ICA8ZyAgICAgaWQ9Imc0IiAgICAgdHJhbnNmb3" +
        "JtPSJtYXRyaXgoMi41NjEzOTgsMCwwLDIuNTYxMzk4LC01LjEyMjc5NTksLTcuNjQ5MDg3KSI+ICAgIDxwYXRoICAgICAgIGQ9Ik" +
        "0gMiw5Ljc1IDUuMzMzMzMsNi41IDguNjY2NjcsOS43NSA1LjMzMzMzLDEzIFoiICAgICAgIGZpbGw9IiNmZmZmZmYiICAgICAgIG" +
        "lkPSJwYXRoMSIgLz4gICAgPHBhdGggICAgICAgZD0iTSA4LjY2NjY3LDkuNzUgMTIsNi41IDE1LjMzMzMsOS43NSAxMiwxMyBaIi" +
        "AgICAgICBmaWxsPSIjZmZmZmZmIiAgICAgICBpZD0icGF0aDIiIC8+ICAgIDxwYXRoICAgICAgIGQ9Ik0gMTUuMzMzMyw5Ljc1ID" +
        "E4LjY2NjcsNi41IDIyLDkuNzUgMTguNjY2NywxMyBaIiAgICAgICBmaWxsPSIjZmZmZmZmIiAgICAgICBpZD0icGF0aDMiIC8+IC" +
        "AgIDxwYXRoICAgICAgIGQ9Ik0gOC42NjY2NywxNi4yNSAxMiwxMyAxNS4zMzMzLDE2LjI1IDEyLDE5LjUgWiIgICAgICAgZmlsbD" +
        "0iI2ZmZmZmZiIgICAgICAgaWQ9InBhdGg0IiAvPiAgPC9nPjwvc3ZnPg=="

    private val spotifyIcon =
        "data:image/svg+xml;base64,PD94bWwgdmVyc2lvbj0iMS4wIiBlbmNvZGluZz0iVVRGLTgiIHN0YW5kYWxvbmU9Im5vIj8+PH" +
        "N2ZyAgIHZpZXdCb3g9IjAgMCA1MTIuMDAwMDIgNTExLjk5OTk4IiAgIHNoYXBlLXJlbmRlcmluZz0iZ2VvbWV0cmljUHJlY2lzaW" +
        "9uIiAgIHRleHQtcmVuZGVyaW5nPSJnZW9tZXRyaWNQcmVjaXNpb24iICAgaW1hZ2UtcmVuZGVyaW5nPSJvcHRpbWl6ZVF1YWxpdH" +
        "kiICAgZmlsbC1ydWxlPSJldmVub2RkIiAgIGNsaXAtcnVsZT0iZXZlbm9kZCIgICB2ZXJzaW9uPSIxLjEiICAgaWQ9InN2ZzEiIC" +
        "Agc29kaXBvZGk6ZG9jbmFtZT0iaWNvbl9tb25vY2hyb21lLnN2ZyIgICBpbmtzY2FwZTp2ZXJzaW9uPSIxLjMuMiAoMDkxZTIwZS" +
        "wgMjAyMy0xMS0yNSwgY3VzdG9tKSIgICB3aWR0aD0iNTEyIiAgIGhlaWdodD0iNTEyIiAgIHhtbG5zOmlua3NjYXBlPSJodHRwOi" +
        "8vd3d3Lmlua3NjYXBlLm9yZy9uYW1lc3BhY2VzL2lua3NjYXBlIiAgIHhtbG5zOnNvZGlwb2RpPSJodHRwOi8vc29kaXBvZGkuc2" +
        "91cmNlZm9yZ2UubmV0L0RURC9zb2RpcG9kaS0wLmR0ZCIgICB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciICAgeG" +
        "1sbnM6c3ZnPSJodHRwOi8vd3d3LnczLm9yZy8yMDAwL3N2ZyI+ICA8ZGVmcyAgICAgaWQ9ImRlZnMxIiAvPiAgPHNvZGlwb2RpOm" +
        "5hbWVkdmlldyAgICAgaWQ9Im5hbWVkdmlldzEiICAgICBwYWdlY29sb3I9IiNmZmZmZmYiICAgICBib3JkZXJjb2xvcj0iIzAwMD" +
        "AwMCIgICAgIGJvcmRlcm9wYWNpdHk9IjAuMjUiICAgICBpbmtzY2FwZTpzaG93cGFnZXNoYWRvdz0iMiIgICAgIGlua3NjYXBlOn" +
        "BhZ2VvcGFjaXR5PSIwLjAiICAgICBpbmtzY2FwZTpwYWdlY2hlY2tlcmJvYXJkPSIwIiAgICAgaW5rc2NhcGU6ZGVza2NvbG9yPS" +
        "IjZDFkMWQxIiAgICAgaW5rc2NhcGU6em9vbT0iMS43MzI0MjE5IiAgICAgaW5rc2NhcGU6Y3g9IjI1NiIgICAgIGlua3NjYXBlOm" +
        "N5PSIyNTYiICAgICBpbmtzY2FwZTp3aW5kb3ctd2lkdGg9IjE5MjAiICAgICBpbmtzY2FwZTp3aW5kb3ctaGVpZ2h0PSIxMTI5Ii" +
        "AgICAgaW5rc2NhcGU6d2luZG93LXg9Ii04IiAgICAgaW5rc2NhcGU6d2luZG93LXk9Ii04IiAgICAgaW5rc2NhcGU6d2luZG93LW" +
        "1heGltaXplZD0iMSIgICAgIGlua3NjYXBlOmN1cnJlbnQtbGF5ZXI9InN2ZzEiIC8+ICA8cGF0aCAgICAgZD0iTSAyNTYuMjMxOT" +
        "YsLTAuMDA2MTU2NDggQyAxMTQuNzIxMzIsLTAuMDA2MTU2NDggMCwxMTQuNzExMzIgMCwyNTYuMjIxOTYgYyAwLDE0MS41MTQ0OC" +
        "AxMTQuNzIxMzIsMjU2LjIyODExIDI1Ni4yMzE5NiwyNTYuMjI4MTEgMTQxLjUyNjAxLDAgMjU2LjIzNTc5LC0xMTQuNzA5NzkgMj" +
        "U2LjIzNTc5LC0yNTYuMjI4MTEgQyA1MTIuNDY3NzUsMTE0LjcxOSAzOTcuNzU3OTcsMC4wMDUzNzQwNyAyNTYuMjI4MTEsMC4wMD" +
        "UzNzQwNyBMIDI1Ni4yMzE5NiwtMC4wMSBaIE0gMzczLjczOTgyLDM2OS41NTE5MiBjIC00LjU4OTE1LDcuNTI1NjEgLTE0LjQ0MD" +
        "A5LDkuOTE2MjggLTIxLjk2OTU0LDUuMjkyNTMgLTYwLjE1ODc0LC0zNi43NDc4OCAtMTM1Ljg5NTI2LC00NS4wNjkwOSAtMjI1Lj" +
        "A4Nzk0LC0yNC42OTA3NyAtOC41OTQxLDEuOTU2MzYgLTE3LjE2MTMxLC0zLjQyODQxIC0xOS4xMjE1LC0xMi4wMjYzNiAtMS45Nj" +
        "c4OCwtOC41OTc5NSAzLjM5NzY3LC0xNy4xNjUxNSAxMi4wMTQ4NCwtMTkuMTIxNSA5Ny42MDYxMywtMjIuMzAwMDkgMTgxLjMyOT" +
        "Q5LC0xMi42OTg5OCAyNDguODcxNjIsMjguNTc2NTUgNy41Mjk0NSw0LjYxOTkxIDkuOTE2MjgsMTQuNDQwMSA1LjI5MjUyLDIxLj" +
        "k2OTU1IHogbSAzMS4zNjMxMSwtNjkuNzY3NTQgYyAtNS43ODQ1LDkuMzk3NDEgLTE4LjA4Mzc1LDEyLjM2NDYxIC0yNy40NzczMS" +
        "w2LjU4Mzk1IEMgMzA4Ljc0OTc5LDI2NC4wMzE5OCAyMDMuNzY0MSwyNTEuNzcxMTYgMTIyLjI5NjksMjc2LjUwNDIgYyAtMTAuNT" +
        "Y1ODQsMy4xOTAxMiAtMjEuNzIzNTcsLTIuNzYzNDkgLTI0LjkyOTA2NSwtMTMuMzEwMSAtMy4xODI0MzEsLTEwLjU2NTgzIDIuNz" +
        "c1MDI1LC0yMS43MDA1IDEzLjMyMTYyNSwtMjQuOTEzNjkgOTMuMDU1NDIsLTI4LjIzNDQ4IDIwOC43NDE0NiwtMTQuNTU5MjQgMj" +
        "g3LjgzNzIyLDM0LjA0NTg4IDkuMzkzNTUsNS43ODQ1IDEyLjM2MDc1LDE4LjA4Mzc2IDYuNTgwMDksMjcuNDY1NzkgdiAtMC4wMD" +
        "QgeiBtIDIuNjk0MzEsLTcyLjY1MDE2IGMgLTgyLjU4NTY3LC00OS4wNTA5OCAtMjE4LjgzNDUzLC01My41NTk0MyAtMjk3LjY4MD" +
        "Q2LC0yOS42Mjk2OCAtMTIuNjYwNTQ0LDMuODM5NjcgLTI2LjA1MTM2LC0zLjMwNTQzIC0yOS44ODcxOSwtMTUuOTY5ODIgLTMuOD" +
        "M1ODMxLC0xMi42NjgyNCAzLjMwNTQyNSwtMjYuMDQ3NTMgMTUuOTczNjYsLTI5Ljg5NDg4IDkwLjUxMSwtMjcuNDc3MzEgMjQwLj" +
        "k3MzE5LC0yMi4xNjk0MiAzMzYuMDU0MTMsMzQuMjc2NDkgMTEuNDExNDEsNi43NjA3NSAxNS4xNDczMSwyMS40NjYwNSA4LjM4Mj" +
        "cxLDMyLjgzOTAxIC02LjczMzg0LDExLjM4ODM1IC0yMS40ODE0MiwxNS4xNDM0NyAtMzIuODMxMzIsOC4zNzg4OCB6IiAgICAgZm" +
        "lsbD0iIzFlZDc2MCIgICAgIGZpbGwtcnVsZT0ibm9uemVybyIgICAgIGlkPSJwYXRoMSIgICAgIHN0eWxlPSJmaWxsOiNmZmZmZm" +
        "Y7ZmlsbC1vcGFjaXR5OjE7c3Ryb2tlLXdpZHRoOjAuMzg0MzUyIiAvPjwvc3ZnPg=="

    val api: MockBackend.MusicAssistantMock get() = MockBackend.MusicAssistantMock(
        providers = providers,
        players = players,
        entityPlayerIDs = (speakers.map { it.first to it.second } + (hifi.first to hifi.second)).toMap(),
        library = mapOf("albums" to albums, "playlists" to playlists, "artists" to artists, "tracks" to tracks),
        icons = mapOf("tidal" to tidalIcon, "spotify" to spotifyIcon),
        tracks = mapOf("ram" to ramTracks, "esti" to listOf(tracks[1], tracks[3], tracks[0], tracks[2])),
        recommendations = listOf(
            jsonOf("provider" to "tidal--bence", "name" to "Custom mixes", "media_type" to "folder"),
            jsonOf("provider" to "recommendations", "name" to "Random albums", "media_type" to "folder"),
        ),
        browse = mapOf(
            "tidal--bence://recommendations" to listOf(jsonOf("uri" to "tidal--bence://folder/mixes", "media_type" to "folder", "name" to "Custom mixes",
                "path" to "tidal--bence://recommendations/mixes")),
            "tidal--bence://recommendations/mixes" to listOf(providerItem("playlist", "tidal--bence", "mix1", "My Mix 1"),
                providerItem("playlist", "tidal--bence", "mix2", "My Daily Discovery"), providerItem("playlist", "tidal--bence", "mix3", "My Mix 2"),
                providerItem("playlist", "tidal--bence", "mix4", "My New Arrivals")),
            "recommendations://recent_tracks" to tracks + listOf(providerItem("track", "tidal--bence", "otmt", "One More Time", artist = "Daft Punk"),
                providerItem("track", "spotify--anna", "gold", "Gold", artist = "Chet Faker")),
            "recommendations://random_albums" to listOf(albums[4], albums[3], albums[1]),
            "recommendations://most_played_tracks" to tracks,
        ),
        search = jsonOf(
            "artists" to listOf(artists[0]),
            "albums" to listOf(providerItem("album", "tidal--bence", "disc", "Discovery", artist = "Daft Punk"),
                providerItem("album", "spotify--anna", "disc", "Discovery", artist = "Daft Punk"), albums[0]),
            "tracks" to listOf(providerItem("track", "spotify--anna", "otmt", "One More Time", artist = "Daft Punk"),
                providerItem("track", "tidal--bence", "otmt", "One More Time", artist = "Daft Punk"), tracks[0]),
            "playlists" to emptyList<JSON>(), "radio" to emptyList<JSON>(),
        ),
    )

    private fun detailItem(j: JSON) = MAItem.fromMA(j) { null }!!

    private val pair = listOf("media_player.nappali", "media_player.konyha")
    private val anna = setOf("spotify--bence", "tidal--bence")

    /** What a music story (by id) shows; the iOS `MusicStory` values. */
    fun preset(id: String): Preset? = when (id) {
        "zene-fooldal" -> Preset(Screen.Home(), height = 2300.0)
        "zene-fooldal-csak-anna-spotify" -> Preset(Screen.Home(), hidden = anna, height = 1700.0)
        "zene-album-most-szol" -> Preset(Screen.Detail(detailItem(albums[0])), height = 1300.0)
        "zene-lejatszasi-lista-most-szol" -> Preset(Screen.Detail(detailItem(playlists[2])))
        "zene-kereses-fioknevek" -> Preset(Screen.Home("Daft Punk"))
        "zene-beallitasok" -> Preset(Screen.Settings, hidden = setOf("tidal--bence"))
        "zene-beallitasok-forrasok" -> Preset(Screen.Sources, hidden = setOf("tidal--bence"))
        "zene-beallitasok-csoportositas" -> Preset(Screen.Grouping)
        "zene-most-szol" -> Preset(Screen.NowPlaying(false), height = 760.0)
        "zene-most-szol-felmagas" -> Preset(Screen.NowPlaying(false, expanded = false), height = 420.0)
        "zene-most-szol-hangerok-lenyitva", "zene-most-szol-lassu-music-assistant" -> Preset(Screen.NowPlaying(true), height = 900.0)
        else -> null
    }
}

/** The screen of a music story, as the app shows it (iOS `MusicStoryScreen`). */
@Composable
fun MusicStoryScreen(preset: MusicGallery.Preset) {
    val store = LocalStore.current
    MusicProvider(store) {
        when (val s = preset.screen) {
            is MusicGallery.Screen.Home -> MusicRoot(initialQuery = s.query)
            is MusicGallery.Screen.Detail -> MusicRoot(root = MusicRoute.Detail(s.item))
            MusicGallery.Screen.Settings -> AppBackground(Modifier.fillMaxSize()) { MusicSettingsSheet({}) }
            MusicGallery.Screen.Sources -> AppBackground(Modifier.fillMaxSize()) {
                // In the app the settings page has loaded the sources by the time this opens.
                val m = com.istvanmakary.homatic.ui.music.LocalMusic.current
                LaunchedEffect(Unit) { m.refreshPlayers() }
                MusicSourcesScreen(null)
            }
            MusicGallery.Screen.Grouping -> AppBackground(Modifier.fillMaxSize()) { MusicGroupingScreen(null) }
            is MusicGallery.Screen.NowPlaying -> AppBackground(Modifier.fillMaxSize()) { NowPlayingSheetContent(s.expanded, s.volumeExpanded) }
        }
    }
}
