/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

/**
 * Every row [read] returns, offered to [each] a page of at most [pageSize] at a time, each page read
 * from after the last one's last id, so no cursor holds more than a page however big the catalogue
 * (#693; see [app.opentv.data.db.CATALOGUE_PAGE_SIZE]).
 *
 * By id rather than with OFFSET, which SQLite answers by stepping over every row before the page, so
 * the last pages of a big table would cost as much as reading it whole. A page shorter than
 * [pageSize] is the last: one more read to find an empty page would be a query for nothing.
 */
internal suspend fun <P> forEachPage(
    pageSize: Int,
    idOf: (P) -> Long,
    read: suspend (after: Long, pageSize: Int) -> List<P>,
    each: (P) -> Unit,
) {
    var after = Long.MIN_VALUE
    do {
        val page = read(after, pageSize)
        page.forEach(each)
        page.lastOrNull()?.let { after = idOf(it) }
    } while (page.size >= pageSize)
}
