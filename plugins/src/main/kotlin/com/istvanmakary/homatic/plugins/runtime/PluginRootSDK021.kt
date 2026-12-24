package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.jsonBytes
import com.istvanmakary.homatic.plugins.render.PluginConfigPath
import com.istvanmakary.homatic.plugins.render.maxTemplateLength
import com.istvanmakary.homatic.plugins.render.maxTemplateResult
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * SDK 0.2.1 requests: `template` (useTemplate), `user.match` (useUserMatch) and service calls with `returnResponse`
 * (useServiceResponse). Same rules as the `@homatic/testing` mock host; the session's `allowRequest()` rate limit has
 * already been applied to each request.
 */

// MARK: - Template

/**
 * `{configPath, variables?}` → `{subscription}`; events `{result}` or `{error}`. The template text comes only from
 * this card's own config (the plugin points at it, like `ChildCard`), never from the plugin.
 */
internal fun PluginRoot.template(p: JSON): JSON {
    if (!caps.templates) throw PluginError.Denied("permissions.templates")
    val path = p["configPath"].strictString
    val text = path?.let { PluginConfigPath.resolve(config, it) }.strictString
    if (path == null || text == null || text.length > limits.maxTemplateLength) throw PluginError.Invalid("template")
    val variables = p["variables"] ?: JsonObject(emptyMap())
    if (variables !is JsonObject) throw PluginError.Invalid("variables")
    if (subscriptions.size >= limits.maxSubscriptions) throw PluginError.Limit("subscriptions")
    val sid = nextSub++
    subscriptions[sid] = PluginRoot.Subscription("template", path, template = PluginRoot.Template(text, variables))
    // After the response reaches JS (it only listens for the id once it has it); HA renders right away.
    scope?.launch { kotlinx.coroutines.yield(); connect(sid) }
    return jsonOf("subscription" to sid)
}

internal suspend fun PluginRoot.connectTemplate(sid: Int) {
    val s = subscriptions[sid] ?: return
    val t = s.template ?: return
    val store = store ?: return
    val emit: (JSON) -> Unit = { ev ->
        if (subscriptions[sid] != null && isMounted) session.call("event", listOf(id, sid, ev.compact()), root = id)
    }
    // Plain text comes back as it is, without a round trip (HA would do the same).
    if (!hasJinja(t.text)) {
        emit(jsonOf("result" to cut(t.text, limits.maxTemplateResult)))
        return
    }
    val max = limits.maxTemplateResult
    val msg = jsonOf("type" to "render_template", "template" to t.text, "variables" to t.variables, "report_errors" to true, "strict" to false, "timeout" to 3)
    try {
        val cid = store.connection.subscribe(msg) { ev ->
            val r = ev["result"]
            if (r != null) {
                emit(jsonOf("result" to cut(templateText(r), max)))
            } else if (ev["error"] != null && ev["level"].string != "WARNING") {
                // HA's message may quote entity states the plugin can't read: only that it failed.
                emit(jsonOf("error" to "EFAILED"))
            }
        }
        if (subscriptions[sid] == null) { store.connection.unsubscribe(cid); return }
        subscriptions[sid]?.connectionID = cid
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emit(jsonOf("error" to "EFAILED"))
    }
}

/** The user edited the card: live templates follow their config path to the new text (or fail if it's gone). */
internal fun PluginRoot.refreshTemplates() {
    for ((sid, s) in subscriptions.entries.toList()) {
        val t = s.template ?: continue
        val x = PluginConfigPath.resolve(config, s.eventType).strictString
        val text = x?.takeIf { it.length <= limits.maxTemplateLength }
        if (text == t.text) continue
        s.connectionID?.let { store?.connection?.unsubscribe(it) }
        if (text != null) {
            subscriptions[sid] = PluginRoot.Subscription(s.profile, s.eventType, template = PluginRoot.Template(text, t.variables))
            scope?.launch { connect(sid) }
        } else {
            s.connectionID = null
            session.call("event", listOf(id, sid, jsonOf("error" to "EINVALID").compact()), root = id)
        }
    }
}

fun hasJinja(s: String): Boolean = "{{" in s || "{%" in s || "{#" in s

/** A rendered result as text, like JS `String(value)` on what HA sends (HA may parse results into numbers or lists). */
fun templateText(j: JSON): String = when {
    j is JsonNull -> ""
    j is JsonPrimitive && j.isString -> j.content
    j is JsonPrimitive && j.booleanOrNull != null -> j.content
    j is JsonPrimitive -> {
        val n = j.doubleOrNull
        if (n != null && n.isFinite() && n == Math.rint(n) && Math.abs(n) < 1e15) n.toLong().toString() else n?.toString() ?: j.content
    }
    else -> j.compact()
}

/** At most `max` UTF-16 units (JS string length), never splitting a character. */
fun cut(s: String, max: Int): String {
    if (s.length <= max) return s
    val it = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
    it.setText(s)
    var end = 0
    while (true) {
        val next = it.next()
        if (next == java.text.BreakIterator.DONE || next > max) break
        end = next
    }
    return s.substring(0, end)
}

// MARK: - User match

/**
 * `{configPath}` → `{match, isAdmin}`: which entry the user wrote in this card's config (a map's keys, a list of
 * strings or one string) names the signed-in user by display name or user id. Only that entry goes back, never
 * the user's name or id.
 */
internal suspend fun PluginRoot.userMatch(p: JSON, store: HAStore): JSON {
    val path = p["configPath"].strictString ?: throw PluginError.Invalid("configPath")
    val r = PluginConfigPath.resolve(config, path)
    val entries: List<String> = when {
        r.strictString != null -> listOf(r.strictString!!)
        r is JsonArray -> r.mapNotNull { it.strictString }
        r is JsonObject -> r.keys.sorted()
        else -> throw PluginError.Invalid("configPath")
    }
    val u = try { store.connection.command(jsonOf("type" to "auth/current_user"), 10_000) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw PluginError.Failed("user") }
    val name = u["name"].string
    val uid = u["id"].string
    val match = entries.firstOrNull { (it == name && !name.isNullOrEmpty()) || (it == uid && !uid.isNullOrEmpty()) }
    return jsonOf("match" to (match?.let { JsonPrimitive(it) } ?: JsonNull), "isAdmin" to (u["is_admin"].bool == true))
}

// MARK: - Service response

/**
 * `useServiceResponse`: an already checked call (granted service, every target readable) with `return_response`;
 * resolves `{response}`. A service without response data is `EINVALID`.
 */
internal suspend fun PluginRoot.performWithResponse(domain: String, service: String, data: Map<String, JSON>, store: HAStore): Result<JSON> {
    val msg = jsonOf("type" to "call_service", "domain" to domain, "service" to service, "service_data" to JsonObject(data), "return_response" to true)
    return try {
        val r = store.connection.command(msg, 10_000)
        val response = r["response"]
        if (response == null || response.isNull) return Result.failure(PluginError.Invalid("no response"))
        if (jsonBytes(response) > limits.maxBatchBytes) return Result.failure(PluginError.Limit("response"))
        Result.success(jsonOf("response" to response))
    } catch (e: CancellationException) {
        throw e
    } catch (e: HAError.Server) {
        // "Service … does not support responses" / "… requires responses"
        if (e.message.orEmpty().contains("response", ignoreCase = true)) Result.failure(PluginError.Invalid("no response"))
        else Result.failure(PluginError.Failed("service"))
    } catch (e: Exception) {
        Result.failure(PluginError.Failed("service"))
    }
}
