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
            else -> MockBackend(
                states = v.states,
                registry = raw["registry"].array.orEmpty(),
                templates = raw["templates"].obj.orEmpty(),
                areas = raw["areas"].array.orEmpty(),
            )
        }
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
        raw["slow"].array?.let { l -> s.presetSlow(l.mapNotNull { it.string }.toSet()) }
        raw["toast"]?.let { t -> s.showToast(ActionError(t["title"].string ?: "", t["message"].string ?: "", autoDismiss = false)) }
        return s
    }

    companion object {
        fun load(file: File): List<Story> = parseJson(file.readText())["stories"].array.orEmpty().map { s ->
            Story(
                id = s["id"].string ?: "",
                group = s["group"].string ?: "",
                title = s["title"].string ?: "",
                config = s["config"] ?: kotlinx.serialization.json.JsonNull,
                variants = s["variants"].array.orEmpty().map { v ->
                    Variant(v["name"].string ?: "", v["shot"].string ?: "", v["states"].obj.orEmpty())
                },
                widths = s["widths"].array.orEmpty().mapNotNull { it.double }.ifEmpty { listOf(390.0) },
                kind = s["kind"] ?: kotlinx.serialization.json.JsonObject(emptyMap()),
                raw = s,
            )
        }
    }
}
