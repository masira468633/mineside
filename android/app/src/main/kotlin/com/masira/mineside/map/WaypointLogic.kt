package com.masira.mineside.map

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** Logique pure des waypoints (filtres, tri, sets, distance, direction) — testable sans Android. */
object WaypointLogic {
    /** Reconstruit la liste des sets (default + connus + existants + utilisés par les waypoints) en gardant l'état actif. */
    fun mergeSets(
        ways: List<Waypoint>,
        existing: List<WaypointSet>,
        known: Set<String> = emptySet(),
        disabled: Set<String> = emptySet(),
    ): List<WaypointSet> {
        val prev = existing.associate { it.name to it.enabled }
        val names = LinkedHashSet<String>()
        names += "default"
        known.filterTo(names) { it.isNotBlank() }
        existing.forEach { names += it.name }
        ways.forEach { if (it.setName.isNotBlank()) names += it.setName }
        return names.filter { it.isNotBlank() }.map { name ->
            WaypointSet(name, prev[name] ?: (name !in disabled))
        }
    }

    fun disabledSetNames(sets: List<WaypointSet>): Set<String> =
        sets.filterNot { it.enabled }.map { it.name }.toSet()

    /** Filtre (dimension, sets actifs, recherche) et tri (0 nom, 1 distance, 2 groupe) de la liste des waypoints. */
    fun visibleWaypoints(
        all: List<Waypoint>,
        dimension: String,
        sets: List<WaypointSet>,
        search: String = "",
        sort: Int = 0,
        playerX: Double? = null,
        playerZ: Double? = null,
    ): List<Waypoint> {
        val disabled = disabledSetNames(sets)
        val q = search.trim().lowercase(Locale.ROOT)
        val filtered = all.asSequence()
            .filter { it.dimension == dimension && it.setName !in disabled }
            .filter { wp ->
                q.isEmpty() || wp.name.lowercase(Locale.ROOT).contains(q) ||
                    wp.group.lowercase(Locale.ROOT).contains(q) ||
                    wp.setName.lowercase(Locale.ROOT).contains(q)
            }
            .toList()
        return when (sort) {
            1 -> filtered.sortedWith(
                compareBy<Waypoint> { wp ->
                    if (playerX != null && playerZ != null) dist2(wp, playerX, playerZ) else Double.MAX_VALUE
                }.thenBy { it.name.lowercase(Locale.ROOT) },
            )
            2 -> filtered.sortedWith(
                compareBy({ it.group.lowercase(Locale.ROOT) }, { it.name.lowercase(Locale.ROOT) }),
            )
            else -> filtered.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
    }

    /** Waypoints affichés sur la carte (dimension + sets actifs) : manuels puis points automatiques. */
    fun mapWaypoints(
        waypoints: List<Waypoint>,
        autoMarks: List<Waypoint>,
        dimension: String,
        sets: List<WaypointSet>,
    ): List<Waypoint> {
        val disabled = disabledSetNames(sets)
        return waypoints.filter { it.dimension == dimension && it.setName !in disabled } +
            autoMarks.filter { it.dimension == dimension && it.setName !in disabled }
    }

    fun dist2(wp: Waypoint, x: Double, z: Double): Double {
        val dx = wp.x - x
        val dz = wp.z - z
        return dx * dx + dz * dz
    }

    fun horizontalDistance(wp: Waypoint, x: Double, z: Double): Double = sqrt(dist2(wp, x, z))

    fun distance3D(wp: Waypoint, x: Double, y: Double, z: Double): Double {
        val dx = wp.x - x
        val dy = wp.y - y
        val dz = wp.z - z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Direction cardinale de (fromX, fromZ) vers (toX, toZ) : N = -Z, E = +X. */
    fun bearingLabel(fromX: Double, fromZ: Double, toX: Double, toZ: Double): String {
        val dx = toX - fromX
        val dz = toZ - fromZ
        if (abs(dx) < 1e-6 && abs(dz) < 1e-6) return "-"
        val bearing = Math.toDegrees(atan2(dx, -dz))
        val idx = ((((bearing % 360.0) + 360.0) % 360.0 + 22.5) / 45.0).toInt() % 8
        return CARDINALS[idx]
    }

    /** Angle (radians, 0 = haut de l'écran) d'une flèche pointant de A vers B sur la carte (x = est, y = +Z). */
    fun screenAngleTo(fromX: Double, fromZ: Double, toX: Double, toZ: Double): Float =
        atan2((toX - fromX).toFloat(), (-(toZ - fromZ)).toFloat())

    private val CARDINALS = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
}
