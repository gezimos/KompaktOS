package com.kompakt.service.switcher

/**
 * Kompakt Switcher's pages, as inkOS's drawer: as many rows of the minimum height as fit, then the
 * rows share the leftover, so a full page leaves no gap. Every page uses the first page's rows,
 * so a shorter last page keeps the same heights. Page 0 holds the newest apps: at the bottom with
 * the items oldest first (range), or at the top with them newest first (rangeFromTop). Pure, so it
 * is tested off the phone.
 */
object Paging {

    /** Rows on a page: as many of [minRowPx] as fit in [listPx], at least one. */
    fun perPage(listPx: Int, minRowPx: Int): Int = maxOf(1, listPx / maxOf(1, minRowPx))

    /** Row heights counted from the bottom: the leftover pixels go one each to the lowest rows. */
    fun slots(listPx: Int, perPage: Int): IntArray {
        val base = listPx / perPage
        val extra = listPx - base * perPage
        return IntArray(perPage) { j -> base + if (j < extra) 1 else 0 }
    }

    fun pages(items: Int, perPage: Int): Int = maxOf(1, (items + perPage - 1) / perPage)

    /** The items [page] shows, as indices into the list; page 0 is the newest, the last page starts at 0. */
    fun range(items: Int, perPage: Int, page: Int): IntRange {
        val end = items - page.coerceIn(0, pages(items, perPage) - 1) * perPage
        return maxOf(0, end - perPage) until end
    }

    /** The same with the newest first: page 0 starts at 0, the last page ends with the oldest. */
    fun rangeFromTop(items: Int, perPage: Int, page: Int): IntRange {
        val start = page.coerceIn(0, pages(items, perPage) - 1) * perPage
        return start until minOf(items, start + perPage)
    }
}
