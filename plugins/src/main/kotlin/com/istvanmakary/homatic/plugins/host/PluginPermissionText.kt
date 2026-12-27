package com.istvanmakary.homatic.plugins.host

import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities
import com.istvanmakary.homatic.plugins.install.PluginPermissions
import com.istvanmakary.homatic.plugins.install.PluginPermissions.Item

/**
 * One plain-language permission line for consent and Settings. `kind` picks the icon in the UI (iOS: SF Symbols
 * eye / exclamationmark.shield / hand.tap / internaldrive / point.3.connected.trianglepath.dotted / curlybraces /
 * cloud.rain / questionmark.circle).
 */
data class PermissionLine(
    val kind: Kind,
    val title: String,
    val detail: String?,
    /** New compared with the installed version (re-consent). */
    val isNew: Boolean = false,
) {
    enum class Kind { entities, sensitive, service, storage, integration, templates, weatherRadar, other }

    val id: String get() = "$kind|$title|${detail ?: ""}"
}

/** Plain-language permission lines for consent and Settings. All plugin-provided text is sanitized; entity names come from the user's own HA. */
object PluginPermissionText {
    /** `cards`: this plugin's card configs (entity names are resolved from them, as the card would see them). */
    fun lines(permissions: JSON, cards: List<JSON>, store: HAStore, previous: JSON? = null): List<PermissionLine> {
        val out = ArrayList<PermissionLine>()
        val readable = LinkedHashSet<String>()
        val sensitive = LinkedHashSet<String>()
        for (c in cards) {
            val caps = PluginCapabilities("", permissions, c, { store.entity(it).value.deviceClass })
            readable += caps.entities - caps.sensitive
            sensitive += caps.sensitive
        }
        val items = PluginPermissions.items(permissions)
        val old = previous?.let { PluginPermissions.items(it) }.orEmpty().toSet()
        fun isNew(i: Item) = previous != null && i !in old
        fun names(ids: Set<String>) = ids.sorted().joinToString(", ") { store.existingEntity(it)?.name ?: it }
        if (items.any { it is Item.EntitiesFromConfig } || readable.isNotEmpty()) {
            out += PermissionLine(PermissionLine.Kind.entities, tr("See the entities named in the card"), if (readable.isEmpty()) null else names(readable))
        }
        if (sensitive.isNotEmpty()) out += PermissionLine(PermissionLine.Kind.sensitive, tr("See sensitive entities"), names(sensitive))
        for (i in items) {
            when {
                i is Item.Service -> out += PermissionLine(PermissionLine.Kind.service, tr("Control: %@", serviceTitle(i.name)), i.name, isNew(i))
                i is Item.ServicesFromConfig -> out += PermissionLine(PermissionLine.Kind.service, tr("Run the actions set in the card's “%@” option", i.key), null, isNew(i))
                i is Item.Storage -> out += PermissionLine(PermissionLine.Kind.storage, tr("Keep up to %lld KB of its own data on this phone", maxOf(1, i.bytes / 1024)), null, isNew(i))
                i is Item.Integration -> {
                    val text = IntegrationProfiles.profile(i.name)?.consent ?: tr("Not available in this version of the app")
                    out += PermissionLine(PermissionLine.Kind.integration, tr("Integration: %@", i.name), text, isNew(i))
                }
                i is Item.Entity && i.id !in readable && i.id !in sensitive ->
                    out += PermissionLine(PermissionLine.Kind.entities, tr("Always see %@", store.existingEntity(i.id)?.name ?: i.id), i.id, isNew(i))
                i is Item.History -> out += PermissionLine(PermissionLine.Kind.entities, tr("See past values of these entities"), tr("History, statistics and logbook"), isNew(i))
                // HA renders them with the user's access: a template may show any entity named in it.
                i is Item.Templates -> out += PermissionLine(PermissionLine.Kind.templates, tr("Render Home Assistant templates written in this card's configuration"),
                    tr("A template can show any entity you name in it"), isNew(i))
                // The app loads the tiles; RainViewer sees the map area, the plugin sees nothing.
                i is Item.WeatherRadar -> out += PermissionLine(PermissionLine.Kind.weatherRadar, tr("Show a weather radar map"),
                    tr("The app loads radar images from RainViewer for the area shown"), isNew(i))
                i is Item.Domain -> {
                    val what = i.deviceClass?.let { "${i.domain} ($it)" } ?: i.domain
                    out += PermissionLine(PermissionLine.Kind.entities, tr("See every %@ entity", what), domainExamples(i.domain, i.deviceClass, store), isNew(i))
                }
                i is Item.Prefixes -> {
                    // What the prefixes in this plugin's cards cover right now.
                    val stems = cards.flatMap { PluginCapabilities("", permissions, it).prefixGrants }.map { it.substringAfter('.') }.toSortedSet()
                    val detail = if (stems.isEmpty()) i.domains.joinToString(", ") else "${stems.joinToString(", ")} (${i.domains.joinToString(", ")})"
                    out += PermissionLine(PermissionLine.Kind.entities, tr("See the entities whose id starts with the prefix set in the card"), detail, isNew(i))
                }
                i is Item.Devices -> {
                    val registry = store.registry
                    val ids = cards.flatMap { c ->
                        val caps = PluginCapabilities("", permissions, c, { store.entity(it).value.deviceClass }, store.entityIDs.value) { registry[it]?.deviceID }
                        registry.filter { (id, r) -> r.deviceID?.let { it in caps.grantedDevices } == true && caps.canRead(id) }.keys
                    }.toSet()
                    out += PermissionLine(PermissionLine.Kind.entities, tr("See the entities of the device set in the card"), deviceExamples(ids, i.domains, store), isNew(i))
                }
                i is Item.SensitiveDomain && i.domain == "calendar" && sensitive.isEmpty() ->
                    out += PermissionLine(PermissionLine.Kind.sensitive, tr("See the events of calendars named in the card"), null, isNew(i))
                i is Item.Network -> out += PermissionLine(PermissionLine.Kind.other, tr("Connect to %@", i.host), null, isNew(i))
            }
        }
        return out
    }

    /** A few names of the entities a domain grant covers right now (consent shows what "every battery sensor" means). */
    fun domainExamples(domain: String, deviceClass: String?, store: HAStore): String? {
        val grant = PluginCapabilities.DomainGrant(domain, deviceClass)
        val ids = store.entityIDs.value.filter { grant.matches(it, store.entity(it).value.deviceClass) }.sorted()
        if (ids.isEmpty()) return null
        val names = ids.take(5).joinToString(", ") { store.existingEntity(it)?.name ?: it }
        return if (ids.size > 5) tr("%@ and %lld more", names, ids.size - 5) else names
    }

    /** A few entity names of a device grant, or its domains when no card names a device yet. */
    fun deviceExamples(ids: Set<String>, domains: List<String>, store: HAStore): String {
        if (ids.isEmpty()) return domains.joinToString(", ")
        val sorted = ids.sorted()
        val names = sorted.take(5).joinToString(", ") { store.existingEntity(it)?.name ?: it }
        return if (sorted.size > 5) tr("%@ and %lld more", names, sorted.size - 5) else names
    }

    /** "light.turn_off" → "Turn off (light)". */
    fun serviceTitle(s: String): String {
        val parts = s.split('.', limit = 2)
        if (parts.size != 2) return s
        val verb = parts[1].replace('_', ' ')
        return "${verb.take(1).uppercase()}${verb.drop(1)} (${parts[0]})"
    }
}
