package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.support.ParityVectors
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Runs `fixtures/parity/strategy.json` (the generated default, areas and home dashboards), shared with `DefaultDashboardTests.swift`. */
class ParityStrategyTest {
    @Test fun strategy() {
        val v = ParityVectors.load("strategy")
        assertTrue(v.cases.isNotEmpty())
        val failures = v.cases.mapNotNull { c ->
            val actual = when (c.fn) {
                "generate" -> DefaultDashboard.generate(c.input)
                "areas" -> AreaStrategies.areas(c.input)
                "home" -> AreaStrategies.home(c.input)
                "compare" -> json(DefaultDashboard.compare(c.input["a"].string ?: "", c.input["b"].string ?: ""))
                else -> error("unknown fn ${c.fn}")
            }
            if (ParityVectors.equal(actual, c.expected, c.tolerance)) null else "${c.name} [${c.fn}]: expected ${c.expected}, got $actual"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
