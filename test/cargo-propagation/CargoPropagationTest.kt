/*
 * Test suite for Railway Cargo Propagation.
 *
 * - 21 hand-verified unit tests covering every graph topology
 * - BFS oracle (exponential, correct by construction) for small inputs
 * - Naive round-robin fixed-point oracle (HashSets, no BitSet) for medium inputs
 * - 200 small + 50 medium randomized stress tests against oracles
 * - 3 performance benchmarks on large graphs
 */

import java.io.BufferedReader
import java.io.StringReader

// -- Test harness -------------------------------------------------------------

fun solve(input: String): String {
    val reader = BufferedReader(StringReader(input))
    val network = parseInput(reader)
    val arrivalSets = computeArrivalSets(network)
    return formatResults(network, arrivalSets)
}

fun parseOutput(output: String): Map<Int, Set<Int>> =
    output.trim().lines().filter { it.isNotBlank() }.associate { line ->
        val colonIdx = line.indexOf(':')
        val id = line.substring(0, colonIdx).trim().toInt()
        val rest = line.substring(colonIdx + 1).trim()
        id to if (rest.isEmpty()) emptySet() else rest.split("\\s+".toRegex()).map(String::toInt).toSet()
    }

// -- Shared test input model --------------------------------------------------

data class TestStation(
    val id: Int,
    val unload: Int,
    val load: Int,
)

data class TestNetwork(
    val stations: Map<Int, TestStation>,
    val adjacency: Map<Int, List<Int>>,
    val edges: List<Pair<Int, Int>>,
    val startId: Int,
)

fun parseTestInput(input: String): TestNetwork {
    val lines = input.trim().lines()
    var idx = 0
    val (stationCount, edgeCount) = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)

    val stations = mutableMapOf<Int, TestStation>()
    repeat(stationCount) {
        val p = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        stations[p[0]] = TestStation(p[0], p[1], p[2])
    }

    val adj = stations.keys.associateWith { mutableListOf<Int>() }.toMutableMap()
    val edges = mutableListOf<Pair<Int, Int>>()
    repeat(edgeCount) {
        val p = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        adj.getOrPut(p[0]) { mutableListOf() }.add(p[1])
        edges.add(p[0] to p[1])
    }

    return TestNetwork(stations, adj, edges, lines[idx].trim().toInt())
}

// -- Random input generation --------------------------------------------------

fun generateCargoInput(
    rng: java.util.Random,
    stationCount: Int,
    cargoTypes: Int,
    edgeTarget: Int,
): String {
    val cargoPool = (1..cargoTypes).toList()
    val sb = StringBuilder()

    val stationLines =
        (1..stationCount).map { s ->
            "$s ${cargoPool[rng.nextInt(cargoTypes)]} ${cargoPool[rng.nextInt(cargoTypes)]}"
        }

    val edgeSet = mutableSetOf<Pair<Int, Int>>()
    while (edgeSet.size < edgeTarget && edgeSet.size < stationCount * stationCount) {
        edgeSet.add((rng.nextInt(stationCount) + 1) to (rng.nextInt(stationCount) + 1))
    }

    sb.appendLine("$stationCount ${edgeSet.size}")
    stationLines.forEach { sb.appendLine(it) }
    edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
    sb.append(rng.nextInt(stationCount) + 1)
    return sb.toString()
}

// -- Oracle 1: BFS over (station, cargoSet) state space -----------------------

fun bruteForceOracle(input: String): Map<Int, Set<Int>> {
    val net = parseTestInput(input)

    data class State(
        val sid: Int,
        val cargo: Set<Int>,
    )

    val arrivalCargo =
        net.stations.keys
            .associateWith { mutableSetOf<Int>() }
            .toMutableMap()
    val visited = mutableSetOf<State>()
    val queue = ArrayDeque<State>()
    State(net.startId, emptySet()).also {
        visited.add(it)
        queue.add(it)
    }

    while (queue.isNotEmpty()) {
        val (sid, cargo) = queue.removeFirst()
        arrivalCargo[sid]!!.addAll(cargo)

        val st = net.stations[sid]!!
        val departed = (cargo - st.unload) + st.load

        for (next in net.adjacency[sid] ?: emptyList()) {
            State(next, departed).takeIf { it !in visited }?.also {
                visited.add(it)
                queue.add(it)
            }
        }
    }

    return arrivalCargo.mapValues { it.value.toSet() }
}

// -- Oracle 2: Naive round-robin fixed-point ----------------------------------

fun naiveFixedPointOracle(input: String): Map<Int, Set<Int>> {
    val net = parseTestInput(input)

    val arrive =
        net.stations.keys
            .associateWith { mutableSetOf<Int>() }
            .toMutableMap()
    val depart =
        net.stations.keys
            .associateWith { mutableSetOf<Int>() }
            .toMutableMap()

    depart[net.startId]!!.add(net.stations[net.startId]!!.load)

    var changed = true
    while (changed) {
        changed = false
        for ((from, to) in net.edges) {
            val arrTo = arrive[to]!!
            val sizeBefore = arrTo.size
            arrTo.addAll(depart[from]!!)

            if (arrTo.size != sizeBefore) {
                val st = net.stations[to]!!
                val newDep = (arrTo - st.unload) + st.load
                if (newDep != depart[to]) {
                    depart[to] = newDep.toMutableSet()
                    changed = true
                }
            }
        }
    }

    return arrive.mapValues { it.value.toSet() }
}

// -- Assertion helpers --------------------------------------------------------

var testsPassed = 0
var testsFailed = 0

fun assertResult(
    name: String,
    input: String,
    expected: Map<Int, Set<Int>>,
) {
    val actual = parseOutput(solve(input))
    if (actual == expected) {
        testsPassed++
        println("  PASS: $name")
    } else {
        testsFailed++
        println("  FAIL: $name\n    Expected: $expected\n    Actual:   $actual")
    }
}

fun assertMatchesOracles(
    name: String,
    input: String,
) {
    val sol = parseOutput(solve(input))
    val bf = bruteForceOracle(input)
    val nai = naiveFixedPointOracle(input)
    var ok = true
    for (id in (sol.keys + bf.keys + nai.keys)) {
        val s = sol[id] ?: emptySet()
        val b = bf[id] ?: emptySet()
        val n = nai[id] ?: emptySet()
        if (s != b || s != n) {
            ok = false
            testsFailed++
            println("  FAIL: $name — station $id\n    Solution: $s\n    BFS: $b\n    Naive: $n")
        }
    }
    if (ok) {
        testsPassed++
        println("  PASS: $name")
    }
}

fun assertMatchesNaive(
    name: String,
    input: String,
) {
    val sol = parseOutput(solve(input))
    val nai = naiveFixedPointOracle(input)
    var ok = true
    for (id in (sol.keys + nai.keys)) {
        val s = sol[id] ?: emptySet()
        val n = nai[id] ?: emptySet()
        if (s != n) {
            ok = false
            testsFailed++
            println("  FAIL: $name — station $id\n    Solution: $s\n    Naive: $n")
            break
        }
    }
    if (ok) {
        testsPassed++
        println("  PASS: $name")
    }
}

// -- Unit tests (hand-verified) -----------------------------------------------

fun unitTests() {
    println("\n── Unit Tests ──")

    assertResult("Single station, no edges", "1 0\n1 10 20\n1", mapOf(1 to emptySet()))
    assertResult("Self-loop", "1 1\n5 10 20\n5 5\n5", mapOf(5 to setOf(20)))
    assertResult("Self-loop, unload == load", "1 1\n1 7 7\n1 1\n1", mapOf(1 to setOf(7)))

    assertResult(
        "Two stations, linear",
        "2 1\n1 10 20\n2 20 30\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(20)),
    )

    // Cycle: cargo circulates, 10 gets killed at station 2 each time
    assertResult(
        "Two stations, cycle",
        "2 2\n1 5 10\n2 10 20\n1 2\n2 1\n1",
        mapOf(1 to setOf(20), 2 to setOf(10, 20)),
    )

    // Perfect swap cycle: each station kills what it receives
    assertResult(
        "Three-station cycle (clean swap)",
        "3 3\n1 10 20\n2 20 30\n3 30 10\n1 2\n2 3\n3 1\n1",
        mapOf(1 to setOf(10), 2 to setOf(20), 3 to setOf(30)),
    )

    // Diamond: two paths merge at station 4
    assertResult(
        "Diamond graph",
        "4 4\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1), 4 to setOf(1, 2, 3)),
    )

    assertResult(
        "Unreachable station",
        "3 1\n1 10 20\n2 10 30\n3 10 40\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(20), 3 to emptySet()),
    )

    assertResult(
        "Disconnected island",
        "4 2\n1 10 20\n2 10 30\n3 40 50\n4 50 60\n1 2\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(20), 3 to emptySet(), 4 to emptySet()),
    )

    assertResult(
        "Self-loops, accumulation",
        "2 3\n1 99 1\n2 99 2\n1 1\n1 2\n2 2\n1",
        mapOf(1 to setOf(1), 2 to setOf(1, 2)),
    )

    assertResult(
        "Cargo killed along chain",
        "3 2\n1 99 100\n2 100 200\n3 200 300\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(100), 3 to setOf(200)),
    )

    assertResult(
        "Cargo survives unload",
        "3 2\n1 99 100\n2 50 200\n3 50 300\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(100), 3 to setOf(100, 200)),
    )

    assertResult(
        "Long chain, accumulating",
        "5 4\n1 999 10\n2 999 20\n3 999 30\n4 999 40\n5 999 50\n1 2\n2 3\n3 4\n4 5\n1",
        mapOf(
            1 to emptySet(),
            2 to setOf(10),
            3 to setOf(10, 20),
            4 to setOf(10, 20, 30),
            5 to setOf(10, 20, 30, 40),
        ),
    )

    assertResult(
        "Cycle, full accumulation",
        "3 3\n1 999 10\n2 999 20\n3 999 30\n1 2\n2 3\n3 1\n1",
        mapOf(1 to setOf(10, 20, 30), 2 to setOf(10, 20, 30), 3 to setOf(10, 20, 30)),
    )

    assertResult(
        "Duplicate edges",
        "2 3\n1 99 10\n2 99 20\n1 2\n1 2\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(10)),
    )

    assertResult(
        "Large non-contiguous IDs",
        "3 2\n1000 999 500\n2000 999 600\n3000 999 700\n1000 2000\n2000 3000\n1000",
        mapOf(1000 to emptySet(), 2000 to setOf(500), 3000 to setOf(500, 600)),
    )

    // Back edge floods the cycle with cargo from all four stations
    assertResult(
        "Chain with back edge",
        "4 4\n1 99 10\n2 99 20\n3 99 30\n4 99 40\n1 2\n2 3\n3 4\n4 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(10, 20, 30, 40), 3 to setOf(10, 20, 30, 40), 4 to setOf(10, 20, 30, 40)),
    )

    assertResult(
        "Start not first listed",
        "3 2\n1 99 10\n2 99 20\n3 99 30\n3 1\n1 2\n3",
        mapOf(1 to setOf(30), 2 to setOf(10, 30), 3 to emptySet()),
    )

    assertResult(
        "Mutual kill cycle",
        "2 2\n1 99 42\n2 42 99\n1 2\n2 1\n1",
        mapOf(1 to setOf(99), 2 to setOf(42)),
    )

    assertResult(
        "Fan-out fan-in",
        "5 6\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n5 99 5\n1 2\n1 3\n1 4\n2 5\n3 5\n4 5\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1), 4 to setOf(1), 5 to setOf(1, 2, 3, 4)),
    )

    assertResult(
        "Same type everywhere",
        "3 2\n1 42 42\n2 42 42\n3 42 42\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(42), 3 to setOf(42)),
    )
}

// -- Oracle cross-validation --------------------------------------------------

fun oracleCrossValidation() {
    println("\n── Oracle Cross-Validation ──")
    listOf(
        "Self-loop" to "1 1\n1 10 20\n1 1\n1",
        "Two-cycle" to "2 2\n1 5 10\n2 10 20\n1 2\n2 1\n1",
        "Diamond" to "4 4\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n1 2\n1 3\n2 4\n3 4\n1",
        "Back edge" to "4 4\n1 99 10\n2 99 20\n3 99 30\n4 99 40\n1 2\n2 3\n3 4\n4 2\n1",
        "Fan-out/in" to "5 6\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n5 99 5\n1 2\n1 3\n1 4\n2 5\n3 5\n4 5\n1",
        "Mutual kill" to "2 2\n1 99 42\n2 42 99\n1 2\n2 1\n1",
        "Full accumulate" to "3 3\n1 999 10\n2 999 20\n3 999 30\n1 2\n2 3\n3 1\n1",
    ).forEach { (name, input) -> assertMatchesOracles("Oracle: $name", input) }
}

// -- Stress tests: small (both oracles) ---------------------------------------

fun stressTestSmall() {
    println("\n── Stress Tests: 200 small random graphs ──")
    val rng = java.util.Random(42)
    for (t in 1..200) {
        val s = rng.nextInt(6) + 2
        val c = rng.nextInt(6) + 2
        val e = rng.nextInt((s * s).coerceAtMost(15)) + 1
        assertMatchesOracles("Small #$t (S=$s C=$c)", generateCargoInput(rng, s, c, e))
    }
}

// -- Stress tests: medium (naive oracle) --------------------------------------

fun stressTestMedium() {
    println("\n── Stress Tests: 50 medium random graphs ──")
    val rng = java.util.Random(123)
    for (t in 1..50) {
        val s = rng.nextInt(50) + 10
        val c = rng.nextInt(20) + 5
        val e = rng.nextInt(s * 3) + s
        assertMatchesNaive("Medium #$t (S=$s C=$c)", generateCargoInput(rng, s, c, e))
    }
}

// -- Performance benchmarks ---------------------------------------------------

fun timedSolve(
    label: String,
    input: String,
    budget: Long = 10_000,
) {
    val start = System.nanoTime()
    solve(input)
    val ms = (System.nanoTime() - start) / 1_000_000
    println("  $label — ${ms}ms")
    if (ms < budget) {
        testsPassed++
        println("  PASS")
    } else {
        testsFailed++
        println("  FAIL (> ${budget}ms)")
    }
}

fun performanceTests() {
    println("\n── Performance ──")

    val rng1 = java.util.Random(999)
    timedSolve(
        "Large sparse (S=5000 E=15000 C=200)",
        generateCargoInput(rng1, 5000, 200, 15000),
    )

    // Dense graph: ~15% connectivity
    val rng2 = java.util.Random(777)
    val s2 = 200
    val c2 = 500
    val pool2 = (1..c2).toList()
    val sb2 = StringBuilder()
    val lines2 = (1..s2).map { "$it ${pool2[rng2.nextInt(c2)]} ${pool2[rng2.nextInt(c2)]}" }
    val edges2 = mutableListOf<Pair<Int, Int>>()
    for (i in 1..s2) for (j in 1..s2) if (i != j && rng2.nextDouble() < 0.15) edges2.add(i to j)
    sb2.appendLine("$s2 ${edges2.size}")
    lines2.forEach { sb2.appendLine(it) }
    edges2.forEach { (a, b) -> sb2.appendLine("$a $b") }
    sb2.append("1")
    timedSolve("Dense (S=200 E~6000 C=500)", sb2.toString())

    // Worst-case cycle: all cargo propagates everywhere
    val rng3 = java.util.Random(555)
    val s3 = 2000
    val c3 = 300
    val pool3 = (1..c3).toList()
    val sb3 = StringBuilder()
    sb3.appendLine("$s3 $s3")
    for (s in 1..s3) sb3.appendLine("$s 999999 ${pool3[rng3.nextInt(c3)]}")
    for (s in 1..s3) sb3.appendLine("$s ${if (s < s3) s + 1 else 1}")
    sb3.append("1")
    timedSolve("Worst-case cycle (S=2000 C=300)", sb3.toString())
}

// -- Entry point --------------------------------------------------------------

fun main() {
    println("═══════════════════════════════════════════════════")
    println(" Cargo Propagation — Test Suite")
    println("═══════════════════════════════════════════════════")

    unitTests()
    oracleCrossValidation()
    stressTestSmall()
    stressTestMedium()
    performanceTests()

    println("\n═══════════════════════════════════════════════════")
    if (testsFailed == 0) {
        println(" ALL $testsPassed TESTS PASSED")
    } else {
        println(" $testsPassed passed, $testsFailed FAILED")
    }
    println("═══════════════════════════════════════════════════")

    if (testsFailed > 0) kotlin.system.exitProcess(1)
}
