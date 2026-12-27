package dev.hyperears.integration

import dev.hyperears.protocol.bose.BoseProductCatalog
import org.junit.Assert.*
import org.junit.Test

class AdapterSelectionParityTest {
    @Test
    fun personalModelsReuseDefinitionsButNeverShareSessionState() {
        for ((name, id) in listOf(
            "HUAWEI FreeLace Pro 2" to "huawei-freelace-pro-2",
            "HUAWEI FreeClip 2" to "huawei-freeclip-2",
            "HUAWEI FreeBuds Pro 5" to "huawei-freebuds-pro-5",
            "INZONE H9 II" to "sony-wh-g910n",
            "WH-1000XM6" to "sony-wh-1000xm6",
        )) {
            val identity = EarbudIdentity(name, true)
            val selection = requireNotNull(EarbudAdapterRegistry.select(identity))
            assertEquals(name, id, selection.id)
            assertSame(name, selection, EarbudAdapterRegistry.select(identity))
            assertNotSame(name, selection.create(), selection.create())
            assertEquals(name, id, EarbudAdapterRegistry.select(identity, forcedAdapterId = id)?.id)
            assertNotEquals(name, id, EarbudAdapterRegistry.select(identity, setOf(id))?.id)
        }
    }

    @Test
    fun catalogIdsAreUniqueAndAllPublishedCandidatesStartLocked() {
        val registry = EarbudAdapterRegistry
        val all = registry.adapters
        assertEquals(all.size, all.distinctBy { it.id }.size)
        val probes = registry.probeGroups.flatMap { it.adapters }.map { it.id }.toSet()
        all.filter { it.id in probes && it.privateProtocolRequired }.forEach { candidate ->
            val snapshot = candidate.snapshot()
            assertTrue(candidate.id, candidate.canStartProbe())
            assertEquals(candidate.id, BatterySource.SYSTEM_AGGREGATE, snapshot.batterySource)
            assertEquals(candidate.id, EarbudCapabilities(battery = true, audioHandoff = true), snapshot.capabilities)
            assertTrue(candidate.id, snapshot.supportedNoiseModes.isEmpty())
            assertNull(candidate.id, snapshot.presentationId)
        }
    }

    @Test
    fun onlyPrematurePrivateFeaturesBlockAProbe() {
        fun candidate(source: BatterySource, control: Boolean) = object : StandardEarbudAdapter() {
            override val privateProtocolRequired = true
            override val batterySource = source
            override val capabilities = EarbudCapabilities(noiseControl = control)
        }
        assertFalse(candidate(BatterySource.PRIVATE_PROTOCOL, false).canStartProbe())
        assertFalse(candidate(BatterySource.NONE, true).canStartProbe())
        assertTrue(candidate(BatterySource.NONE, false).canStartProbe())
        assertNotNull(EarbudAdapterRegistry.select(EarbudIdentity("OnePlus Buds 4", true)))
    }

    @Test
    fun matchingDoesNotConstructAnySessionUntilTheSelectionIsUsed() {
        var created = 0
        val model = AdapterDefinition(StandardEarbudAdapter.ID, "Test", AdapterResolution.STANDARD, {
            created++
            StandardEarbudAdapter()
        }) { it.standardHeadset }
        repeat(5) {
            assertTrue(model.matches(EarbudIdentity("Example", true)))
            assertEquals(StandardEarbudAdapter.ID, model.selection.id)
        }
        assertEquals(0, created)
        assertNotSame(model.selection.create(), model.selection.create())
        assertEquals(2, created)
    }

    @Test
    fun catalogAndSessionMetadataAgreeIncludingProtocolOnlyModels() {
        val registry = EarbudAdapterRegistry
        val descriptors = registry.groups.flatMap { it.adapters }.associateBy { it.id }
        for (adapter in registry.adapters) {
            val descriptor = descriptors.getValue(adapter.id)
            assertEquals(adapter.id, adapter.displayName, descriptor.displayName)
            val kind = when (adapter.resolution) {
                AdapterResolution.EXACT_MATCH, AdapterResolution.PROTOCOL_CONFIRMED -> EarbudAdapterKind.MODEL
                AdapterResolution.FAMILY_MATCH -> EarbudAdapterKind.FAMILY
                AdapterResolution.STANDARD -> EarbudAdapterKind.STANDARD
            }
            assertEquals(adapter.id, kind, descriptor.kind)
        }
        val models = BoseProductCatalog.products.map { requireNotNull(BoseBmapModelRegistry.model(it.productId)) }
        assertEquals(models.size, BoseBmapModelRegistry.definitions.size)
        assertEquals(models.size, models.distinctBy { it.config.modelId }.size)
        for (model in models) {
            val actual = model.definition.factory()
            assertEquals(model.formFactor, actual.formFactor)
            assertEquals(model.config.modelId, actual.id)
            assertEquals(model.miLinkCardPresentationId, actual.miLinkCardPresentationId)
        }
    }

    @Test
    fun metadataSelectionMatchesFreshCandidatesInOriginalOrder() {
        val registry = EarbudAdapterRegistry
        val initial = registry.probeGroups.flatMap { it.adapters }.map { it.id }.toSet()
        val candidates = registry.adapters.filter { it.id in initial }
        val names = candidates.map { it.displayName } + listOf(null, "LE_WH-1000XM4", "OnePlus Buds Pro 2",
            "Galaxy Buds2 Pro (A1B2)", "Unknown", "AirPods Pro", "WH-1000XM4")
        for (name in names) {
            val identity = EarbudIdentity(name, true)
            val first = candidates.firstOrNull { it.matches(identity) }
            for (disabled in listOf(emptySet(), setOfNotNull(first?.id))) {
                val expected = if (PlatformReservedHeadsetPolicy.reserves(identity)) null
                    else candidates.firstOrNull { it.id !in disabled && it.matches(identity) }
                assertEquals(name, expected?.id, registry.select(identity, disabled)?.id)
            }
        }
    }

    @Test
    fun choicesAlwaysCreateIndependentSessions() {
        val choice = requireNotNull(EarbudAdapterRegistry.select(EarbudIdentity("Galaxy Buds2 Pro", true)))
        assertNotSame(choice.create(), choice.create())
        assertNull(EarbudAdapterRegistry.select(EarbudIdentity("AirPods", true), forcedAdapterId = choice.id))
    }
}
