package com.istvanmakary.homatic.plugins.render

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.isStringValue
import com.istvanmakary.homatic.plugins.numberValue
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/**
 * One rendered primitive. The renderer collects [propsFlow] / [childrenFlow] per node, so a commit re-renders only the
 * nodes it touched (the iOS `@Observable PluginNode`).
 */
class PluginNode(val id: Int, val type: String, props: Map<String, JSON>, children: List<Int>) {
    private val _props = MutableStateFlow(props)
    private val _children = MutableStateFlow(children)
    val propsFlow: StateFlow<Map<String, JSON>> = _props.asStateFlow()
    val childrenFlow: StateFlow<List<Int>> = _children.asStateFlow()
    val props: Map<String, JSON> get() = _props.value
    val children: List<Int> get() = _children.value

    internal fun set(props: Map<String, JSON>, children: List<Int>) {
        _props.value = props
        _children.value = children
    }

    /** `#text` nodes: their string. */
    val text: String get() = props["value"].string ?: ""
}

/**
 * A card root's node tree, mirrored from the plugin's op batches. A batch is validated in full against the
 * primitive schema and the limits before anything changes; an invalid batch leaves the tree as it was.
 */
class PluginTree(val schema: PrimitiveSchema = PrimitiveSchema.bundled) {
    class Failure(val reason: String) : Exception(reason) {
        override fun toString() = reason
    }

    private val _root = MutableStateFlow<List<Int>>(emptyList())
    private val _revision = MutableStateFlow(0)
    /** Top-level nodes (children of the root container, id 0). */
    val rootFlow: StateFlow<List<Int>> = _root.asStateFlow()
    val root: List<Int> get() = _root.value
    /** Bumped per applied batch (cache writes, tests). */
    val revision: StateFlow<Int> = _revision.asStateFlow()
    private val nodeMap = ConcurrentHashMap<Int, PluginNode>()
    val nodes: Map<Int, PluginNode> get() = nodeMap

    private var state = State()

    /** Value copy of the tree used to validate a batch before it is applied. */
    private class State(val nodes: MutableMap<Int, N> = HashMap(), var root: List<Int> = emptyList()) {
        fun copy() = State(HashMap<Int, N>().also { m -> nodes.forEach { (k, v) -> m[k] = v.copy() } }, root)
    }

    private data class N(var type: String, var props: Map<String, JSON>, var children: List<Int>, var parent: Int? = null)

    fun node(id: Int): PluginNode? = nodeMap[id]
    val isEmpty: Boolean get() = root.isEmpty()

    /** Applies one batch atomically. Throws [Failure] (and changes nothing) when any op is invalid. */
    @Synchronized
    fun apply(ops: List<JSON>) {
        val limits = schema.limits
        if (ops.size > limits.maxOpsPerBatch) throw Failure("batch of ${ops.size} ops")
        val s = state.copy()
        val touched = HashSet<Int>()
        var rootTouched = false
        fun id(j: JSON?): Int {
            val d = j.numberValue
            if (d == null || Math.rint(d) != d || d < 0 || d >= 1e9) throw Failure("bad id")
            return d.toInt()
        }
        fun detach(child: Int) {
            val p = s.nodes[child]?.parent ?: return
            if (p == 0) { s.root = s.root.filter { it != child }; rootTouched = true }
            else { s.nodes[p]?.let { it.children = it.children.filter { c -> c != child } }; touched += p }
            s.nodes[child]?.parent = null
        }
        fun drop(nodeID: Int) {
            val n = s.nodes.remove(nodeID) ?: return
            touched += nodeID
            n.children.forEach(::drop)
        }
        fun attach(child: Int, parent: Int, before: Int?) {
            if (child == 0 || s.nodes[child] == null) throw Failure("unknown child $child")
            if (parent != 0) {
                val p = s.nodes[parent] ?: throw Failure("unknown parent $parent")
                // no cycles: the parent must not sit inside the child
                var up: Int? = parent
                var depth = 0
                while (up != null && up != 0) {
                    if (up == child) throw Failure("cycle")
                    up = s.nodes[up]?.parent
                    depth++
                    if (depth > limits.maxDepth) throw Failure("too deep")
                }
                val kind = schema.primitives[p.type]?.children ?: PrimitiveSchema.Children.none
                val isText = s.nodes[child]!!.type == PrimitiveSchema.textType
                when {
                    kind == PrimitiveSchema.Children.none -> throw Failure("${p.type} takes no children")
                    kind == PrimitiveSchema.Children.text && !isText -> throw Failure("${p.type} takes only text")
                    kind == PrimitiveSchema.Children.nodes && isText -> throw Failure("text outside Text/Button")
                }
            } else if (s.nodes[child]!!.type == PrimitiveSchema.textType) {
                throw Failure("text at the root")
            }
            detach(child)
            val list = (if (parent == 0) s.root else s.nodes[parent]!!.children).toMutableList()
            if (before != null) {
                val i = list.indexOf(before)
                if (i < 0) throw Failure("insert before a non-child")
                list.add(i, child)
            } else list.add(child)
            if (parent == 0) { s.root = list; rootTouched = true } else { s.nodes[parent]!!.children = list; touched += parent }
            s.nodes[child]!!.parent = parent
        }

        for (op in ops) {
            when (val kind = op["op"].strictString) {
                "root" -> {
                    s.nodes.clear(); s.root = emptyList()
                    rootTouched = true
                    touched += nodeMap.keys
                }
                "create" -> {
                    val nid = id(op["id"])
                    if (nid <= 0 || s.nodes[nid] != null) throw Failure("duplicate or bad id $nid")
                    val type = op["type"].strictString ?: throw Failure("create without type")
                    var props: Map<String, JSON> = op["props"].obj ?: emptyMap()
                    if (type == PrimitiveSchema.textType) {
                        val v = props["value"].strictString
                        if (props.size != 1 || v == null) throw Failure("bad text node")
                        props = mapOf("value" to JsonPrimitive(PluginText.sanitize(v, limits.maxTextLength)))
                    } else {
                        schema.check(type, props)?.let { throw Failure(it) }
                        props = sanitized(props, type)
                    }
                    if (s.nodes.size >= limits.maxNodes) throw Failure("more than ${limits.maxNodes} nodes")
                    s.nodes[nid] = N(type, props, emptyList(), null)
                    touched += nid
                }
                "append" -> attach(id(op["child"]), id(op["parent"]), null)
                "insert" -> attach(id(op["child"]), id(op["parent"]), id(op["before"]))
                "remove" -> {
                    val parent = id(op["parent"]); val child = id(op["child"])
                    if (s.nodes[child]?.parent != parent) throw Failure("remove of a non-child")
                    detach(child)
                    drop(child)
                }
                "update" -> {
                    val nid = id(op["id"])
                    val n = s.nodes[nid]
                    if (n == null || n.type == PrimitiveSchema.textType) throw Failure("update of unknown node $nid")
                    val props = n.props.toMutableMap()
                    for ((k, v) in op["props"].obj.orEmpty()) props[k] = v
                    for (k in op["unset"].array.orEmpty().mapNotNull { it.string }) props.remove(k)
                    schema.check(n.type, props)?.let { throw Failure(it) }
                    n.props = sanitized(props, n.type)
                    touched += nid
                }
                "text" -> {
                    val nid = id(op["id"])
                    val n = s.nodes[nid]
                    val v = op["value"].strictString
                    if (n == null || n.type != PrimitiveSchema.textType || v == null) throw Failure("bad text op")
                    n.props = mapOf("value" to JsonPrimitive(PluginText.sanitize(v, limits.maxTextLength)))
                    touched += nid
                }
                else -> throw Failure("unknown op ${kind ?: "?"}")
            }
        }
        commit(s, touched, rootTouched)
    }

    /** String props are plain text too (accessibility labels, icon names). `data` props keep their exact value (shape-checked; their strings are sanitized where they are drawn). */
    private fun sanitized(props: Map<String, JSON>, type: String): Map<String, JSON> {
        val specs = schema.primitives[type]?.props.orEmpty()
        val out = LinkedHashMap(props)
        for ((k, v) in props) {
            if (specs[k]?.isData == true) continue
            if (v.isStringValue) out[k] = JsonPrimitive(PluginText.sanitize(v.strictString!!, schema.limits.maxTextLength, keepNewlines = false))
        }
        return out
    }

    /** Moves the validated state into the observable nodes, touching only what changed. */
    private fun commit(s: State, touched: Set<Int>, rootTouched: Boolean) {
        for (id in touched) {
            val n = s.nodes[id]
            if (n == null) { nodeMap.remove(id); continue }
            val existing = nodeMap[id]
            if (existing != null && existing.type == n.type) {
                if (existing.props != n.props || existing.children != n.children) existing.set(n.props, n.children)
            } else {
                nodeMap[id] = PluginNode(id, n.type, n.props, n.children)
            }
        }
        state = s
        if (rootTouched || root != s.root) _root.value = s.root
        _revision.value = _revision.value + 1
    }

    // MARK: - Snapshot (cached first paint)

    /** The whole tree as JSON: {root: [ids], nodes: {id: {t, p, c}}}. */
    @Synchronized
    fun snapshot(): JSON {
        val n = LinkedHashMap<String, JSON>()
        for ((id, x) in state.nodes) {
            n[id.toString()] = JsonObject(mapOf("t" to JsonPrimitive(x.type), "p" to JsonObject(x.props), "c" to JsonArray(x.children.map { JsonPrimitive(it) })))
        }
        return JsonObject(mapOf("root" to JsonArray(state.root.map { JsonPrimitive(it) }), "nodes" to JsonObject(n)))
    }

    /** Restores a snapshot by replaying it as ops, so it goes through the same validation. */
    fun restore(snap: JSON) {
        val ops = mutableListOf<JSON>(JsonObject(mapOf("op" to JsonPrimitive("root"))))
        val nodes = snap["nodes"].obj.orEmpty()
        for ((id, n) in nodes) {
            ops += JsonObject(mapOf("op" to JsonPrimitive("create"), "id" to JsonPrimitive(id.toIntOrNull() ?: -1),
                "type" to (n["t"] ?: kotlinx.serialization.json.JsonNull), "props" to (n["p"] ?: JsonObject(emptyMap()))))
        }
        for ((id, n) in nodes) {
            for (c in n["c"].array.orEmpty()) ops += JsonObject(mapOf("op" to JsonPrimitive("append"), "parent" to JsonPrimitive(id.toIntOrNull() ?: -1), "child" to c))
        }
        for (c in snap["root"].array.orEmpty()) ops += JsonObject(mapOf("op" to JsonPrimitive("append"), "parent" to JsonPrimitive(0), "child" to c))
        apply(ops)
    }
}

/**
 * `ChildCard.configPath` / `useTemplate` / `useUserMatch` paths (`cards[2]`, `card`, `sections[0].cards[1]`,
 * `states["Not home"]`, `["title-card"]`) into the card's config; same grammar as `CONFIG_PATH_PATTERN` and
 * `resolveConfigPath` in the SDK. Only an object with a string `type` is a card.
 */
object PluginConfigPath {
    val pattern = PrimitiveSchema.Pattern("""^([A-Za-z_][A-Za-z0-9_]{0,63}|\["[^"\\]{1,64}"\])(\.[A-Za-z_][A-Za-z0-9_]{0,63}|\[[0-9]{1,3}\]|\["[^"\\]{1,64}"\])*$""")
    const val maxLength = 256
    val forbidden = setOf("__proto__", "constructor", "prototype")

    fun resolve(config: JSON, path: String): JSON? {
        if (path.length > maxLength || !pattern.matches(path)) return null
        var cur: JSON = config
        var i = 0
        while (i < path.length) {
            val c = path[i]
            if (c == '.') { i++; continue }
            val key: String
            if (c == '[') {
                val next = i + 1
                if (path[next] == '"') {
                    // `["…"]`: the pattern guarantees a closing `"]` and no quote or backslash inside.
                    val q = path.indexOf('"', next + 1)
                    if (q < 0) return null
                    key = path.substring(next + 1, q)
                    i = q + 2
                } else {
                    val close = path.indexOf(']', i)
                    if (close < 0) return null
                    val n = path.substring(next, close).toIntOrNull() ?: return null
                    val a = cur as? JsonArray ?: return null
                    if (n !in a.indices) return null
                    cur = a[n]
                    i = close + 1
                    continue
                }
            } else {
                var end = i
                while (end < path.length && path[end] != '.' && path[end] != '[') end++
                key = path.substring(i, end)
                i = end
            }
            if (key in forbidden) return null
            val o = cur as? JsonObject ?: return null
            cur = o[key] ?: return null
        }
        return cur
    }

    // MARK: Overrides (SDK 0.2.3)

    /** Keys an override may not pass through or carry: anything that triggers an action (`OVERRIDE_ACTION_KEYS` in @homatic/testing). */
    private val overrideActionKeys = Regex("(^|_)action$|^actions$|^perform_action$|^service(_data)?$|^data$|^target$|^confirmation$|^navigation_path$|^url(_path)?$")
    const val maxOverrides = 128

    sealed interface Step { data class Key(val k: String) : Step; data class Index(val i: Int) : Step }

    /** A config path as steps (`cards[2].title` → key cards, index 2, key title); null when malformed. */
    fun steps(path: String): List<Step>? {
        if (path.length > maxLength || !pattern.matches(path)) return null
        val out = ArrayList<Step>()
        var i = 0
        while (i < path.length) {
            val c = path[i]
            if (c == '.') { i++; continue }
            if (c == '[') {
                val next = i + 1
                if (path[next] == '"') {
                    val q = path.indexOf('"', next + 1)
                    if (q < 0) return null
                    out += Step.Key(path.substring(next + 1, q))
                    i = q + 2
                } else {
                    val close = path.indexOf(']', i)
                    if (close < 0) return null
                    out += Step.Index(path.substring(next, close).toIntOrNull() ?: return null)
                    i = close + 1
                }
            } else {
                var end = i
                while (end < path.length && path[end] != '.' && path[end] != '[') end++
                out += Step.Key(path.substring(i, end))
                i = end
            }
        }
        return out.ifEmpty { null }
    }

    private val ENTITY_ID = Regex("^[a-z_][a-z0-9_]*\\.[a-z0-9_]+$")

    /** An override value: no action keys anywhere, every entity id readable. */
    fun overrideValueOK(v: JSON, readable: (String) -> Boolean, depth: Int = 0): Boolean {
        if (depth > 12) return false
        return when (v) {
            is JsonArray -> v.all { overrideValueOK(it, readable, depth + 1) }
            is JsonObject -> v.all { (k, x) -> k !in forbidden && !overrideActionKeys.containsMatchIn(k) && overrideValueOK(x, readable, depth + 1) }
            else -> v.strictString?.let { !ENTITY_ID.matches(it) || readable(it) } ?: true
        }
    }

    /** Replaces the value at [steps] when the current value is a string holding `${`; null when the path is not allowed. */
    private fun replacing(j: JSON, steps: List<Step>, value: JSON): JSON? {
        val first = steps.firstOrNull() ?: return if (j.strictString?.contains("\${") == true) value else null
        return when {
            first is Step.Key && j is JsonObject -> {
                if (first.k in forbidden || overrideActionKeys.containsMatchIn(first.k)) return null
                val cur = j[first.k] ?: return null
                val v = replacing(cur, steps.drop(1), value) ?: return null
                JsonObject(j.toMutableMap().also { it[first.k] = v })
            }
            first is Step.Index && j is JsonArray -> {
                if (first.i !in j.indices) return null
                val v = replacing(j[first.i], steps.drop(1), value) ?: return null
                JsonArray(j.toMutableList().also { it[first.i] = v })
            }
            else -> null
        }
    }

    /**
     * `ChildCard.overrides` (`[{path, json}]`) applied to the child card's config like the SDK mock: an override must lead
     * to a templated (`${…}`) string, stay out of action keys, and its value may not hold action keys or name an entity
     * the card can't read. Others are dropped; the rest apply in order.
     */
    fun applyOverrides(card: JSON, overrides: JSON?, readable: (String) -> Boolean): JSON {
        val list = overrides as? JsonArray ?: return card
        var out = card
        for (o in list.take(maxOverrides)) {
            val path = o["path"].strictString ?: continue
            val s = steps(path) ?: continue
            val text = o["json"].strictString ?: continue
            val value = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: continue
            if (!overrideValueOK(value, readable)) continue
            out = replacing(out, s, value) ?: continue
        }
        return out
    }

    fun card(config: JSON, path: String): JSON? {
        val c = resolve(config, path) as? JsonObject ?: return null
        return if (c["type"].isStringValue) c else null
    }

    /** An entities-card row: an entity id string, or an object with a string `entity` or `type` (`childRowConfig` in @homatic/testing). */
    fun row(config: JSON, path: String): JSON? {
        val r = resolve(config, path)
        if (r.isStringValue && Regex("^[a-z_][a-z0-9_]*\\.[a-z0-9_]+$").matches(r.strictString!!)) return r
        if (r is JsonObject && (r["entity"].isStringValue || r["type"].isStringValue)) return r
        return null
    }
}
