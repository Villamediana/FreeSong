package com.villamediana.sound.discover

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ArtistCountriesTest {
    private val store = ArtistCountries(OkHttpClient(), File("unused"))

    @Test fun theCountryOfTheArtistNamedLikeTheOneAskedFor() {
        val body = """
            {"artists":[
              {"name":"Djavan Tribute Band","score":100,"country":"US"},
              {"name":"Djavan","score":98,"country":"BR","area":{"iso-3166-1-codes":["BR"]}}
            ]}
        """.trimIndent()
        assertEquals("BR", store.pick(body, "Djavan"))
    }

    @Test fun anAliasOrTheAreaWhenThereIsNoCountry() {
        val body = """{"artists":[{"name":"방탄소년단","score":100,"aliases":[{"name":"BTS"}],"area":{"iso-3166-1-codes":["KR"]}}]}"""
        assertEquals("KR", store.pick(body, "BTS"))
    }

    @Test fun nothingForNoMatchALowScoreOrAWholeRegion() {
        assertEquals("", store.pick("""{"artists":[{"name":"Other","score":100,"country":"BR"}]}""", "Djavan"))
        assertEquals("", store.pick("""{"artists":[{"name":"Djavan","score":40,"country":"BR"}]}""", "Djavan"))
        assertEquals("", store.pick("""{"artists":[{"name":"Djavan","score":100,"country":"XW"}]}""", "Djavan"))
        assertEquals("", store.pick("not json", "Djavan"))
    }
}
