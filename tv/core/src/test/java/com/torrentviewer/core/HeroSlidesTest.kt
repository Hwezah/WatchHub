package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Home hero's slide assembly: titles with franchise journeys seeded through them, de-duped and capped. */
class HeroSlidesTest {
    private fun title(id: String) = Title(id, "movie", id)
    private fun order(id: String, vararg films: String) = WatchOrder(id, id, films.toList())

    @Test fun noOrdersIsJustTheTitles() {
        val titles = (1..5).map { title("t$it") }
        val slides = heroSlides(titles, emptyList(), max = 10)
        assertEquals(titles.map { it.imdb }, slides.map { it.title.imdb })
        assertTrue(slides.all { it.order == null })
    }

    @Test fun franchisesAreSeededEveryFewTitles() {
        val titles = (1..6).map { title("t$it") }
        val orders = listOf(order("f1", "a1", "a2"), order("f2", "b1"))
        val slides = heroSlides(titles, orders, max = 12, perFranchise = 2)
        // franchise, two titles, franchise, two titles, then the rest.
        assertEquals("a1", slides[0].title.imdb)
        assertEquals("f1", slides[0].order?.id)
        assertEquals(listOf("t1", "t2"), slides.subList(1, 3).map { it.title.imdb })
        assertEquals("b1", slides[3].title.imdb)
        assertEquals("f2", slides[3].order?.id)
    }

    @Test fun aFranchiseLeadIsNotAlsoAPlainSlide() {
        val titles = listOf(title("lead"), title("t1"), title("t2"))
        val orders = listOf(order("f1", "lead", "x2"))
        val slides = heroSlides(titles, orders, max = 10)
        assertEquals(1, slides.count { it.title.imdb == "lead" })
        // The one "lead" slide is the franchise, not the plain title.
        assertEquals("f1", slides.first { it.title.imdb == "lead" }.order?.id)
    }

    @Test fun cappedAtMax() {
        val titles = (1..20).map { title("t$it") }
        val orders = (1..5).map { order("f$it", "a$it") }
        val slides = heroSlides(titles, orders, max = 6)
        assertEquals(6, slides.size)
    }

    @Test fun ordersWithNoFilmsAreSkipped() {
        val slides = heroSlides(listOf(title("t1")), listOf(WatchOrder("empty", "empty", emptyList())), max = 5)
        assertEquals(listOf("t1"), slides.map { it.title.imdb })
        assertNull(slides[0].order)
    }
}
