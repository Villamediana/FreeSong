package com.villamediana.sound.discover

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtistCountriesTest {
    @get:Rule val folder = TemporaryFolder()

    private val store = ArtistCountries(OkHttpClient(), java.io.File("unused"))

    private fun facts(music: Boolean = true, cit: List<String> = emptyList(), born: List<String> = emptyList(), origin: List<String> = emptyList(), formed: List<String> = emptyList()) =
        ArtistCountries.Facts(music, cit, born, origin, formed)

    @Test fun theSearchKeepsOnlyEntriesNamedLikeTheArtist() {
        val body = """
            {"search":[
              {"id":"Q939829","label":"Djavan","match":{"type":"label","text":"Djavan"}},
              {"id":"Q1","label":"Djavan Tribute Band","match":{"type":"label","text":"Djavan Tribute Band"}},
              {"id":"Q483507","label":"BTS","match":{"type":"alias","text":"bts"}},
              {"id":"Q3032805","label":"djávan","match":{"type":"label","text":"djávan"}}
            ]}
        """.trimIndent()
        assertEquals(listOf("Q939829", "Q3032805"), store.candidates(body, "Djavan"))
        assertEquals(listOf("Q483507"), store.candidates(body, "BTS"))
        assertEquals(emptyList<String>(), store.candidates("not json", "Djavan"))
    }

    @Test fun theQueryRowsGatherByCandidate() {
        val body = """
            {"results":{"bindings":[
              {"item":{"value":"http://www.wikidata.org/entity/Q34424"},"music":{"value":"true"},"born":{"value":"CO"},"cit":{"value":"ES"}},
              {"item":{"value":"http://www.wikidata.org/entity/Q34424"},"music":{"value":"true"},"born":{"value":"CO"},"cit":{"value":"CO"}},
              {"item":{"value":"http://www.wikidata.org/entity/Q185828"},"music":{"value":"true"},"origin":{"value":"fr"},"formed":{"value":"FR"}},
              {"item":{"value":"http://www.wikidata.org/entity/Q11851455"},"music":{"value":"false"}}
            ]}}
        """.trimIndent()
        val f = store.parseFacts(body)!!
        assertEquals(facts(cit = listOf("ES", "CO"), born = listOf("CO")), f["Q34424"])
        assertEquals(facts(origin = listOf("FR"), formed = listOf("FR")), f["Q185828"])
        assertFalse(f["Q11851455"]!!.music)
        assertEquals(null, store.parseFacts("<html>busy</html>"))
    }

    @Test fun theFirstMusicArtistsCountryWhereTheyWereBornFirst() {
        val f = mapOf(
            "Q3032805" to facts(music = false, cit = listOf("NL")),
            "Q34424" to facts(cit = listOf("ES", "CO"), born = listOf("CO")),
            "Q185828" to facts(origin = listOf("FR"), formed = listOf("FR")),
            "Q2" to facts(cit = listOf("BR", "PT"), born = listOf("AO")),
            "Q3" to facts(formed = listOf("GB")),
            "Q4" to facts(),
        )
        // A footballer named the same comes first in the search: the singer is the one taken.
        assertEquals("CO", store.choose(listOf("Q3032805", "Q34424"), f))
        assertEquals("FR", store.choose(listOf("Q185828"), f))
        assertEquals("BR", store.choose(listOf("Q2"), f))
        assertEquals("GB", store.choose(listOf("Q3"), f))
        assertEquals("", store.choose(listOf("Q4"), f))
        assertEquals("", store.choose(listOf("Q3032805"), f))
        assertEquals("", store.choose(emptyList(), f))
    }

    /** Answers like Wikidata: each search by the name asked, the query with the facts of everyone. */
    private class FakeWikidata(var refusals: Int = 0, val down: Boolean = false) : Interceptor {
        val calls = mutableListOf<String>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val sparql = request.method == "POST"
            calls += if (sparql) "query" else "search:" + request.url.queryParameter("search")
            fun answer(code: Int, body: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("").body(body.toResponseBody("application/json".toMediaType())).build()
            if (down || refusals > 0) {
                refusals--
                return answer(503, """{"error":"busy"}""")
            }
            if (sparql) {
                val form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                assertTrue(form.contains("wd%3AQ10") && form.contains("wd%3AQ20"))
                return answer(200, """{"results":{"bindings":[
                    {"item":{"value":"http://www.wikidata.org/entity/Q10"},"music":{"value":"true"},"cit":{"value":"BR"},"born":{"value":"BR"}},
                    {"item":{"value":"http://www.wikidata.org/entity/Q20"},"music":{"value":"true"},"origin":{"value":"KR"}},
                    {"item":{"value":"http://www.wikidata.org/entity/Q30"},"music":{"value":"false"},"cit":{"value":"US"}}
                ]}}""")
            }
            return when (request.url.queryParameter("search")) {
                "Anitta" -> answer(200, """{"search":[{"id":"Q10","label":"Anitta","match":{"text":"Anitta"}}]}""")
                "NewJeans" -> answer(200, """{"search":[{"id":"Q20","label":"NewJeans","match":{"text":"NewJeans"}}]}""")
                "Ninguém" -> answer(200, """{"search":[{"id":"Q30","label":"Ninguém","match":{"text":"Ninguém"}}]}""")
                else -> answer(200, """{"search":[]}""")
            }
        }
    }

    private fun countries(fake: FakeWikidata) = ArtistCountries(
        OkHttpClient.Builder().addInterceptor(fake).build(),
        folder.root.resolve("countries.json"),
        apiUrl = "https://wikidata.test/w/api.php",
        sparqlUrl = "https://query.wikidata.test/sparql",
        gapMs = 0,
        retryMs = 0,
    )

    private val artists = listOf("anitta" to "Anitta", "newjeans" to "NewJeans", "ninguem" to "Ninguém", "sumido" to "Sumido")

    @Test fun aRefusalIsTriedAgainInsteadOfGivingUp() = runBlocking {
        val fake = FakeWikidata(refusals = 2)
        val store = countries(fake)
        assertTrue(store.learn(artists))
        assertEquals(mapOf("anitta" to "BR", "newjeans" to "KR"), store.known())
        assertEquals(0, store.missing(artists))
        // Two refusals, the third try went through; then one search per name and one query for all.
        assertEquals(listOf("search:Anitta", "search:Anitta", "search:Anitta", "search:NewJeans", "search:Ninguém", "search:Sumido", "query"), fake.calls)
        // Known on disk: a new start asks nothing.
        val again = FakeWikidata()
        val reopened = countries(again)
        assertEquals(mapOf("anitta" to "BR", "newjeans" to "KR"), reopened.known())
        assertTrue(reopened.learn(artists))
        assertEquals(emptyList<String>(), again.calls)
    }

    @Test fun offlineNothingIsMarkedUnknown() = runBlocking {
        val store = countries(FakeWikidata(down = true))
        assertFalse(store.learn(artists))
        assertEquals(emptyMap<String, String>(), store.known())
        assertEquals(artists.size, store.missing(artists))
    }

    /** The real Wikidata (only with WIKIDATA_LIVE=1: the tests never need the internet). */
    @Test fun theRealWikidata() = runBlocking {
        assumeTrue(System.getenv("WIKIDATA_LIVE") == "1")
        val store = ArtistCountries(OkHttpClient(), folder.root.resolve("live.json"))
        val names = listOf("Anitta", "Shakira", "Djavan", "Daft Punk", "NewJeans", "Peso Pluma", "Marília Mendonça", "Matuê", "Tems", "Henrique & Juliano")
        val pairs = names.map { it.lowercase() to it }
        assertTrue(store.learn(pairs))
        val known = store.known()
        println("WIKIDATA_LIVE $known")
        assertEquals("BR", known["anitta"])
        assertEquals("CO", known["shakira"])
        assertEquals("FR", known["daft punk"])
        assertEquals("KR", known["newjeans"])
        assertEquals("MX", known["peso pluma"])
    }
}
