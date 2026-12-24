package com.istvanmakary.homatic.plugins.capabilities

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.render.PrimitiveSchema
import com.istvanmakary.homatic.plugins.runtime.PluginError
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What one card root may touch. Default deny: an entity is readable only when the card's config names it at a
 * manifest-declared key (or the manifest lists it in `extra`); a service only when the manifest lists it (or,
 * with `servicesFromConfig`, the config names it and it isn't on the never-granted list), and only with targets
 * that are readable entities.
 *
 * Config drift: when the user edits a card's config, access follows the new config (the user wrote it).
 */
class PluginCapabilities(
    val pluginID: String,
    p: JSON,
    config: JSON,
    deviceClass: (String) -> String? = { null },
    allEntities: Collection<String> = emptyList(),
) {
    /** A service call that passed [checkService]. */
    class ServiceCall(val domain: String, val service: String, val data: Map<String, JSON>)

    var entities: Set<String> private set
    var services: Set<String> private set
    /** Readable entities in sensitive domains (consent calls them out separately). */
    var sensitive: Set<String> private set
    val integrations: List<String>
    /** `permissions.history`: recorded history, statistics and logbook of readable entities. */
    val history: Boolean
    /** `permissions.templates`: HA templates written in the card config (`useTemplate`). */
    val templates: Boolean
    /** `permissions.weatherRadar`: the app draws `RadarMap` (RainViewer tiles for the area shown). */
    val weatherRadar: Boolean
    /** `entities.domains`: every (non-sensitive) entity of these domains / device classes is readable. */
    val domainGrants: List<DomainGrant>
    /** The manifest's own service list (before filtering): `useAction` toggles accept `homeassistant.toggle` there. */
    val manifestServices: List<String>
    /** `entities.sensitiveDomains` of the manifest. */
    val allowedSensitiveDomains: Set<String>
    /**
     * Granted by integration responses (`IntegrationProfile.Grants`), not by the config: readable and targetable
     * like `entities`, but not part of consent. Reset with the config.
     */
    var derivedEntities: Set<String> = emptySet(); private set
    /** profile → ids its responses granted. */
    var grantedIDs: Map<String, Set<String>> = emptyMap(); private set

    /** Everything the card may read: config entities plus derived ones. */
    val readable: Set<String> get() = entities + derivedEntities

    constructor(manifest: PluginManifest, config: JSON, deviceClass: (String) -> String? = { null }, allEntities: Collection<String> = emptyList()) :
        this(manifest.id, manifest.permissions, config, deviceClass, allEntities)

    data class DomainGrant(val domain: String, val deviceClass: String?) {
        fun matches(id: String, deviceClass: String?): Boolean = domain(id) == domain && (this.deviceClass == null || this.deviceClass == deviceClass)

        companion object {
            private val DOMAIN = Regex("^[a-z_]{2,32}$")
            private val CLASS = Regex("^[a-z_]{2,40}$")

            /** `entities.domains` of a manifest; sensitive domains (and malformed entries) are never granted this way. */
            fun parse(p: JSON): List<DomainGrant> = p["entities"]["domains"].array.orEmpty().take(8).mapNotNull { g ->
                val d = g["domain"].string ?: return@mapNotNull null
                if (!DOMAIN.matches(d) || d in sensitiveDomains) return@mapNotNull null
                if (d == "cover" && g["deviceClass"].string?.let { it !in sensitiveCoverClasses } != true) return@mapNotNull null
                val dc = g["deviceClass"].string
                if (dc != null && !CLASS.matches(dc)) return@mapNotNull null
                DomainGrant(d, dc)
            }
        }
    }

    init {
        val manifestServices = p["services"].array.orEmpty().mapNotNull { it.string }
        val e = p["entities"]
        val ids = LinkedHashSet<String>()
        if (e["fromConfig"].bool == true) for (k in configKeys(p)) ids += scan(config, k)
        val extra = e["extra"].array.orEmpty().mapNotNull { it.string }.filter(::isEntityID).toSet()
        val allowedSensitive = e["sensitiveDomains"].array.orEmpty().mapNotNull { it.string }.toSet()
        val sensitive = LinkedHashSet<String>()
        for (id in ids.toList()) {
            if (isSensitive(id, deviceClass(id))) {
                // From the config, sensitive domains need the manifest to ask for them.
                if (domain(id) in allowedSensitive) sensitive += id else ids -= id
            }
        }
        for (id in extra) if (isSensitive(id, deviceClass(id))) sensitive += id
        val grants = DomainGrant.parse(p)
        val byDomain = LinkedHashSet<String>()
        if (grants.isNotEmpty()) {
            for (id in allEntities) {
                if (!isEntityID(id)) continue
                val dc = deviceClass(id)
                if (!isSensitive(id, dc) && grants.any { it.matches(id, dc) }) byDomain += id
            }
        }
        domainGrants = grants
        entities = ids + extra + byDomain
        this.sensitive = sensitive

        val svc = LinkedHashSet(manifestServices.filter { s -> neverGranted.none { s.startsWith(it) } })
        for (k in serviceConfigKeys(p)) {
            for (s in scanStrings(config, k)) if (isServiceName(s) && grantableFromConfig(s, manifestServices)) svc += s
        }
        services = svc
        integrations = p["integrations"].array.orEmpty().mapNotNull { it.string }
        history = p["history"].bool == true
        templates = p["templates"].bool == true
        weatherRadar = p["weatherRadar"].bool == true
        allowedSensitiveDomains = allowedSensitive
        this.manifestServices = manifestServices
    }

    // MARK: - Checks

    /** A service request from JS: `{domain, service, data?, target?}`. Returns what to call, or why not. */
    fun checkService(req: JSON): Result<ServiceCall> {
        val domain = req["domain"].string
        val service = req["service"].string
        if (domain == null || service == null || !isServiceName("$domain.$service")) return Result.failure(PluginError.Invalid("service name"))
        val name = "$domain.$service"
        if (name !in services) return Result.failure(PluginError.Denied("service $name not granted"))
        val dataJSON = req["data"] ?: JsonObject(emptyMap())
        val data = (dataJSON as? JsonObject)?.toMutableMap() ?: return Result.failure(PluginError.Invalid("data"))
        val t = req["target"]
        if (t != null && !t.isNull) {
            val to = t.obj ?: return Result.failure(PluginError.Invalid("target"))
            for ((k, v) in to) {
                if (k != "entity_id") return Result.failure(PluginError.Denied("target $k"))
                data["entity_id"] = merge(data["entity_id"], v)
            }
        }
        if (containsTemplate(JsonObject(data))) return Result.failure(PluginError.Denied("template in service data"))
        data.keys.firstOrNull { it in targetKeysDenied }?.let { return Result.failure(PluginError.Denied("target $it")) }
        val targets = entityList(data["entity_id"])
        if (targets.isNullOrEmpty()) return Result.failure(PluginError.Denied("service without an entity target"))
        targets.firstOrNull { it !in entities && it !in derivedEntities }?.let { return Result.failure(PluginError.Denied("target $it not allowed")) }
        return Result.success(ServiceCall(domain, service, data))
    }

    fun canRead(id: String): Boolean = id in entities || id in derivedEntities

    /** A tile feature's entity: readable like a config entity (sensitive ones only when the manifest asks for the domain). */
    fun grantMountEntity(id: String, deviceClass: String?) {
        if (!isEntityID(id)) return
        if (isSensitive(id, deviceClass)) {
            if (domain(id) !in allowedSensitiveDomains) return
            sensitive = sensitive + id
        }
        entities = entities + id
    }

    /** `useAction` toggle: the entity's `<domain>.toggle` or `homeassistant.toggle` is in the manifest. */
    fun canToggle(id: String): Boolean = canRead(id) && ("${domain(id)}.toggle" in services || "homeassistant.toggle" in manifestServices)

    /** Adds what a response of `profile` granted. Returns true when new entities became readable. */
    fun add(g: IntegrationProfile.Grants, profile: String): Boolean {
        grantedIDs = grantedIDs + (profile to (grantedIDs[profile].orEmpty() + g.ids))
        val new = g.entities.filter { isEntityID(it) && !isSensitive(it, null) }.toSet() - readable
        derivedEntities = derivedEntities + new
        return new.isNotEmpty()
    }

    companion object {
        val defaultConfigKeys = listOf("entity", "entities[]", "entities[].entity", "*.entity")
        val sensitiveDomains = setOf("lock", "alarm_control_panel", "camera", "person", "device_tracker", "siren", "calendar")
        val sensitiveCoverClasses = setOf("garage", "gate", "door")
        /** Never granted through `servicesFromConfig` (the manifest may still list a few explicitly where sane). */
        val neverFromConfig = listOf("homeassistant.", "hassio.", "shell_command.", "rest_command.", "pyscript.", "notify.", "persistent_notification.", "recorder.", "system_log.")
        val neverFromConfigExact = setOf("script.turn_on", "automation.trigger", "automation.turn_on")
        /** Never granted at all, even when listed in a manifest. */
        val neverGranted = listOf("homeassistant.", "hassio.", "shell_command.", "rest_command.", "pyscript.", "recorder.", "system_log.")
        val targetKeysDenied = setOf("area_id", "device_id", "label_id", "floor_id")
        /**
         * Manifest `configKeys` / `servicesFromConfig.keys` (schemas/manifest.schema.json): keys of any case with dashes,
         * `*` for any key, `list[]`, up to 8 levels.
         */
        const val configKeyPattern = "^([A-Za-z_][A-Za-z0-9_-]{0,39}|\\*)(\\[\\])?(\\.([A-Za-z_][A-Za-z0-9_-]{0,39}|\\*)(\\[\\])?){0,7}$"
        const val maxConfigKeys = 32
        const val maxServiceConfigKeys = 24

        private val configKeyRegex = PrimitiveSchema.Pattern(configKeyPattern)
        fun isConfigKeyPath(s: String): Boolean = configKeyRegex.matches(s)

        /** The manifest's entity config paths (the default ones without a list); malformed ones are ignored, at most 32. */
        fun configKeys(p: JSON): List<String> {
            val list = p["entities"]["configKeys"].array ?: return defaultConfigKeys
            return list.mapNotNull { it.string }.filter(::isConfigKeyPath).take(maxConfigKeys)
        }

        /** `servicesFromConfig.keys`: malformed ones are ignored, at most 24. */
        fun serviceConfigKeys(p: JSON): List<String> =
            p["servicesFromConfig"]["keys"].array.orEmpty().mapNotNull { it.string }.filter(::isConfigKeyPath).take(maxServiceConfigKeys)

        private val ENTITY_ID = Regex("^[a-z_][a-z0-9_]{0,63}\\.[a-z0-9_]{1,128}$")
        private val SERVICE_NAME = Regex("^[a-z_][a-z0-9_]{0,63}\\.[a-z_][a-z0-9_]{0,63}$")

        fun domain(id: String): String = id.substringBefore('.', id)

        fun isEntityID(s: String): Boolean = ENTITY_ID.matches(s)

        fun isServiceName(s: String): Boolean = SERVICE_NAME.matches(s)

        fun isSensitive(id: String, deviceClass: String?): Boolean {
            val d = domain(id)
            if (d in sensitiveDomains) return true
            return d == "cover" && deviceClass?.let { it in sensitiveCoverClasses } == true
        }

        private fun grantableFromConfig(s: String, manifest: List<String>): Boolean {
            if (neverFromConfig.any { s.startsWith(it) } || s in neverFromConfigExact) return false
            // sensitive-domain services only when the manifest lists them itself
            if (domain(s) in sensitiveDomains || domain(s) == "cover") return s in manifest
            return true
        }

        /** Entity ids at `path` ("entity", "entities[]", "entities[].entity", "*.entity", "tap_action.target.entity_id", "layout.*.modules[].entity"). */
        fun scan(j: JSON, path: String): Set<String> = scanStrings(j, path).filter(::isEntityID).toSet()

        fun scanStrings(j: JSON, path: String): List<String> {
            var current: List<JSON> = listOf(j)
            for (seg in path.split('.').filter { it.isNotEmpty() }) {
                val next = ArrayList<JSON>()
                val isList = seg.endsWith("[]")
                val key = if (isList) seg.dropLast(2) else seg
                for (c in current) {
                    val values: List<JSON> = if (key == "*") c.obj?.values?.toList().orEmpty() else listOfNotNull(c[key])
                    for (v in values) if (isList) next += v.array.orEmpty() else next += v
                }
                current = next
            }
            // a string or a list of strings at the end of the path
            return current.flatMap { v -> v.strictString?.let { listOf(it) } ?: v.array.orEmpty().mapNotNull { it.strictString } }
        }

        /** "x" or ["x", "y"] → list; anything else → null. */
        fun entityList(j: JSON?): List<String>? {
            j.strictString?.let { return listOf(it) }
            val a = j as? JsonArray ?: return null
            val l = a.mapNotNull { it.strictString }
            return if (l.size == a.size) l else null
        }

        private fun merge(a: JSON?, b: JSON): JSON {
            val l = (entityList(a) ?: emptyList()) + (entityList(b) ?: emptyList())
            return JsonArray(l.map { JsonPrimitive(it) })
        }

        /** Jinja in any string (`{{`, `{%`, `{#`): HA would render it server-side with full state access. */
        fun containsTemplate(j: JSON): Boolean = when (j) {
            is JsonArray -> j.any(::containsTemplate)
            is JsonObject -> j.keys.any { "{{" in it || "{%" in it } || j.values.any(::containsTemplate)
            is JsonPrimitive -> j.strictString?.let { "{{" in it || "{%" in it || "{#" in it } ?: false
            else -> false
        }
    }
}
