package com.example.scandex

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class LocalPokedexStoreTest {

    private lateinit var assetsDir: File

    @Before
    fun setUp() {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        )
        assetsDir = candidates.first { it.exists() }
        val jsonText = File(assetsDir, "pokedex_gen1.json").readText(Charsets.UTF_8)
        LocalPokedexStore.loadFromJsonTexts(listOf(jsonText))
    }

    @After
    fun tearDown() {
        LocalPokedexStore.clearForTests()
        OthersApiHelper.clearForTests()
    }

    @Test
    fun gen1JsonSuppliesAll151PokemonThroughPokeApiService() {
        val list = PokeApiService.fetchGen1PokemonList()
        assertEquals(151, list.size)
        assertEquals(PokemonSummary(1, "Bulbasaur"), list.first())
        assertEquals(PokemonSummary(151, "Mew"), list.last())
    }

    @Test
    fun detailFullInfoMovesAndTeamQueriesWorkOfflineFromJson() {
        val detail = PokeApiService.fetchPokemonDetail(25)
        assertEquals("Pikachu", detail.name)
        assertEquals(listOf("ELECTRIC"), detail.types)
        assertEquals("local://pokemon/sprites/25.webp", detail.spriteUrl)

        val full = PokeApiService.fetchPokemonFullInfo(25)
        assertEquals("Pikachu", full.name)
        assertTrue(full.description.isNotBlank())
        assertTrue(full.hp > 0 && full.speed > 0)
        assertTrue(full.abilities.isNotEmpty())
        assertEquals(listOf(172, 25, 26), full.evolutions.map { it.id })
        assertTrue("GROUND" in full.weaknesses)
        assertTrue(full.moves.isNotEmpty())

        val firstMove = full.moves.first()
        val moveDetail = PokeApiService.fetchMoveDetail(firstMove.url)
        assertTrue(moveDetail.name.isNotBlank())
        assertTrue(moveDetail.type.isNotBlank())

        val teamMember = TeamPokeApiHelper.fetchTeamMember(25)
        assertEquals("Pikachu", teamMember.name)
        assertEquals(full.hp, teamMember.hp)
        assertEquals("local://pokemon/artworks/25.webp", teamMember.spriteUrl)

        val balance = TeamPokeApiHelper.fetchTeamTypeBalance(listOf(teamMember))
        assertEquals("GROUND", balance.weaknesses.first().type)
    }

    @Test
    fun allGen1WebpAssetsAndEvoSpritesExistOnDisk() {
        for (id in 1..151) {
            val detail = PokeApiService.fetchPokemonDetail(id)
            val spritePath = PokemonImageCache.resolveLocalAssetPath(detail.spriteUrl!!)
            assertNotNull(spritePath)
            assertTrue("Falta $spritePath", File(assetsDir, spritePath!!).exists())

            val full = PokeApiService.fetchPokemonFullInfo(id)
            val artworkPath = PokemonImageCache.resolveLocalAssetPath(full.spriteUrl!!)
            assertNotNull(artworkPath)
            assertTrue("Falta $artworkPath", File(assetsDir, artworkPath!!).exists())

            for (evo in full.evolutions) {
                val evoPath = PokemonImageCache.resolveLocalAssetPath(evo.spriteUrl!!)
                assertNotNull(evoPath)
                assertTrue("Falta evo sprite $evoPath", File(assetsDir, evoPath!!).exists())
            }
        }
    }

    @Test
    fun legacyGithubSpriteUrlsResolveToLocalWebpAssets() {
        assertEquals(
            "pokemon/artworks/25.webp",
            PokemonImageCache.resolveLocalAssetPath(
                "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/other/official-artwork/25.png"
            )
        )
        assertEquals(
            "pokemon/sprites/6.webp",
            PokemonImageCache.resolveLocalAssetPath(
                "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/6.png"
            )
        )
    }

    @Test
    fun typeChartJsonMatchesEmbeddedCalculations() {
        val chartJson = File(assetsDir, "type_chart.json").readText(Charsets.UTF_8)
        val parsed = PokemonTypeChart.parseChartJson(chartJson)
        assertEquals(18, parsed.size)
        val (weaknesses, strengths, resistances) = PokemonTypeChart.calculateInteractions(listOf("GRASS", "POISON"))
        assertTrue("FIRE" in weaknesses && "PSYCHIC" in weaknesses && "ICE" in weaknesses && "FLYING" in weaknesses)
        assertTrue("WATER" in strengths && "FAIRY" in strengths)
        assertTrue("GRASS" in resistances && "ELECTRIC" in resistances)
    }

    @Test
    fun inSampleSizeDownscalesBitmapsToSaveRam() {
        assertEquals(1, PokemonImageCache.calculateInSampleSize(384, 384, 0))
        assertEquals(1, PokemonImageCache.calculateInSampleSize(96, 96, 96))
        assertEquals(2, PokemonImageCache.calculateInSampleSize(384, 384, 192))
        assertEquals(2, PokemonImageCache.calculateInSampleSize(384, 384, 128))
        assertEquals(4, PokemonImageCache.calculateInSampleSize(384, 384, 96))
    }

    @Test
    fun othersCatalogLoadsCompletelyOfflineFromJson() {
        val othersJson = File(assetsDir, "others_local.json").readText(Charsets.UTF_8)
        OthersApiHelper.loadFromJsonText(othersJson)

        val entries = OthersApiHelper.fetchAllEntries()
        assertTrue(entries.size > 2000)
        assertTrue(entries.any { it.type == OtherEntryType.ITEM })
        assertTrue(entries.any { it.type == OtherEntryType.ABILITY })

        val sample = entries.first()
        val detail = OthersApiHelper.fetchEntryDetail(sample)
        assertTrue(detail.localizedName.isNotBlank())
        assertTrue(detail.description.isNotBlank())

        val itemsWithSprites = entries.filter { it.type == OtherEntryType.ITEM && it.spriteUrl != null }
        assertTrue("Debe haber sprites locales de objetos", itemsWithSprites.size > 500)
        for (item in itemsWithSprites) {
            val path = PokemonImageCache.resolveLocalAssetPath(item.spriteUrl!!)
            assertNotNull(path)
            assertTrue("Falta sprite local de objeto: $path", File(assetsDir, path!!).exists())
        }
    }
}
