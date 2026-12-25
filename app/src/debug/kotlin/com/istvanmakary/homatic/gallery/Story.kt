package com.istvanmakary.homatic.gallery

import com.istvanmakary.homatic.core.ActionError
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.long
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.mock.MockImages
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File

/**
 * One gallery case, exported from the iOS catalog (`fixtures/stories.json`, HANativeTests/StoriesExportTests.swift):
 * same ids, same inputs. Card / view / more-info / strategy kinds render from these inputs; screen kinds (music,
 * profile, onboarding, widgets, plugins) are built natively by id.
 */
data class Story(
    val id: String,
    val group: String,
    val title: String,
    val config: JSON,
    val variants: List<Variant>,
    val widths: List<Double>,
    val kind: JSON,
    val raw: JSON,
) {
    data class Variant(val name: String, val shot: String, val states: Map<String, JSON>)

    val kindType: String get() = kind["type"].string ?: "card"

    /** Offline backend for one variant (the iOS `Story.mock`). */
    fun mock(v: Variant): MockBackend {
        val m = when (kindType) {
            "view" -> MockBackend.fromFixture(MockBackend.loadFixture(kind["fixture"].string ?: "demo"))
            "music" -> MockBackend(states = v.states, registry = MusicGallery.registry).also { it.musicAssistant = MusicGallery.api }
            else -> MockBackend(
                states = v.states,
                registry = raw["registry"].array.orEmpty(),
                templates = raw["templates"].obj.orEmpty(),
                areas = raw["areas"].array.orEmpty(),
            )
        }
        // Community plugins: the signed fixture registry this story's mock serves (`fixtures/plugins/registry/<registry>`).
        if (kindType == "plugin") m.pluginRegistry = MockBackend.pluginRegistry(kind["registry"].string ?: "v1")
        m.serviceBehavior = when (raw["serviceBehavior"]["type"].string) {
            "delay" -> MockBackend.ServiceBehavior.Delay(raw["serviceBehavior"]["ms"].long ?: 0)
            "timeout" -> MockBackend.ServiceBehavior.Timeout
            "serverError" -> MockBackend.ServiceBehavior.ServerError(raw["serviceBehavior"]["message"].string ?: "")
            else -> MockBackend.ServiceBehavior.Instant
        }
        m.liveCameras = raw["liveCameras"].array.orEmpty().mapNotNull { it.string }.toSet()
        return m
    }

    /** Offline store on `mock`, connected, with the preset pending / snackbar state. */
    suspend fun store(mock: MockBackend): HAStore {
        val c = HAConnection(Credentials(localURL = "http://mock.local".toHttpUrl(), auth = Credentials.Auth.LongLived("mock")))
        c.mock = mock
        val s = HAStore(c)
        s.start()
        withTimeout(10_000) { s.epoch.first { it > 0 } }
        MusicGallery.preset(id)?.let { com.istvanmakary.homatic.core.music.MusicModel.of(s).preset(it.selected, it.hidden) }
        raw["slow"].array?.let { l -> s.presetSlow(l.mapNotNull { it.string }.toSet()) }
        raw["toast"]?.let { t -> s.showToast(ActionError(t["title"].string ?: "", t["message"].string ?: "", autoDismiss = false)) }
        return s
    }

    companion object {
        /** iOS exports its mock pictures as simulator `file://…/mock-*.png` paths: point them at this side's [MockImages]. */
        fun localPictures(j: JSON): JSON = when (j) {
            is kotlinx.serialization.json.JsonObject -> kotlinx.serialization.json.JsonObject(j.mapValues { localPictures(it.value) })
            is kotlinx.serialization.json.JsonArray -> kotlinx.serialization.json.JsonArray(j.map(::localPictures))
            is kotlinx.serialization.json.JsonPrimitive -> {
                val s = if (j.isString) j.content else null
                when {
                    s == null || !s.startsWith("file://") -> j
                    s.endsWith("/mock-picture.png") -> kotlinx.serialization.json.JsonPrimitive(MockImages.placeholder)
                    s.endsWith("/mock-landscape-v1.png") -> kotlinx.serialization.json.JsonPrimitive(MockImages.landscape)
                    s.endsWith("/mock-floorplan-v1.png") -> kotlinx.serialization.json.JsonPrimitive(MockImages.floorPlan)
                    else -> j
                }
            }
        }

        fun load(file: File): List<Story> = parseJson(file.readText())["stories"].array.orEmpty().map { s ->
            Story(
                id = s["id"].string ?: "",
                group = s["group"].string ?: "",
                title = s["title"].string ?: "",
                config = s["config"] ?: kotlinx.serialization.json.JsonNull,
                variants = s["variants"].array.orEmpty().map { v ->
                    Variant(v["name"].string ?: "", v["shot"].string ?: "", v["states"].obj.orEmpty().mapValues { localPictures(it.value) })
                },
                widths = s["widths"].array.orEmpty().mapNotNull { it.double }.ifEmpty { listOf(390.0) },
                kind = s["kind"] ?: kotlinx.serialization.json.JsonObject(emptyMap()),
                raw = s,
            )
        }
    }
}
