package com.masira.mineside.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaypointLogicTest {
    private fun wp(
        id: Long,
        name: String,
        x: Double = 0.0,
        z: Double = 0.0,
        dim: String = "minecraft:overworld",
        group: String = "",
        set: String = "default",
        icon: String = "",
    ) = Waypoint(id, "w", dim, x, 64.0, z, name, 0xFFFFFFFF.toInt(), 0, icon, group, set, false)

    @Test
    fun mergeSetsKeepsDefaultKnownAndEnabledState() {
        val ways = listOf(wp(1, "A", set = "base"), wp(2, "B", set = "mines"))
        val existing = listOf(WaypointSet("mines", enabled = false))
        val sets = WaypointLogic.mergeSets(ways, existing, known = setOf("empty", "base"), disabled = setOf("base"))
        assertEquals(setOf("default", "base", "empty", "mines"), sets.map { it.name }.toSet())
        assertTrue(sets.first { it.name == "default" }.enabled)
        assertTrue(sets.first { it.name == "mines" }.enabled == false)
        assertFalse(sets.first { it.name == "base" }.enabled)
        assertTrue(sets.first { it.name == "empty" }.enabled)
    }

    @Test
    fun visibleWaypointsFiltersDimensionSetsAndQuery() {
        val all = listOf(
            wp(1, "Base", x = 10.0, z = 0.0, set = "base", group = "home"),
            wp(2, "Mine", x = 30.0, z = 0.0, set = "mines", group = "deep"),
            wp(3, "Nether", dim = "minecraft:the_nether"),
            wp(4, "Portail", x = 20.0, z = 0.0, set = "base", group = "travel"),
        )
        val sets = listOf(WaypointSet("base", true), WaypointSet("mines", false))
        val visible = WaypointLogic.visibleWaypoints(all, "minecraft:overworld", sets, "", 0)
        assertEquals(listOf("Base", "Portail"), visible.map { it.name })

        val bySearch = WaypointLogic.visibleWaypoints(all, "minecraft:overworld", sets, "travel", 0)
        assertEquals(listOf("Portail"), bySearch.map { it.name })

        val bySet = WaypointLogic.visibleWaypoints(all, "minecraft:overworld", sets, "base", 0)
        assertEquals(listOf("Base", "Portail"), bySet.map { it.name })
    }

    @Test
    fun visibleWaypointsSortOrders() {
        val all = listOf(
            wp(1, "Zed", x = 50.0, z = 0.0, group = "b"),
            wp(2, "Alpha", x = 10.0, z = 0.0, group = "c"),
            wp(3, "Mid", x = 30.0, z = 0.0, group = "a"),
        )
        val sets = emptyList<WaypointSet>()
        assertEquals(listOf("Alpha", "Mid", "Zed"), WaypointLogic.visibleWaypoints(all, "minecraft:overworld", sets, "", 0).map { it.name })
        assertEquals(listOf("Alpha", "Mid", "Zed"), WaypointLogic.visibleWaypoints(all, "minecraft:overworld", sets, "", 1, 0.0, 0.0).map { it.name })
        assertEquals(listOf("Mid", "Zed", "Alpha"), WaypointLogic.visibleWaypoints(all, "minecraft:overworld", sets, "", 2).map { it.name })
    }

    @Test
    fun mapWaypointsIncludesAutoAndExcludesDisabledSets() {
        val manual = listOf(wp(1, "Base", set = "base"), wp(2, "Hidden", set = "off"))
        val auto = listOf(wp(3, "Mort", set = "default", icon = "skull"))
        val sets = listOf(WaypointSet("base", true), WaypointSet("off", false))
        val out = WaypointLogic.mapWaypoints(manual, auto, "minecraft:overworld", sets)
        assertEquals(listOf("Base", "Mort"), out.map { it.name })
    }

    @Test
    fun distancesAndBearings() {
        val target = wp(1, "T", x = 3.0, z = 4.0)
        assertEquals(5.0, WaypointLogic.horizontalDistance(target, 0.0, 0.0), 1e-9)
        assertEquals(5.0, WaypointLogic.distance3D(target, 0.0, 64.0, 0.0), 1e-9)
        assertEquals("N", WaypointLogic.bearingLabel(0.0, 0.0, 0.0, -10.0))
        assertEquals("E", WaypointLogic.bearingLabel(0.0, 0.0, 10.0, 0.0))
        assertEquals("S", WaypointLogic.bearingLabel(0.0, 0.0, 0.0, 10.0))
        assertEquals("O", WaypointLogic.bearingLabel(0.0, 0.0, -10.0, 0.0))
        assertEquals("SE", WaypointLogic.bearingLabel(0.0, 0.0, 10.0, 10.0))
        assertEquals("-", WaypointLogic.bearingLabel(1.0, 2.0, 1.0, 2.0))
        // 0 rad = vers le haut de l'écran (nord, -Z).
        assertEquals(0f, WaypointLogic.screenAngleTo(0.0, 0.0, 0.0, -5.0), 1e-6f)
    }
}
