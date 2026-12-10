package com.shahaabapps.obscura.ui.navigation

import java.util.UUID

/**
 * The files a photo or video was opened among — Find similar's matches, an album — so swiping
 * moves through those, in that order, rather than through the whole gallery.
 *
 * The list is handed over by a short random key in the route, and kept only in memory: like
 * [LastPlace], nothing about what was being looked at is written down. If the key is gone (the
 * app was restarted), the viewer falls back to the whole gallery, as it always used to.
 */
object Lineup {

    private const val KEEP = 16

    private val lists = object : LinkedHashMap<String, List<String>>(KEEP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?) = size > KEEP
    }

    /** Keeps [ids] and returns the key to find them by. */
    @Synchronized
    fun put(ids: List<String>): String {
        val key = UUID.randomUUID().toString().replace("-", "")
        lists[key] = ids.distinct()
        return key
    }

    @Synchronized
    fun get(key: String?): List<String>? = key?.takeIf { it.isNotEmpty() }?.let { lists[it] }

    /** Forgets every list: the vault they came from is gone. */
    @Synchronized
    fun clear() = lists.clear()

    /** Puts [items] in [ids]' order, leaving out any that are no longer there. */
    fun <T> order(ids: List<String>, items: List<T>, id: (T) -> String): List<T> {
        val byId = items.associateBy(id)
        return ids.mapNotNull { byId[it] }
    }

    /** The route suffix that carries [key], or nothing for the whole gallery. */
    fun query(key: String?): String = if (key.isNullOrEmpty()) "" else "?in=$key"
}
