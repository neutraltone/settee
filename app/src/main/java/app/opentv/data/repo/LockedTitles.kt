/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Source
import app.opentv.data.model.StreamKind

/**
 * Whether a title is in one of the [locked] category groups. Each kind's categories are read once,
 * and only when something is locked.
 */
internal class LockedTitles(private val db: OpenTvDatabase, private val locked: Set<String>) {
    private val keys = mutableMapOf<StreamKind, Map<Pair<Long, String>, String>>()
    private var sources: List<Source>? = null

    suspend fun has(kind: StreamKind, sourceId: Long, categoryId: String?): Boolean {
        if (locked.isEmpty() || categoryId == null) return false
        val known = sources ?: db.sources().all().also { sources = it }
        val byId = keys.getOrPut(kind) {
            val keyed = KeyedCategories(db.categories().allByKind(kind), known)
            keyed.categories.associate { (it.sourceId to it.id) to keyed.keyOf(it) }
        }
        return byId[sourceId to categoryId] in locked
    }
}
