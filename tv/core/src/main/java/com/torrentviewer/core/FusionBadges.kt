package com.torrentviewer.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Fusion" stream-quality badges: importable packs (Nuvio's format, e.g. the nuvio-badge-kit) that replace the
 * built-in text chips on source rows with pre-styled picture badges. A pack is a JSON file naming a set of
 * [FusionGroup]s (resolution, hdr, audio…) and a set of [FusionBadge]s, each a regex matched against a release
 * name and a picture to show when it matches. One badge per group shows, in group order.
 *
 * The parsing and matching here are pure and unit-tested; [FusionStore] holds the fetched packs and the side effects.
 */

/** One category in a pack (resolution, hdr, audio…); [order] is its place in the badge row (its array index). */
data class FusionGroup(val id: String, val name: String, val order: Int)

/**
 * One badge: its [pattern] (a Java-style regex tested against the whole release name), the [imageUrl] of its
 * pre-styled picture, the [groupId] it belongs to, whether the pack ships it [enabled], and its [name] (the label,
 * used for the preview grid and for the picture's content description).
 */
data class FusionBadge(val id: String, val groupId: String, val name: String, val pattern: String, val imageUrl: String, val enabled: Boolean)

/**
 * A parsed pack: its source [url], an optional [name], its [groups] in display order, its [badges], and the
 * viewer's [enabled] switch for the whole pack. [activeBadges] and [groupCount] feed the "Active · N badges ·
 * M groups" line in the import sheet.
 */
data class FusionPack(
    val url: String,
    val name: String?,
    val groups: List<FusionGroup>,
    val badges: List<FusionBadge>,
    val enabled: Boolean = true,
) {
    val activeBadges: Int get() = badges.count { it.enabled }
    val groupCount: Int get() = groups.size
}

/**
 * Reads a pack's JSON: a top-level object with a "groups" array ({id, name, …} in display order) and a "filters"
 * array (the badges: {id, groupId, name, pattern, imageURL, isEnabled}). Unknown fields are ignored and missing
 * ones defaulted, so a pack that states more than we use still parses. A badge with no pattern or no picture is
 * dropped, since it could never show.
 */
fun parseFusionPack(url: String, json: String, enabled: Boolean = true): FusionPack {
    val o = JSONObject(json)
    val groups = o.optJSONArray("groups")?.objects().orEmpty().mapIndexedNotNull { i, g ->
        val id = g.str("id") ?: return@mapIndexedNotNull null
        FusionGroup(id, g.str("name") ?: id, i)
    }
    val badges = o.optJSONArray("filters")?.objects().orEmpty().mapNotNull { f ->
        val id = f.str("id") ?: return@mapNotNull null
        val pattern = f.str("pattern") ?: return@mapNotNull null
        val image = (f.str("imageURL") ?: f.str("imageUrl")) ?: return@mapNotNull null
        FusionBadge(id, f.str("groupId") ?: "", f.str("name") ?: id, pattern, image, f.optBoolean("isEnabled", true))
    }
    return FusionPack(url, o.str("name"), groups, badges, enabled)
}

// Compiled patterns are cached: a pack holds a few hundred, and a sources list matches many rows, so recompiling
// each time would be wasteful. A pattern that won't compile is remembered as bad and skipped, so one broken rule
// in a pack can never crash a row.
private val regexCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()
private val badPatterns = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

private fun compiledPattern(pattern: String): Regex? {
    if (pattern in badPatterns) return null
    regexCache[pattern]?.let { return it }
    val compiled = runCatching { Regex(pattern) }.getOrNull()
    if (compiled == null) { badPatterns += pattern; return null }
    regexCache[pattern] = compiled
    return compiled
}

/**
 * The Fusion badges a release [name] earns across the enabled [packs]: one badge per group, in group order, the
 * first enabled badge whose pattern matches (packs tried in their own order, badges in theirs). Nuvio's patterns
 * use negative look-ahead so only one per group matches anyway; taking the first keeps us safe if two do. Empty
 * when nothing matches, the name is blank, or no pack is enabled — the row then shows no quality badges.
 *
 * [containsMatchIn] (not [matches]) is used because the patterns begin with `^(?=…)` look-ahead, which scans the
 * whole string from the start rather than requiring the whole string to be the match.
 */
fun fusionBadgesFor(name: String, packs: List<FusionPack>): List<FusionBadge> {
    val active = packs.filter { it.enabled }
    if (active.isEmpty() || name.isBlank()) return emptyList()
    // The display order is the first pack's groups, then any group only a later pack names, so the row reads
    // resolution-first as the pack intends even when two packs are merged.
    val order = LinkedHashMap<String, Int>()
    active.forEach { p -> p.groups.forEach { g -> order.getOrPut(g.id) { order.size } } }
    val picked = LinkedHashMap<String, FusionBadge>()
    active.forEach { p ->
        p.badges.forEach { b ->
            if (b.enabled && b.groupId !in picked && compiledPattern(b.pattern)?.containsMatchIn(name) == true) picked[b.groupId] = b
        }
    }
    return picked.values.sortedBy { order[it.groupId] ?: Int.MAX_VALUE }
}

/**
 * The imported Fusion badge packs, app-wide (badges are a look for the whole phone, not a per-profile taste), kept
 * as JSON in [Kv]'s global keys with each pack's original text beside its url so a refresh is a choice, not a
 * requirement, and the badges keep showing offline. Up to [MAX] packs.
 */
object FusionStore {
    private const val KEY = "fusion-packs"
    const val MAX = 3

    // url -> the pack's original JSON text, so persistence re-stores what was fetched rather than a re-serialisation.
    private val raw = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val _packs = MutableStateFlow<List<FusionPack>>(emptyList())
    val packs: StateFlow<List<FusionPack>> = _packs

    /** After [Kv.init]. Re-reads the stored packs, dropping any whose text no longer parses. */
    fun load() {
        _packs.value = runCatching {
            JSONArray(Kv.global(KEY) ?: "[]").objects().mapNotNull { o ->
                val url = o.str("url") ?: return@mapNotNull null
                val json = o.str("json") ?: return@mapNotNull null
                raw[url] = json
                runCatching { parseFusionPack(url, json, o.optBoolean("enabled", true)) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun persist() {
        val arr = JSONArray()
        _packs.value.forEach { p ->
            val json = raw[p.url] ?: return@forEach
            arr.put(JSONObject().put("url", p.url).put("json", json).put("enabled", p.enabled))
        }
        Kv.setGlobal(KEY, arr.toString())
    }

    /** The enabled packs, for matching a row. */
    fun active(): List<FusionPack> = _packs.value.filter { it.enabled }

    /**
     * Fetches [url], parses it, and adds it (or replaces the pack already at that url, keeping its place). Throws
     * with a readable message when the URL is wrong, the slot limit is reached, the fetch fails, or the file holds
     * no badges — the caller shows that message as a toast.
     */
    suspend fun import(url: String): FusionPack {
        val u = url.trim()
        require(u.startsWith("http")) { "Paste a full https://… badge URL" }
        val replacing = _packs.value.any { it.url == u }
        if (!replacing && _packs.value.size >= MAX) error("You can keep up to $MAX badge URLs — remove one first")
        val json = withContext(Dispatchers.IO) { Net.get(u, 25_000, quiet = true) }
        val pack = runCatching { parseFusionPack(u, json, enabled = true) }.getOrNull()
            ?: error("That URL didn't return a Fusion badge pack")
        if (pack.badges.isEmpty()) error("No badges found at that URL")
        raw[u] = json
        // Replace in place when it's already there, so a re-import doesn't jump the list; otherwise append.
        _packs.value = if (replacing) _packs.value.map { if (it.url == u) pack else it } else _packs.value + pack
        persist()
        return pack
    }

    /** Removes the pack at [url] and its cached text. */
    fun remove(url: String) {
        raw.remove(url)
        _packs.value = _packs.value.filterNot { it.url == url }
        persist()
    }

    /** Turns a pack on or off without removing it. */
    fun setEnabled(url: String, on: Boolean) {
        _packs.value = _packs.value.map { if (it.url == url) it.copy(enabled = on) else it }
        persist()
    }
}
