package com.istvanmakary.homatic.plugins.install

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities
import com.istvanmakary.homatic.plugins.capabilities.PluginManifest
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.registry.RegistryChannel
import com.istvanmakary.homatic.plugins.registry.RegistryEntry
import kotlinx.serialization.json.JsonObject
import java.time.Instant

/** Where a plugin root is mounted: a dashboard card, an `entities` card row, or a tile feature. */
enum class PluginMount { card, row, feature }

/** An installed plugin version on one HA server, with what the user consented to. */
data class InstalledPlugin(
    val id: String,
    val version: SemVer,
    val name: String,
    val description: String,
    val author: String,
    val license: String,
    val source: String,
    val catalog: String?,
    val cardTypes: List<String>,
    val rowTypes: List<String> = emptyList(),
    val featureTypes: List<String> = emptyList(),
    /** Exactly the permissions shown at consent (= signed index entry = manifest in the artifact). */
    val granted: JSON,
    /** Integration profile → its version at consent; a newer app profile version asks again. */
    val profileVersions: Map<String, Int>,
    /** sha256 of plugin.bundle.js, checked every time a context loads it. */
    val bundleSHA256: String,
    val enabled: Boolean = true,
    val channel: RegistryChannel,
    val installedAt: Instant,
    /** Set when the registry revoked this version (the card shows it; the plugin never runs). */
    val revokedReason: String? = null,
) {
    val key: String get() = "$id@$version"

    /** Card, row and feature types this plugin renders (all mount through the same root). */
    fun renders(type: String, mount: PluginMount): Boolean = when (mount) {
        PluginMount.card -> type in cardTypes
        PluginMount.row -> type in rowTypes
        PluginMount.feature -> type in featureTypes
    }

    val json: JSON
        get() {
            val o = linkedMapOf<String, Any?>(
                "id" to id, "version" to version.toString(), "name" to name, "description" to description, "author" to author,
                "license" to license, "source" to source, "cardTypes" to cardTypes, "granted" to granted,
                "rowTypes" to rowTypes, "featureTypes" to featureTypes, "profileVersions" to profileVersions,
                "bundleSHA256" to bundleSHA256, "enabled" to enabled, "channel" to channel.name,
                "installedAt" to installedAt.epochSecond,
            )
            catalog?.let { o["catalog"] = it }
            revokedReason?.let { o["revokedReason"] = it }
            return com.istvanmakary.homatic.core.json(o)
        }

    companion object {
        /** A fresh install of the signed index `entry`; every integration profile the app has is granted at its current version. */
        fun fromEntry(entry: RegistryEntry, bundleSHA256: String, channel: RegistryChannel, now: Instant = Instant.now()) = InstalledPlugin(
            id = entry.id, version = entry.version, name = entry.name, description = entry.description, author = entry.author,
            license = entry.license, source = entry.source, catalog = entry.catalog, cardTypes = entry.cardTypes, rowTypes = entry.rowTypes,
            featureTypes = entry.featureTypes, granted = entry.permissions,
            profileVersions = PluginPermissions.integrations(entry.permissions).mapNotNull { n -> IntegrationProfiles.profile(n)?.let { n to it.version } }.toMap(),
            bundleSHA256 = bundleSHA256, enabled = true, channel = channel, installedAt = now,
        )

        /** Tests: an unsigned plugin straight from its manifest, with every integration profile granted. */
        fun fromManifest(m: PluginManifest, bundleSHA256: String, channel: RegistryChannel) = InstalledPlugin(
            id = m.id, version = SemVer(m.version)!!, name = m.name, description = m.description, author = m.author, license = m.license,
            source = m.source, catalog = null, cardTypes = m.cardTypes, rowTypes = m.rowTypes, featureTypes = m.featureTypes,
            granted = m.permissions, profileVersions = m.integrations.mapNotNull { n -> IntegrationProfiles.profile(n)?.let { n to it.version } }.toMap(),
            bundleSHA256 = bundleSHA256, enabled = true, channel = channel, installedAt = Instant.now(),
        )

        fun fromJson(j: JSON): InstalledPlugin? {
            val id = j["id"].string ?: return null
            val v = j["version"].string?.let { SemVer(it) } ?: return null
            val sha = j["bundleSHA256"].string ?: return null
            val ch = j["channel"].string?.let { c -> RegistryChannel.entries.firstOrNull { it.name == c } } ?: return null
            return InstalledPlugin(
                id = id, version = v, name = j["name"].string ?: id, description = j["description"].string ?: "", author = j["author"].string ?: "",
                license = j["license"].string ?: "", source = j["source"].string ?: "", catalog = j["catalog"].string,
                cardTypes = j["cardTypes"].array.orEmpty().mapNotNull { it.string },
                rowTypes = j["rowTypes"].array.orEmpty().mapNotNull { it.string },
                featureTypes = j["featureTypes"].array.orEmpty().mapNotNull { it.string },
                granted = j["granted"] ?: JsonObject(emptyMap()),
                profileVersions = j["profileVersions"].obj.orEmpty().mapNotNull { (k, x) -> x.int?.let { k to it } }.toMap(),
                bundleSHA256 = sha, enabled = j["enabled"].bool ?: true, channel = ch,
                installedAt = Instant.ofEpochSecond((j["installedAt"].double ?: 0.0).toLong()), revokedReason = j["revokedReason"].string,
            )
        }
    }
}

/** Permissions as comparable, plain-language items (consent, Settings, update decisions). */
object PluginPermissions {
    sealed interface Item {
        data class EntitiesFromConfig(val keys: List<String>) : Item
        data class Entity(val id: String) : Item
        data class SensitiveDomain(val domain: String) : Item
        data class Service(val name: String) : Item
        data class ServicesFromConfig(val key: String) : Item
        data class Storage(val bytes: Int) : Item
        data class Integration(val name: String) : Item
        data class Network(val host: String) : Item
        /** `permissions.history`. */
        data object History : Item
        /** `permissions.templates`. */
        data object Templates : Item
        /** `permissions.weatherRadar`. */
        data object WeatherRadar : Item
        /** `entities.domains`: domain, optional device class. */
        data class Domain(val domain: String, val deviceClass: String?) : Item
        /** `entities.prefixes` (SDK 0.2.3): config keys and the domains they grant. */
        data class Prefixes(val keys: List<String>, val domains: List<String>) : Item
        /** `entities.devices` (SDK 0.2.4): config keys and the domains they grant. */
        data class Devices(val keys: List<String>, val domains: List<String>) : Item
    }

    fun integrations(p: JSON): List<String> = p["integrations"].array.orEmpty().mapNotNull { it.string }

    fun items(p: JSON): List<Item> {
        val out = ArrayList<Item>()
        val e = p["entities"]
        if (e["fromConfig"].bool == true) out += Item.EntitiesFromConfig(PluginCapabilities.configKeys(p))
        out += e["extra"].array.orEmpty().mapNotNull { it.string }.map(Item::Entity)
        out += e["sensitiveDomains"].array.orEmpty().mapNotNull { it.string }.map(Item::SensitiveDomain)
        out += PluginCapabilities.DomainGrant.parse(p).map { Item.Domain(it.domain, it.deviceClass) }
        PluginCapabilities.prefixSpec(p).let { (k, d) -> if (k.isNotEmpty() && d.isNotEmpty()) out += Item.Prefixes(k, d.sorted()) }
        PluginCapabilities.deviceSpec(p).let { (k, d) -> if (k.isNotEmpty() && d.isNotEmpty()) out += Item.Devices(k, d.sorted()) }
        if (p["history"].bool == true) out += Item.History
        if (p["templates"].bool == true) out += Item.Templates
        if (p["weatherRadar"].bool == true) out += Item.WeatherRadar
        out += p["services"].array.orEmpty().mapNotNull { it.string }.map(Item::Service)
        out += PluginCapabilities.serviceConfigKeys(p).map(Item::ServicesFromConfig)
        p["storage"].int?.takeIf { it > 0 }?.let { out += Item.Storage(it) }
        out += integrations(p).map(Item::Integration)
        out += p["network"]["domains"].array.orEmpty().mapNotNull { it["host"].string }.map(Item::Network)
        return out
    }

    /** `new` asks for nothing beyond `granted` (storage may shrink; profile versions must not have grown). */
    fun isSubset(new: JSON, granted: JSON, grantedProfiles: Map<String, Int>): Boolean {
        var g = items(granted).toSet()
        val maxStorage = g.filterIsInstance<Item.Storage>().lastOrNull()?.bytes ?: 0
        g = g.filter { it !is Item.Storage }.toSet()
        for (i in items(new)) {
            when (i) {
                is Item.Storage -> if (i.bytes > maxStorage) return false
                is Item.Integration -> {
                    val v = IntegrationProfiles.profile(i.name)?.version
                    if (i !in g || v == null || v > (grantedProfiles[i.name] ?: 0)) return false
                }
                else -> if (i !in g) return false
            }
        }
        return true
    }
}
