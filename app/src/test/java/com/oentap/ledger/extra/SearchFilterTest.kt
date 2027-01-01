package com.oentap.ledger.extra

import com.oentap.ledger.data.entity.DetailEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFilterTest {
    @Test
    fun savedSubcategoryDoesNotMatchAnUnrelatedParentWithTheSameId() {
        val lunch = DetailEntity(typeId = 1, itemTypeId = 2)
        val subway = DetailEntity(typeId = 2, itemTypeId = 17)
        val rows = listOf(lunch, subway)
        val saved = SavedFilter("午餐", DetailFilter(typeIds = longArrayOf(2)))
        val restored = SavedFilter.listFromJson(SavedFilter.listToJson(listOf(saved))).single()

        assertEquals(listOf(lunch), restored.filter.filter(rows))
        assertEquals(listOf(subway), DetailFilter(categoryIds = longArrayOf(2)).filter(rows))
    }

    @Test
    fun selectionIncludesCategoriesWithoutChildrenAndSelectedGroupItems() {
        val standalone = DetailEntity(typeId = 42, itemTypeId = 0)
        val breakfast = DetailEntity(typeId = 1, itemTypeId = 1)
        val lunch = DetailEntity(typeId = 1, itemTypeId = 2)
        val other = DetailEntity(typeId = 2, itemTypeId = 17)
        val filter = DetailFilter(typeIds = longArrayOf(42, 1, 2))

        assertEquals(listOf(standalone, breakfast, lunch), filter.filter(listOf(standalone, breakfast, lunch, other)))
    }

    @Test
    fun savedFiltersAreScopedByBookAndOrigin() {
        val legacy = SavedFilter("旧全局")
        assertTrue(legacy.visibleIn(5L, 2))
        val legacyFromOldJson = SavedFilter.listFromJson("""[{"name":"旧JSON","filter":{}}]""").single()
        assertTrue(legacyFromOldJson.visibleIn(5L, 2))
        val scoped = SavedFilter("报表账本", bookId = 5L, from = 2)
        assertTrue(scoped.visibleIn(5L, 2))
        assertFalse(scoped.visibleIn(5L, 0))
        assertFalse(scoped.visibleIn(6L, 2))
    }
}
