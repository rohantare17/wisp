package io.github.rohantare17.wisp

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Real walking routes vs straight lines (LIVE=1 only). Reported, never failing the build: the router is a free service. */
class WalkingLiveTest {
    @Test fun routed_walks() {
        assumeTrue(System.getenv("LIVE") == "1")
        // From the Dam: Centraal, plus a point across the IJ (a straight line, a long walk round).
        val from = 52.3731 to 4.8926
        val pts = listOf(52.3789 to 4.9003, 52.3840 to 4.9010, 52.3676 to 4.9041)
        Walking.prefetch(from.first, from.second, pts)
        val sb = StringBuilder("## Walking routes\n\n| Point | Straight | Routed |\n|---|---|---|\n")
        for (p in pts) {
            val s = Geo.distanceM(from.first, from.second, p.first, p.second)
            val r = Walking.routed(from.first, from.second, p.first, p.second)
            sb.append("| ${p.first},${p.second} | ${s.toInt()} m | ${r?.toInt()?.let { "$it m" } ?: "— (${Walking.lastError})"} |\n")
        }
        File("build/live-walking.md").writeText(sb.toString())
        println(sb)
    }
}
