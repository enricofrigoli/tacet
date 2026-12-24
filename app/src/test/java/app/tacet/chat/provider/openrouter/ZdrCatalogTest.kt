package app.tacet.chat.provider.openrouter

import app.tacet.chat.provider.Effort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZdrCatalogTest {

    private fun model(id: String, price: String = "0.000002", more: String = "", output: String = "text", input: String = "\"text\",\"image\"") =
        """{"id":"$id","name":"Maker: $id","context_length":1000,$more
            "architecture":{"input_modalities":[$input],"output_modalities":["$output"]},
            "pricing":{"prompt":"0.0000005","completion":"$price"}}"""

    private fun endpoint(model: String, tag: String, keeps: String) =
        """{"model_id":"$model","tag":"$tag","safety_retention":$keeps}"""

    private fun catalog(models: List<String>, endpoints: List<String>) =
        ZdrCatalog.from("""{"data":$models}""", """{"data":$endpoints}""")!!

    @Test
    fun `offers only models with a provider that keeps nothing`() {
        val catalog = catalog(
            listOf(model("a/good"), model("a/mixed"), model("a/keeper"), model("a/unlisted"), model("a/unclear"), model("a/voice", output = "audio")),
            listOf(
                endpoint("a/good", "one", "false"),
                endpoint("a/mixed", "vertex/global", "true"),
                endpoint("a/mixed", "two", "false"),
                endpoint("a/keeper", "vertex", "true"),
                endpoint("a/unclear", "three", "null"),
                endpoint("a/voice", "four", "false"),
                endpoint("a/not-allowed", "five", "false"),
            ),
        )
        assertEquals(listOf("a/good", "a/mixed"), catalog.models.map { it.id })
        assertTrue(catalog.allows("a/mixed"))
        for (id in listOf("a/keeper", "a/unlisted", "a/unclear", "a/not-allowed")) assertFalse(id, catalog.allows(id))
        assertEquals(listOf("vertex/global"), catalog.keepersOf("a/mixed"))
        assertEquals(emptyList<String>(), catalog.keepersOf("a/good"))
    }

    @Test
    fun `notices an account that is not strict`() {
        val good = endpoint("a/good", "one", "false")
        val harmless = listOf(model("a/good"), model("~a/latest"), model("a/good:batch"), model("some/router", price = "-1"))
        assertTrue(catalog(harmless, listOf(good)).isAccountStrict)
        assertFalse(catalog(harmless + model("a/unlisted"), listOf(good)).isAccountStrict)
        val keeper = endpoint("a/keeper", "vertex", "true")
        assertFalse(catalog(harmless + model("a/keeper"), listOf(good, keeper)).isAccountStrict)
    }

    @Test
    fun `reads prices and the levels that a model accepts`() {
        fun info(reasoning: String) =
            catalog(listOf(model("a/b", more = reasoning)), listOf(endpoint("a/b", "one", "false"))).models.single()

        val listed = info(""""reasoning":{"mandatory":true,"supported_efforts":["max","low","none","new"],"default_effort":"low"},""")
        assertEquals("Maker: a/b", listed.name)
        assertEquals(0.5, listed.priceIn!!, 1e-9)
        assertEquals(2.0, listed.priceOut!!, 1e-9)
        assertEquals(listOf(Effort.LOW, Effort.MAX), listed.efforts)
        assertEquals(Effort.LOW, listed.defaultEffort)
        assertEquals(4, info(""""reasoning":{"mandatory":false,"supported_efforts":null},""").efforts.size)
        assertTrue(info(""""reasoning":{"mandatory":true},""").efforts.isEmpty())
        assertTrue(info("").efforts.isEmpty())
    }

    @Test
    fun `knows which models can see images`() {
        val models = listOf(model("a/sees"), model("a/blind", input = "\"text\""), model("a/files", input = "\"text\",\"file\""))
        val catalog = catalog(models, listOf("a/sees", "a/blind", "a/files").map { endpoint(it, "one", "false") })
        assertEquals(listOf("a/sees"), catalog.models.filter { it.seesPictures }.map { it.id })
    }

    @Test
    fun `only a provider that may be used makes a model able to search`() {
        fun tools(model: String, keeps: String) = """{"model_id":"$model","tag":"t","safety_retention":$keeps,"supported_parameters":["tools"]}"""
        val catalog = catalog(
            listOf(model("a/able"), model("a/plain"), model("a/keeper-only")),
            listOf(
                tools("a/able", "false"), endpoint("a/plain", "one", "false"),
                tools("a/keeper-only", "true"), endpoint("a/keeper-only", "one", "false"),
            ),
        )
        assertEquals(3, catalog.models.size)
        assertEquals(listOf("a/able"), catalog.models.filter { it.canSearch }.map { it.id })
    }

    @Test
    fun `a provider that keeps prompts and cannot be skipped rules out its model`() {
        val good = listOf(endpoint("a/good", "one", "false"), endpoint("a/other", "one", "false"))
        val models = listOf(model("a/good"), model("a/other"))
        for (nameless in listOf(
            """{"model_id":"a/other","safety_retention":true}""",
            """{"model_id":"a/other","tag":"","safety_retention":true}""",
            """{"model_id":"a/other","tag":null}""",
        )) {
            val catalog = catalog(models, good + nameless)
            assertEquals(nameless, listOf("a/good"), catalog.models.map { it.id })
            assertFalse(nameless, catalog.allows("a/other"))
        }
        // Without the name of the model, it could be any of them.
        val list = (good + """{"tag":"keeper","safety_retention":true}""").toString()
        assertNull(ZdrCatalog.from("""{"data":$models}""", """{"data":$list}"""))
    }

    @Test
    fun `accepts nothing that it cannot read`() {
        assertNull(ZdrCatalog.from("{}", """{"data":[]}"""))
        assertNull(ZdrCatalog.from("""{"data":[]}""", "<html>"))
    }
}
