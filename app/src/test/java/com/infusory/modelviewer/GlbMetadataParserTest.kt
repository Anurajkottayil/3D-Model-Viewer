package com.infusory.modelviewer

import com.infusory.modelviewer.glb.GlbMetadataParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlbMetadataParserTest {

    private fun resolveModelFile(fileName: String): File {
        val candidates = listOf(
            File("src/main/assets/models/$fileName"),
            File("app/src/main/assets/models/$fileName")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $fileName in assets/models")
    }

    @Test
    fun parsesAllFiveModelsWithExpectedPropertyCounts() {
        val expectedCounts = mapOf(
            "solarsystem.glb" to 9,
            "Bulb.glb" to 6,
            "Fiagena.glb" to 7,
            "Lungs.glb" to 5,
            "Microscope.glb" to 12
        )

        for ((fileName, expectedCount) in expectedCounts) {
            val file = resolveModelFile(fileName)
            val metadata = file.inputStream().use { GlbMetadataParser.parse(it, fileName) }
            assertEquals("Unexpected GLB version for $fileName", 2, metadata.version)
            assertEquals("Unexpected property count for $fileName", expectedCount, metadata.properties.size)
            assertTrue("Expected non-empty node count for $fileName", metadata.nodeCount > 0)
            assertTrue("Expected non-empty mesh count for $fileName", metadata.meshCount > 0)
        }
    }

    @Test
    fun preservesExactPropertyNamesAndHierarchyTransform() {
        val solarFile = resolveModelFile("solarsystem.glb")
        val solarMeta = solarFile.inputStream().use { GlbMetadataParser.parse(it, "solarsystem.glb") }
        val names = solarMeta.properties.map { it.propertyName }
        assertTrue(names.contains("Mercury"))
        assertTrue(names.contains("venus"))
        assertTrue(names.contains("mars"))
        assertTrue(names.contains("Bronchial tree"))

        val lungsFile = resolveModelFile("Lungs.glb")
        val lungsMeta = lungsFile.inputStream().use { GlbMetadataParser.parse(it, "Lungs.glb") }
        assertEquals(
            listOf("Larynx", "Trachea", "Main bronchus", "Bronchial tree", "Lung"),
            lungsMeta.properties.map { it.propertyName }
        )
    }

    @Test
    fun transformsLocalAnchorToWorldCoordinates() {
        val translationMatrix = floatArrayOf(
            2f, 0f, 0f, 0f,
            0f, 2f, 0f, 0f,
            0f, 0f, 2f, 0f,
            10f, -4f, 3f, 1f
        )
        val local = floatArrayOf(1f, 2f, -0.5f)
        val world = GlbMetadataParser.transformPoint(translationMatrix, local)
        assertEquals(12f, world[0], 1e-5f)
        assertEquals(0f, world[1], 1e-5f)
        assertEquals(2f, world[2], 1e-5f)
    }
}
