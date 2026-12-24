package com.istvanmakary.homatic.core.music

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.connectedStore
import com.istvanmakary.homatic.core.support.state
import com.istvanmakary.homatic.core.support.waitUntil
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private val noImage: (String?) -> String? = { it }

private fun item(uri: String, type: String = "track", name: String = "") = MAItem(uri = uri, type = type, name = name)

/** Port of `MusicTests.swift` `MAItemTests`. */
class MAItemTest {
    @Test fun mediaTypes() {
        assertTrue(MAMediaType.radio.resultKey == "radio" && MAMediaType.radio.apiPlural == "radios")
        assertTrue(MAMediaType.track.resultKey == "tracks" && MAMediaType.album.apiPlural == "albums")
        assertTrue(MAMediaType.album.expands && !MAMediaType.track.expands && !MAMediaType.radio.expands)
    }

    @Test fun providerNames() {
        assertEquals("Tidal", MAItem.providerName("tidal"))
        assertEquals("YouTube Music", MAItem.providerName("ytmusic"))
        assertEquals(tr("File"), MAItem.providerName("filesystem_smb"))
        assertEquals("Some New Thing", MAItem.providerName("some_new_thing"))
    }

    @Test fun fromMA() {
        val j = jsonOf(
            "uri" to "tidal://track/123", "media_type" to "track", "name" to "Dal", "version" to "Remastered",
            "artists" to listOf(jsonOf("name" to "A"), jsonOf("name" to "B")),
            "album" to jsonOf("name" to "Lemez", "image" to "https://img/x.jpg"),
            "favorite" to true, "duration" to 200,
            "provider_mappings" to listOf(
                jsonOf("provider_instance" to "tidal--1", "item_id" to "123", "audio_format" to jsonOf("content_type" to "flac", "sample_rate" to 44100, "bit_depth" to 16)),
                jsonOf("provider_instance" to "qobuz--1", "item_id" to "9", "audio_format" to jsonOf("content_type" to "flac", "sample_rate" to 96000, "bit_depth" to 24)),
                jsonOf("provider_instance" to "x--1", "item_id" to "7", "available" to false,
                    "audio_format" to jsonOf("content_type" to "flac", "sample_rate" to 192000, "bit_depth" to 24)),
            ),
        )
        val i = MAItem.fromMA(j, noImage)!!
        assertEquals("Dal (Remastered)", i.name)
        assertEquals("A, B · Lemez", i.subtitle)
        assertEquals("https://img/x.jpg", i.imageURL) // album's picture
        assertTrue(i.favorite && i.duration == 200.0 && i.canPlay && !i.canExpand)
        assertEquals("FLAC 24/96", i.quality?.label) // best available mapping
        assertEquals(3, i.mappings.size)
        assertEquals("tidal" to "123", i.ref)
        assertEquals(MAMediaType.track, i.mediaType)
        assertNull(MAItem.fromMA(jsonOf("name" to "x"), noImage))
    }

    @Test fun artistsToOpen() {
        val t = MAItem.fromMA(jsonOf("uri" to "tidal://track/1", "media_type" to "track", "name" to "Looped",
            "artists" to listOf(jsonOf("uri" to "tidal://artist/7", "media_type" to "artist", "name" to "Kiasmos"), jsonOf("name" to "No uri"))), noImage)!!
        assertEquals(listOf("tidal://artist/7"), t.artists.map { it.uri })
        assertTrue(t.artists.first().canExpand)
    }

    @Test fun foldersAndAlbums() {
        val folder = MAItem.fromMA(jsonOf("uri" to "tidal://folder/mixes", "media_type" to "folder", "name" to "Mixek", "path" to "tidal://recommendations/mixes"), noImage)!!
        assertTrue(folder.canExpand && !folder.canPlay && folder.path == "tidal://recommendations/mixes")
        val album = MAItem.fromMA(jsonOf("uri" to "spotify://album/1", "media_type" to "album", "name" to "L", "artists" to listOf(jsonOf("name" to "Előadó"))), noImage)!!
        assertTrue(album.subtitle == "Előadó" && album.canExpand)
        val playlist = MAItem.fromMA(jsonOf("uri" to "spotify://playlist/1", "media_type" to "playlist", "name" to "P", "owner" to "Bence"), noImage)!!
        assertEquals("Bence", playlist.subtitle)
    }

    @Test fun fromBrowse() {
        val t = MAItem.fromBrowse(jsonOf("media_content_id" to "library://track/5", "media_class" to "track", "title" to "Előadó - Cím",
            "thumbnail" to "https://t", "can_play" to true), noImage)!!
        assertTrue(t.name == "Cím" && t.subtitle == "Előadó" && t.canPlay && !t.canExpand)
        val d = MAItem.fromBrowse(jsonOf("media_content_id" to "x", "title" to "A - B"), noImage)!!
        assertTrue(d.type == "directory" && d.name == "A - B" && d.subtitle == null)
        assertNull(MAItem.fromBrowse(jsonOf("title" to "x"), noImage))
    }

    @Test fun imagePaths() {
        assertEquals("https://a", MAItem.imagePath(jsonOf("image" to "https://a")))
        assertEquals("https://b", MAItem.imagePath(jsonOf("image" to jsonOf("path" to "https://b", "remotely_accessible" to true))))
        assertNull(MAItem.imagePath(jsonOf("image" to jsonOf("path" to "/local/c", "remotely_accessible" to false))))
        assertEquals("t", MAItem.imagePath(jsonOf("metadata" to jsonOf("images" to listOf(jsonOf("type" to "fanart", "path" to "f"), jsonOf("type" to "thumb", "path" to "t"))))))
        assertEquals("f", MAItem.imagePath(jsonOf("metadata" to jsonOf("images" to listOf(jsonOf("type" to "fanart", "path" to "f"))))))
        assertNull(MAItem.imagePath(jsonOf()))
    }

    @Test fun refAndEquality() {
        val a = MAItem(uri = "library://album/3", type = "album", name = "X")
        assertEquals("library" to "3", a.ref)
        assertNull(item("nope").ref)
        assertEquals(a, MAItem(uri = "library://album/3", type = "album", name = "X", subtitle = "más"))
        assertNotEquals(a, MAItem(uri = "library://album/3", type = "album", name = "Y"))
    }
}

/** Port of `MAQualityTests`. */
class MAQualityTest {
    private fun q(c: String, rate: Int = 0, depth: Int = 0, br: Int = 0) =
        MAQuality.of(jsonOf("content_type" to c, "sample_rate" to rate, "bit_depth" to depth, "bit_rate" to br))!!

    @Test fun labels() {
        assertEquals("FLAC 24/96", q("flac", 96000, 24).label)
        assertEquals("FLAC 16/44.1", q("flac", 44100, 16).label)
        assertEquals("OGG 320", q("ogg", 44100, 0, 320).label)
        assertEquals("MP3", q("mp3").label)
        assertTrue(q("pcm_s16le", 48000, 16).isLossless)
    }

    @Test fun hiRes() {
        assertTrue(q("flac", 96000, 24).isHiRes)
        assertFalse(q("flac", 48000, 24).isHiRes)
        assertFalse(q("aac", 96000, 0, 256).isHiRes)
    }

    @Test fun ordering() {
        assertTrue(q("ogg", 44100, 0, 320) < q("flac", 44100, 16))
        assertTrue(q("flac", 44100, 16) < q("flac", 96000, 24))
        assertTrue(q("mp3", 0, 0, 128) < q("mp3", 0, 0, 320))
    }

    @Test fun invalid() {
        assertNull(MAQuality.of(null))
        assertNull(MAQuality.of(jsonOf("content_type" to "?")))
        assertNull(MAQuality.of(jsonOf("sample_rate" to 1)))
    }
}

/** `MusicModel` on an offline store; `preset` keeps it off the real music settings (iOS `MusicModelTests`). */
class MusicModelTest {
    private val grouping = 524_288

    private fun reg(vararg ids: String): List<JSON> = ids.map { jsonOf("ei" to it, "pl" to "music_assistant", "di" to "dev-$it") }

    private suspend fun store(states: Map<String, JSON>, ma: MockBackend.MusicAssistantMock? = null): Pair<HAStore, MockBackend> {
        val mock = MockBackend(states = states, registry = reg(*states.keys.filter { it.startsWith("media_player.") }.sorted().toTypedArray()))
        mock.musicAssistant = ma
        val s = connectedStore(mock)
        MusicModel.of(s).preset("", emptySet())
        return s to mock
    }

    private fun player(name: String, st: String = "idle", members: List<String> = emptyList(), grouping: Boolean = true): JSON {
        val a = mutableMapOf<String, Any?>("friendly_name" to name, "supported_features" to if (grouping) this.grouping else 0)
        if (members.isNotEmpty()) a["group_members"] = members
        return state(st, a)
    }

    private fun HAStore.e(id: String): Entity = entity(id).value
    private fun HAStore.m() = MusicModel.of(this)

    @Test fun groupsLeaderFirst() = runBlocking {
        val (s, _) = store(mapOf(
            "media_player.nappali" to player("Nappali", "playing", listOf("media_player.nappali", "media_player.konyha")),
            "media_player.konyha" to player("Konyha", "playing", listOf("media_player.nappali", "media_player.konyha")),
            "media_player.halo" to player("Háló"),
        ))
        val m = s.m()
        val nappali = s.e("media_player.nappali"); val konyha = s.e("media_player.konyha")
        assertEquals(nappali.id, m.leader(konyha).id)
        assertEquals(nappali.id, m.leader(nappali).id)
        assertEquals(listOf("media_player.nappali", "media_player.konyha"), m.groupMembers(nappali).map { it.id })
        assertEquals(listOf("media_player.konyha"), m.groupMembers(konyha).map { it.id }) // not a leader
        assertEquals("Nappali + Konyha", m.displayName(nappali))
        assertEquals("Háló", m.displayName(s.e("media_player.halo")))
        // members are not separate entries in the picker
        assertEquals(listOf("media_player.halo", "media_player.nappali"), m.players.map { it.id })
        assertEquals("media_player.nappali", m.player?.id) // the playing one
    }

    @Test fun membersListedOnTheLeaderOnly() = runBlocking {
        val (s, _) = store(mapOf(
            "media_player.a" to player("A", members = listOf("media_player.a", "media_player.b", "media_player.c")),
            "media_player.b" to player("B"), "media_player.c" to player("C"),
        ))
        assertEquals("media_player.a", s.m().leader(s.e("media_player.b")).id)
        assertEquals("A + 2", s.m().displayName(s.e("media_player.a")))
    }

    @Test fun unavailableMembersAreLeftOut() = runBlocking {
        val (s, _) = store(mapOf(
            "media_player.a" to player("A", members = listOf("media_player.a", "media_player.b")),
            "media_player.b" to player("B", "unavailable"),
        ))
        assertEquals("A", s.m().displayName(s.e("media_player.a")))
        assertEquals(listOf("media_player.a"), s.m().players.map { it.id })
    }

    @Test fun selectedPlayerWinsAndFollowsItsGroup() = runBlocking {
        val (s, _) = store(mapOf(
            "media_player.a" to player("A", "playing"),
            "media_player.b" to player("B", members = listOf("media_player.c", "media_player.b")),
            "media_player.c" to player("C", members = listOf("media_player.c", "media_player.b")),
        ))
        s.m().preset("media_player.b", emptySet())
        assertEquals("media_player.c", s.m().player?.id)
        s.m().preset("media_player.gone", emptySet())
        assertEquals("media_player.a", s.m().player?.id)
    }

    @Test fun groupingWithoutMAUsesTheHAFeature() = runBlocking {
        val (s, _) = store(mapOf("media_player.a" to player("A"), "media_player.b" to player("B"), "media_player.tv" to player("TV", grouping = false)))
        val m = s.m()
        val a = s.e("media_player.a"); val b = s.e("media_player.b"); val tv = s.e("media_player.tv")
        assertTrue(m.supportsGrouping(a) && !m.supportsGrouping(tv))
        assertTrue(m.canGroup(a, b))
        assertFalse(m.canGroup(a, a))
        assertFalse(m.canGroup(a, tv))
        assertEquals(listOf("media_player.a", "media_player.b"), m.groupableSpeakers.map { it.id })
    }

    @Test fun groupingWithMAFollowsCanGroupWith() = runBlocking {
        val ma = MockBackend.MusicAssistantMock(
            players = listOf(
                jsonOf("player_id" to "p-a", "provider" to "sonos", "can_group_with" to listOf("p-b")),
                jsonOf("player_id" to "p-b", "provider" to "sonos", "can_group_with" to listOf("p-a")),
                jsonOf("player_id" to "p-c", "provider" to "cast", "can_group_with" to emptyList<String>()),
                jsonOf("player_id" to "p-g", "provider" to "ugp", "type" to "group"),
            ),
            entityPlayerIDs = mapOf("media_player.a" to "p-a", "media_player.b" to "p-b", "media_player.c" to "p-c", "media_player.g" to "p-g"),
        )
        val (s, _) = store(mapOf("media_player.a" to player("A"), "media_player.b" to player("B"), "media_player.c" to player("C"),
            "media_player.g" to player("Csoport")), ma)
        s.m().refreshPlayers()
        val m = s.m()
        assertTrue(m.canGroup(s.e("media_player.a"), s.e("media_player.b")))
        assertFalse(m.canGroup(s.e("media_player.a"), s.e("media_player.c")))
        assertFalse(m.canGroup(s.e("media_player.c"), s.e("media_player.a")))
        // group players are no speakers
        assertEquals(listOf("media_player.a", "media_player.b", "media_player.c"), m.speakers.map { it.id })
    }

    @Test fun hiddenMAPlayers() = runBlocking {
        val ma = MockBackend.MusicAssistantMock(
            players = listOf(
                jsonOf("player_id" to "p-a"),
                jsonOf("player_id" to "p-b", "hide_player_in_ui" to listOf("always")),
                jsonOf("player_id" to "p-c", "enabled" to false),
                jsonOf("player_id" to "p-d", "hide_player_in_ui" to listOf("when_group_active"), "active_group" to "p-g"),
            ),
            entityPlayerIDs = mapOf("media_player.a" to "p-a", "media_player.b" to "p-b", "media_player.c" to "p-c", "media_player.d" to "p-d"),
        )
        val (s, _) = store(mapOf("media_player.a" to player("A"), "media_player.b" to player("B"), "media_player.c" to player("C"),
            "media_player.d" to player("D"), "media_player.x" to player("Not MA")), ma)
        s.m().refreshPlayers()
        assertEquals(listOf("media_player.a"), s.m().players.map { it.id })
    }

    @Test fun joinAndUnjoin() = runBlocking {
        val (s, mock) = store(mapOf("media_player.a" to player("A"), "media_player.b" to player("B")))
        s.m().join(s.e("media_player.b"), s.e("media_player.a"))
        assertTrue(waitUntil { s.m().leader(s.e("media_player.b")).id == "media_player.a" })
        assertEquals("media_player.join media_player.a group_members=media_player.b", mock.calls.first())
        s.m().unjoin(s.e("media_player.b"))
        assertTrue(waitUntil { s.m().leader(s.e("media_player.b")).id == "media_player.b" })
        assertEquals("media_player.unjoin media_player.b", mock.calls.last())
    }

    @Test fun playSendsPlayMedia() = runBlocking {
        val (s, mock) = store(mapOf("media_player.a" to player("A", "playing")))
        s.m().play(item("tidal://track/1", name = "T"), enqueue = MAEnqueue.next, radio = true, shuffle = false, startItem = "x")
        assertTrue(waitUntil { mock.calls.isNotEmpty() })
        assertEquals(listOf("music_assistant.play_media media_player.a enqueue=next media_id=tidal://track/1 media_type=track radio_mode=true shuffle=false start_item=x"), mock.calls)
    }

    @Test fun playWithoutPlayerDoesNothing() = runBlocking {
        val (s, mock) = store(emptyMap())
        s.m().play(item("x://track/1"))
        s.m().control("media_pause")
        kotlinx.coroutines.delay(100)
        assertTrue(mock.calls.isEmpty())
        assertNull(s.m().player)
    }

    @Test fun libraryItemPlaysFromAShownSource() = runBlocking {
        val (s, mock) = store(mapOf("media_player.a" to player("A")), MockBackend.MusicAssistantMock(providers = listOf(
            jsonOf("type" to "music", "instance_id" to "spotify--bence", "domain" to "spotify", "name" to "Bence Spotify"),
            jsonOf("type" to "music", "instance_id" to "spotify--anna", "domain" to "spotify", "name" to "Anna Spotify"))))
        s.m().refreshPlayers()
        s.m().preset("", setOf("spotify--bence"))
        val album = MAItem(uri = "library://album/5", type = "album", name = "A", mappings = listOf("spotify--bence" to "i1", "spotify--anna" to "l1"))
        s.m().play(album)
        assertTrue(waitUntil { mock.calls.isNotEmpty() })
        assertTrue(mock.calls.first().contains("media_id=spotify--anna://album/l1"))
    }

    @Test fun sources() = runBlocking {
        val (s, _) = store(emptyMap(), MockBackend.MusicAssistantMock(providers = listOf(
            jsonOf("type" to "music", "instance_id" to "spotify--bence", "domain" to "spotify", "name" to "Bence Spotify"),
            jsonOf("type" to "music", "instance_id" to "spotify--anna", "domain" to "spotify", "name" to ""),
            jsonOf("type" to "music", "instance_id" to "tidal--x", "domain" to "tidal", "name" to "Tidal"),
            jsonOf("type" to "player", "instance_id" to "sonos--1", "domain" to "sonos", "name" to "Sonos"))))
        s.m().refreshPlayers()
        val m = s.m()
        assertEquals(listOf("spotify--bence", "spotify--anna", "tidal--x"), m.providers.value.map { it.id })
        assertEquals("Bence Spotify", m.providerName("spotify--bence"))
        assertEquals("Spotify", m.providerName("spotify--anna")) // no name in MA: the domain's
        assertEquals("Deezer", m.providerName("deezer--q"))
        val lib = MAItem(uri = "library://track/1", type = "track", name = "", mappings = listOf("spotify--bence" to "1", "tidal--x" to "2", "spotify--bence" to "3"))
        assertEquals("${tr("Library")} · Bence Spotify · Tidal", m.sourceLabel(lib))
        assertEquals("Tidal", m.sourceLabel(item("tidal--x://track/1")))
        assertNull(m.sourceLabel(item("plain")))

        assertTrue(m.isShown("spotify--bence"))
        m.preset("", setOf("spotify--bence"))
        assertFalse(m.isShown("spotify--bence"))
        assertTrue(m.isShown("spotify")) // another instance of the domain is on
        m.preset("", setOf("spotify--bence", "spotify--anna"))
        assertFalse(m.isShown("spotify"))
        assertTrue(m.isShown("unknown_domain"))
    }

    @Test fun libraryAsksMAOnlyForShownSources() = runBlocking {
        fun album(id: String, p: String) = jsonOf("uri" to "library://album/$id", "media_type" to "album", "name" to id,
            "provider_mappings" to listOf(jsonOf("provider_instance" to p, "item_id" to "1")))
        val (s, _) = store(emptyMap(), MockBackend.MusicAssistantMock(
            providers = listOf(jsonOf("type" to "music", "instance_id" to "a--1", "domain" to "a"), jsonOf("type" to "music", "instance_id" to "b--1", "domain" to "b")),
            library = mapOf("albums" to listOf(album("x", "a--1"), album("y", "b--1")))))
        assertEquals(listOf("x", "y"), s.m().library(MAMediaType.album).map { it.name })
        s.m().preset("", setOf("a--1"))
        assertEquals(listOf("y"), s.m().library(MAMediaType.album).map { it.name })
    }

    @Test fun imageURLs() = runBlocking {
        val (s, _) = store(emptyMap())
        assertEquals("https://x/y.jpg", s.m().image("https://x/y.jpg"))
        assertTrue(s.m().image(null) == null && s.m().image("") == null && s.m().image("relative") == null)
        assertNotNull(s.m().image("/api/media_player_proxy/x")) // via the connection (offline: placeholder)
    }

    @Test fun recentSearches() = runBlocking {
        val (s, _) = store(emptyMap())
        val m = s.m()
        m.clearRecentSearches()
        m.rememberSearch("  Queen ")
        m.rememberSearch("abba")
        m.rememberSearch("QUEEN")
        m.rememberSearch("   ")
        assertEquals(listOf("QUEEN", "abba"), m.recentSearches.value)
        for (i in 0 until 12) m.rememberSearch("q$i")
        assertTrue(m.recentSearches.value.size == 10 && m.recentSearches.value.first() == "q11")
    }

    @Test fun currentTrackByUriMappingOrTitle() = runBlocking {
        val playing = state("playing", mapOf("friendly_name" to "A", "media_content_id" to "tidal--b://track/lucky", "media_title" to "Get Lucky",
            "media_artist" to "Daft Punk/Pharrell"))
        val (s, _) = store(mapOf("media_player.a" to playing))
        val m = s.m()
        val byUri = MAItem(uri = "tidal--b://track/lucky", type = "track", name = "x")
        assertEquals(CurrentTrack(byUri.id, true, "tidal"), m.current(listOf(item("library://track/9", name = "n"), byUri)))
        val byMapping = MAItem(uri = "library://track/1", type = "track", name = "y", mappings = listOf("tidal--b" to "lucky"))
        assertEquals(byMapping.id, m.current(listOf(byMapping))?.id)
        val byTitle = MAItem(uri = "library://track/2", type = "track", name = "get lucky", subtitle = "Daft Punk · RAM")
        assertEquals(byTitle.id, m.current(listOf(byTitle))?.id)
        assertNull(m.current(listOf(item("library://track/3", name = "Other"))))
    }
}

/** Port of `SeekBarTests` / `MusicPendingTests` (the model's side of them). */
class MusicPendingTest {
    @Test fun keysPerPlayerAndService() {
        assertEquals("music:media_play_pause:media_player.a", MusicModel.pendingKey("media_play_pause", "media_player.a"))
        assertEquals(MusicModel.pendingKey("volume_set", "media_player.a"), MusicModel.pendingKey("volume_mute", "media_player.a"))
        assertNotEquals(MusicModel.pendingKey("media_seek", "media_player.a"), MusicModel.pendingKey("media_seek", "media_player.b"))
    }

    @Test fun slowControlSpinsUntilItEnds() = runBlocking {
        val mock = MockBackend(states = mapOf("media_player.a" to state("playing", mapOf("friendly_name" to "A"))))
        mock.serviceBehavior = MockBackend.ServiceBehavior.Delay(1000)
        val store = connectedStore(mock)
        val key = MusicModel.pendingKey("media_play_pause", "media_player.a")
        MusicModel.of(store).control("media_play_pause", on = "media_player.a")
        assertFalse(store.slow.value.contains(key)) // under 300 ms
        assertTrue(waitUntil { store.slow.value.contains(key) })
        assertTrue(MusicModel.of(store).pending(store.slow.value))
        assertTrue(waitUntil { store.slow.value.isEmpty() })
        assertNull(store.toast.value)
    }
}

class MediaClockTest {
    @Test fun positionRunsWhilePlayingAndClampsToTheTrack() {
        fun e(st: String, pos: Double, at: String?, dur: Double = 369.0) = Entity("media_player.a", st,
            listOfNotNull("media_position" to json(pos), "media_duration" to json(dur), at?.let { "media_position_updated_at" to json(it) }).toMap(), exists = true)
        val t0 = java.time.Instant.parse("2026-12-01T09:41:00Z").toEpochMilli()
        assertEquals(84.0, MediaClock.position(e("paused", 84.0, "2026-12-01T09:40:00+00:00"), t0))
        assertEquals(94.0, MediaClock.position(e("playing", 84.0, "2026-12-01T09:40:50.000000+00:00"), t0)!!, 1e-9)
        assertEquals(369.0, MediaClock.position(e("playing", 360.0, "2026-12-01T09:40:00Z"), t0))
        assertNull(MediaClock.position(Entity("media_player.a", "playing", emptyMap(), exists = true), t0))
        assertEquals("1:05", MediaClock.format(65.0))
        assertEquals("1:01:05", MediaClock.format(3665.0))
        assertEquals("0:00", MediaClock.format(-3.0))
    }

    @Test fun seekClampsToTheTrack() {
        assertEquals(84.0, MediaClock.clamp(84.0, 369.0))
        assertEquals(369.0, MediaClock.clamp(400.0, 369.0))
        assertEquals(0.0, MediaClock.clamp(-3.0, 369.0))
        assertTrue(MediaClock.clamp(Double.NaN, 369.0) == 0.0 && MediaClock.clamp(Double.POSITIVE_INFINITY, 369.0) == 0.0)
    }

    @Test fun naturalNameOrder() {
        assertTrue(MusicModel.standardCompare("Szoba 2", "Szoba 10") < 0)
        assertTrue(MusicModel.standardCompare("Háló", "Nappali") < 0)
        assertTrue(MusicModel.standardCompare("abba", "Queen") < 0)
    }
}
