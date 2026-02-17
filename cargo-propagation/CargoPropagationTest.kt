/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Comprehensive Test Suite for RailwayCargoPropagation
 * ═══════════════════════════════════════════════════════════════════════════════
 *
 * Structure:
 *   1. Hand-verified unit tests — 21 cases covering every graph topology and
 *      edge case: single station, linear chains, cycles, diamonds, fan-out/in,
 *      back edges, self-loops, unreachable nodes, cargo kill vs. survive,
 *      duplicate edges, non-contiguous IDs, etc.
 *
 *   2. Brute-force BFS oracle — explores every (station, cargoSet) state
 *      explicitly; exponential but correct by construction.  Used for small
 *      inputs (≤ 7 stations, ≤ 7 cargo types).
 *
 *   3. Naive round-robin fixed-point oracle — same math but implemented with
 *      HashSets and full-edge-scan per round (no worklist, no BitSet).
 *      Used for medium inputs where BFS would be too slow.
 *
 *   4. Randomized stress tests — 200 small random graphs cross-checked against
 *      both oracles; 50 medium random graphs against naive oracle.
 *
 *   5. Performance / scale tests — large sparse graph (5000 stations, 15000
 *      edges, 200 cargo types) and dense graph (200 stations, ~6000 edges,
 *      500 cargo types) with wall-clock timing.
 */

import java.io.BufferedReader
import java.io.StringReader

// ─────────────────────────────────────────────────────────────────────────────
// Test Harness — run the solution on a string input, parse the output
// ─────────────────────────────────────────────────────────────────────────────

/** Runs the main solution pipeline on [input] and returns the formatted output. */
fun solve(input: String): String {
    val reader = BufferedReader(StringReader(input))
    val network = parseInput(reader)
    val arrivalSets = computeArrivalSets(network)
    return formatResults(network, arrivalSets)
}

/** Parses the output format "stationId: c1 c2 ..." into a Map<stationId, Set<cargoId>>. */
fun parseOutput(output: String): Map<Int, Set<Int>> {
    val result = mutableMapOf<Int, Set<Int>>()
    for (line in output.trim().lines()) {
        if (line.isBlank()) continue
        val colonIdx = line.indexOf(':')
        val stationId = line.substring(0, colonIdx).trim().toInt()
        val cargoStr = line.substring(colonIdx + 1).trim()
        val cargoSet =
            if (cargoStr.isEmpty()) {
                emptySet()
            } else {
                cargoStr.split("\\s+".toRegex()).map(String::toInt).toSet()
            }
        result[stationId] = cargoSet
    }
    return result
}

// ─────────────────────────────────────────────────────────────────────────────
// Oracle 1 — Brute-force BFS over (station, cargoSet) state space
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Enumerates all reachable (station, cargoSet) pairs via BFS from the start
 * station. For each station, collects every cargo type that appears in any
 * arriving cargo set.
 *
 * This is an *independent* verification — it shares no code with the solution.
 * Complexity: O(S · 2^C · C) in the worst case, so use only for small inputs.
 */
fun bruteForceOracle(input: String): Map<Int, Set<Int>> {
    val lines = input.trim().lines()
    var idx = 0
    val header = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
    val S = header[0]
    val T = header[1]

    data class Station(
        val id: Int,
        val unload: Int,
        val load: Int,
    )
    val stations = mutableMapOf<Int, Station>()
    repeat(S) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        stations[parts[0]] = Station(parts[0], parts[1], parts[2])
    }

    val adjacency = mutableMapOf<Int, MutableList<Int>>()
    for (s in stations.keys) adjacency[s] = mutableListOf()
    repeat(T) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        adjacency.getOrPut(parts[0]) { mutableListOf() }.add(parts[1])
    }
    val startId = lines[idx].trim().toInt()

    // BFS state: (stationId, frozenCargoSet)
    data class State(
        val stationId: Int,
        val cargo: Set<Int>,
    )

    val arrivalCargo = mutableMapOf<Int, MutableSet<Int>>()
    for (s in stations.keys) arrivalCargo[s] = mutableSetOf()

    val visited = mutableSetOf<State>()
    val queue = ArrayDeque<State>()

    // A train originates at startId carrying nothing
    val initial = State(startId, emptySet())
    queue.add(initial)
    visited.add(initial)

    while (queue.isNotEmpty()) {
        val (sid, cargo) = queue.removeFirst()

        // Record every cargo type that arrives at this station
        arrivalCargo[sid]!!.addAll(cargo)

        // Process the station: unload then load
        val st = stations[sid]!!
        val departed = (cargo - st.unload) + st.load

        // Enqueue successors with the post-processing cargo set
        for (next in adjacency[sid] ?: emptyList()) {
            val ns = State(next, departed)
            if (ns !in visited) {
                visited.add(ns)
                queue.add(ns)
            }
        }
    }

    return arrivalCargo.mapValues { it.value.toSet() }
}

// ─────────────────────────────────────────────────────────────────────────────
// Oracle 2 — Naive round-robin fixed-point (HashSets, no worklist)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Computes the same fixed point as the solution but using plain HashSets and
 * scanning all edges every round.  Different code path, same mathematical
 * result — catches BitSet / index-mapping bugs in the solution.
 */
fun naiveFixedPointOracle(input: String): Map<Int, Set<Int>> {
    val lines = input.trim().lines()
    var idx = 0
    val header = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
    val S = header[0]
    val T = header[1]

    data class Station(
        val id: Int,
        val unload: Int,
        val load: Int,
    )
    val stationList = mutableListOf<Station>()
    repeat(S) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        stationList.add(Station(parts[0], parts[1], parts[2]))
    }
    val stationMap = stationList.associateBy { it.id }

    val edges = mutableListOf<Pair<Int, Int>>()
    repeat(T) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        edges.add(parts[0] to parts[1])
    }
    val startId = lines[idx].trim().toInt()

    // Arrival and departure sets for each station
    val arrive = mutableMapOf<Int, MutableSet<Int>>()
    val depart = mutableMapOf<Int, MutableSet<Int>>()
    for (s in stationList) {
        arrive[s.id] = mutableSetOf()
        depart[s.id] = mutableSetOf()
    }

    // Seed: start station departs with {load}
    val startSt = stationMap[startId]!!
    depart[startId]!!.add(startSt.load)

    // Iterate until convergence
    var changed = true
    while (changed) {
        changed = false
        for ((from, to) in edges) {
            val depFrom = depart[from]!!
            val arrTo = arrive[to]!!

            val sizeBefore = arrTo.size
            arrTo.addAll(depFrom)

            if (arrTo.size != sizeBefore) {
                // Recompute departure for 'to'
                val toSt = stationMap[to]!!
                val newDep = (arrTo - toSt.unload) + toSt.load
                if (newDep != depart[to]) {
                    depart[to] = newDep.toMutableSet()
                    changed = true
                }
            }
        }
    }

    return arrive.mapValues { it.value.toSet() }
}

// ─────────────────────────────────────────────────────────────────────────────
// Assertion Helpers
// ─────────────────────────────────────────────────────────────────────────────

var testsPassed = 0
var testsFailed = 0

/** Checks the solution output against a hand-verified expected map. */
fun assertResult(
    testName: String,
    input: String,
    expected: Map<Int, Set<Int>>,
) {
    val actual = parseOutput(solve(input))
    if (actual == expected) {
        testsPassed++
        println("  PASS: $testName")
    } else {
        testsFailed++
        println("  FAIL: $testName")
        println("    Expected: $expected")
        println("    Actual:   $actual")
    }
}

/** Checks that the solution, BFS oracle, and naive oracle all agree. */
fun assertMatchesOracles(
    testName: String,
    input: String,
) {
    val sol = parseOutput(solve(input))
    val bf = bruteForceOracle(input)
    val nai = naiveFixedPointOracle(input)

    var ok = true
    for (stationId in (sol.keys + bf.keys + nai.keys)) {
        val s = sol[stationId] ?: emptySet()
        val b = bf[stationId] ?: emptySet()
        val n = nai[stationId] ?: emptySet()
        if (s != b || s != n) {
            ok = false
            testsFailed++
            println("  FAIL: $testName — station $stationId")
            println("    Solution:    $s")
            println("    BruteForce:  $b")
            println("    NaiveFixPt:  $n")
        }
    }
    if (ok) {
        testsPassed++
        println("  PASS: $testName")
    }
}

/** Checks that the solution and naive oracle agree (skip BFS for larger inputs). */
fun assertMatchesNaive(
    testName: String,
    input: String,
) {
    val sol = parseOutput(solve(input))
    val nai = naiveFixedPointOracle(input)

    var ok = true
    for (stationId in (sol.keys + nai.keys)) {
        val s = sol[stationId] ?: emptySet()
        val n = nai[stationId] ?: emptySet()
        if (s != n) {
            ok = false
            testsFailed++
            println("  FAIL: $testName — station $stationId")
            println("    Solution:    $s")
            println("    NaiveFixPt:  $n")
            break
        }
    }
    if (ok) {
        testsPassed++
        println("  PASS: $testName")
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Unit Tests — 21 hand-verified cases
// ─────────────────────────────────────────────────────────────────────────────

fun unitTests() {
    println("\n── Unit Tests (hand-verified expected values) ──")

    // 1. Single station, no edges — arrive is empty (no route TO the start)
    assertResult(
        "01 Single station, no edges",
        "1 0\n1 10 20\n1",
        mapOf(1 to emptySet()),
    )

    // 2. Single station, self-loop — loops back carrying loaded cargo
    assertResult(
        "02 Single station, self-loop",
        "1 1\n5 10 20\n5 5\n5",
        mapOf(5 to setOf(20)),
    )

    // 3. Self-loop where unload == load — cargo reappears immediately
    assertResult(
        "03 Self-loop, unload == load",
        "1 1\n1 7 7\n1 1\n1",
        mapOf(1 to setOf(7)),
    )

    // 4. Two stations, single edge — straightforward forward propagation
    assertResult(
        "04 Two stations, linear",
        "2 1\n1 10 20\n2 20 30\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(20)),
    )

    // 5. Two stations, cycle — cargo circulates
    //    Start@1 → load 10, depart {10}
    //    Arrive@2 {10} → kill 10, load 20, depart {20}
    //    Arrive@1 {20} → kill 5 (noop), load 10, depart {20,10}
    //    Arrive@2 {10,20} → kill 10, load 20, depart {20}  — stable
    assertResult(
        "05 Two stations, cycle",
        "2 2\n1 5 10\n2 10 20\n1 2\n2 1\n1",
        mapOf(1 to setOf(20), 2 to setOf(10, 20)),
    )

    // 6. Three-station cycle with perfect swap (each kills predecessor's load)
    assertResult(
        "06 Three-station cycle (clean swap)",
        "3 3\n1 10 20\n2 20 30\n3 30 10\n1 2\n2 3\n3 1\n1",
        mapOf(1 to setOf(10), 2 to setOf(20), 3 to setOf(30)),
    )

    // 7. Diamond graph — two paths merge at station 4
    assertResult(
        "07 Diamond graph",
        "4 4\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1), 4 to setOf(1, 2, 3)),
    )

    // 8. One station unreachable from start
    assertResult(
        "08 Unreachable station",
        "3 1\n1 10 20\n2 10 30\n3 10 40\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(20), 3 to emptySet()),
    )

    // 9. Disconnected island of stations
    assertResult(
        "09 Disconnected island",
        "4 2\n1 10 20\n2 10 30\n3 40 50\n4 50 60\n1 2\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(20), 3 to emptySet(), 4 to emptySet()),
    )

    // 10. Self-loops that accumulate cargo across stations
    assertResult(
        "10 Self-loops, accumulation",
        "2 3\n1 99 1\n2 99 2\n1 1\n1 2\n2 2\n1",
        mapOf(1 to setOf(1), 2 to setOf(1, 2)),
    )

    // 11. Cargo killed by unload along a chain
    assertResult(
        "11 Cargo killed along chain",
        "3 2\n1 99 100\n2 100 200\n3 200 300\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(100), 3 to setOf(200)),
    )

    // 12. Cargo survives unload (unload targets a different type)
    assertResult(
        "12 Cargo survives unload",
        "3 2\n1 99 100\n2 50 200\n3 50 300\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(100), 3 to setOf(100, 200)),
    )

    // 13. Long chain — cargo accumulates at each step
    assertResult(
        "13 Long chain, accumulating",
        "5 4\n1 999 10\n2 999 20\n3 999 30\n4 999 40\n5 999 50\n1 2\n2 3\n3 4\n4 5\n1",
        mapOf(
            1 to emptySet(),
            2 to setOf(10),
            3 to setOf(10, 20),
            4 to setOf(10, 20, 30),
            5 to setOf(10, 20, 30, 40),
        ),
    )

    // 14. Cycle where nobody kills anything — everything accumulates then stabilizes
    assertResult(
        "14 Cycle, full accumulation",
        "3 3\n1 999 10\n2 999 20\n3 999 30\n1 2\n2 3\n3 1\n1",
        mapOf(1 to setOf(10, 20, 30), 2 to setOf(10, 20, 30), 3 to setOf(10, 20, 30)),
    )

    // 15. Duplicate edges between same pair — must be idempotent
    assertResult(
        "15 Duplicate edges",
        "2 3\n1 99 10\n2 99 20\n1 2\n1 2\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(10)),
    )

    // 16. Non-contiguous, large station and cargo IDs
    assertResult(
        "16 Large non-contiguous IDs",
        "3 2\n1000 999 500\n2000 999 600\n3000 999 700\n1000 2000\n2000 3000\n1000",
        mapOf(1000 to emptySet(), 2000 to setOf(500), 3000 to setOf(500, 600)),
    )

    // 17. Back edge creating a cycle in a longer chain
    //     Cargo from all four stations floods the cycle 2→3→4→2.
    assertResult(
        "17 Chain with back edge",
        "4 4\n1 99 10\n2 99 20\n3 99 30\n4 99 40\n1 2\n2 3\n3 4\n4 2\n1",
        mapOf(
            1 to emptySet(),
            2 to setOf(10, 20, 30, 40),
            3 to setOf(10, 20, 30, 40),
            4 to setOf(10, 20, 30, 40),
        ),
    )

    // 18. Start station is not the first listed
    assertResult(
        "18 Start not first listed",
        "3 2\n1 99 10\n2 99 20\n3 99 30\n3 1\n1 2\n3",
        mapOf(1 to setOf(30), 2 to setOf(10, 30), 3 to emptySet()),
    )

    // 19. Cycle where each station kills what the other loaded
    assertResult(
        "19 Mutual kill cycle",
        "2 2\n1 99 42\n2 42 99\n1 2\n2 1\n1",
        mapOf(1 to setOf(99), 2 to setOf(42)),
    )

    // 20. Fan-out then fan-in — 1 → {2,3,4} → 5
    assertResult(
        "20 Fan-out fan-in",
        "5 6\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n5 99 5\n1 2\n1 3\n1 4\n2 5\n3 5\n4 5\n1",
        mapOf(
            1 to emptySet(),
            2 to setOf(1),
            3 to setOf(1),
            4 to setOf(1),
            5 to setOf(1, 2, 3, 4),
        ),
    )

    // 21. All stations unload and load the same type
    assertResult(
        "21 Same type everywhere",
        "3 2\n1 42 42\n2 42 42\n3 42 42\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(42), 3 to setOf(42)),
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Oracle Cross-Validation on Handcrafted Inputs
// ─────────────────────────────────────────────────────────────────────────────

fun oracleCrossValidation() {
    println("\n── Oracle Cross-Validation (handcrafted inputs) ──")

    val cases =
        listOf(
            "Self-loop" to "1 1\n1 10 20\n1 1\n1",
            "Two-cycle" to "2 2\n1 5 10\n2 10 20\n1 2\n2 1\n1",
            "Diamond" to "4 4\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n1 2\n1 3\n2 4\n3 4\n1",
            "Back edge" to "4 4\n1 99 10\n2 99 20\n3 99 30\n4 99 40\n1 2\n2 3\n3 4\n4 2\n1",
            "Fan-out/in" to "5 6\n1 99 1\n2 99 2\n3 99 3\n4 99 4\n5 99 5\n1 2\n1 3\n1 4\n2 5\n3 5\n4 5\n1",
            "Mutual kill" to "2 2\n1 99 42\n2 42 99\n1 2\n2 1\n1",
            "Full accumulate" to "3 3\n1 999 10\n2 999 20\n3 999 30\n1 2\n2 3\n3 1\n1",
        )
    for ((name, input) in cases) {
        assertMatchesOracles("Oracle: $name", input)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Randomized Stress Tests — Small (BFS + Naive oracles)
// ─────────────────────────────────────────────────────────────────────────────

fun stressTestSmall() {
    println("\n── Stress Tests: 200 small random graphs (BFS + Naive oracles) ──")
    val rng = java.util.Random(42)

    for (t in 1..200) {
        val S = rng.nextInt(6) + 2 // 2..7 stations
        val maxEdges = (S * S).coerceAtMost(15)
        val T = rng.nextInt(maxEdges) + 1
        val C = rng.nextInt(6) + 2 // 2..7 cargo types
        val cargoPool = (1..C).toList()

        val sb = StringBuilder()

        // Stations
        val stationLines =
            (1..S).map { s ->
                val u = cargoPool[rng.nextInt(C)]
                val l = cargoPool[rng.nextInt(C)]
                "$s $u $l"
            }

        // Edges (deduplicated)
        val edgeSet = mutableSetOf<Pair<Int, Int>>()
        while (edgeSet.size < T && edgeSet.size < S * S) {
            edgeSet.add((rng.nextInt(S) + 1) to (rng.nextInt(S) + 1))
        }

        sb.appendLine("$S ${edgeSet.size}")
        stationLines.forEach { sb.appendLine(it) }
        edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
        val start = rng.nextInt(S) + 1
        sb.append(start)

        assertMatchesOracles("Small #$t (S=$S T=${edgeSet.size} C=$C start=$start)", sb.toString())
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Randomized Stress Tests — Medium (Naive oracle only)
// ─────────────────────────────────────────────────────────────────────────────

fun stressTestMedium() {
    println("\n── Stress Tests: 50 medium random graphs (Naive oracle) ──")
    val rng = java.util.Random(123)

    for (t in 1..50) {
        val S = rng.nextInt(50) + 10 // 10..59
        val T = rng.nextInt(S * 3) + S // S .. 4S
        val C = rng.nextInt(20) + 5 // 5..24
        val cargoPool = (1..C).toList()

        val sb = StringBuilder()
        val stationLines =
            (1..S).map { s ->
                val u = cargoPool[rng.nextInt(C)]
                val l = cargoPool[rng.nextInt(C)]
                "$s $u $l"
            }

        val edgeSet = mutableSetOf<Pair<Int, Int>>()
        while (edgeSet.size < T && edgeSet.size < S * S) {
            edgeSet.add((rng.nextInt(S) + 1) to (rng.nextInt(S) + 1))
        }

        sb.appendLine("$S ${edgeSet.size}")
        stationLines.forEach { sb.appendLine(it) }
        edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
        val start = rng.nextInt(S) + 1
        sb.append(start)

        assertMatchesNaive("Medium #$t (S=$S T=${edgeSet.size} C=$C)", sb.toString())
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Performance / Scale Tests
// ─────────────────────────────────────────────────────────────────────────────

fun performanceTestLargeSparse() {
    println("\n── Performance: large sparse graph ──")
    val rng = java.util.Random(999)
    val S = 5_000
    val C = 200
    val cargoPool = (1..C).toList()

    val sb = StringBuilder()
    val stationLines =
        (1..S).map { s ->
            "$s ${cargoPool[rng.nextInt(C)]} ${cargoPool[rng.nextInt(C)]}"
        }

    val edgeSet = mutableSetOf<Pair<Int, Int>>()
    while (edgeSet.size < 15_000) {
        edgeSet.add((rng.nextInt(S) + 1) to (rng.nextInt(S) + 1))
    }

    sb.appendLine("$S ${edgeSet.size}")
    stationLines.forEach { sb.appendLine(it) }
    edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
    sb.append("1")

    val start = System.nanoTime()
    val output = solve(sb.toString())
    val ms = (System.nanoTime() - start) / 1_000_000

    val parsed = parseOutput(output)
    val nonEmpty = parsed.count { it.value.isNotEmpty() }
    println("  S=$S  T=${edgeSet.size}  C=$C")
    println("  Stations with cargo: $nonEmpty / $S")
    println("  Time: ${ms}ms")
    if (ms < 10_000) {
        testsPassed++
        println("  PASS (< 10s)")
    } else {
        testsFailed++
        println("  FAIL (${ms}ms > 10s budget)")
    }
}

fun performanceTestDense() {
    println("\n── Performance: dense graph, many cargo types ──")
    val rng = java.util.Random(777)
    val S = 200
    val C = 500
    val cargoPool = (1..C).toList()

    val sb = StringBuilder()
    val stationLines =
        (1..S).map { s ->
            "$s ${cargoPool[rng.nextInt(C)]} ${cargoPool[rng.nextInt(C)]}"
        }

    // ~15% connectivity ≈ 0.15 * 200 * 199 ≈ 5970 edges
    val edges = mutableListOf<Pair<Int, Int>>()
    for (i in 1..S) {
        for (j in 1..S) {
            if (i != j && rng.nextDouble() < 0.15) edges.add(i to j)
        }
    }

    sb.appendLine("$S ${edges.size}")
    stationLines.forEach { sb.appendLine(it) }
    edges.forEach { (a, b) -> sb.appendLine("$a $b") }
    sb.append("1")

    val start = System.nanoTime()
    val output = solve(sb.toString())
    val ms = (System.nanoTime() - start) / 1_000_000

    println("  S=$S  T=${edges.size}  C=$C")
    println("  Time: ${ms}ms")
    if (ms < 10_000) {
        testsPassed++
        println("  PASS (< 10s)")
    } else {
        testsFailed++
        println("  FAIL (${ms}ms > 10s budget)")
    }
}

fun performanceTestWorstCaseCycle() {
    println("\n── Performance: worst-case cycle (all cargo propagates everywhere) ──")
    val S = 2_000
    val C = 300
    val cargoPool = (1..C).toList()
    val rng = java.util.Random(555)

    val sb = StringBuilder()

    // Big cycle: 1→2→3→…→S→1, no station kills any useful cargo
    sb.appendLine("$S $S")
    for (s in 1..S) {
        sb.appendLine("$s 999999 ${cargoPool[rng.nextInt(C)]}")
    }
    for (s in 1..S) {
        val next = if (s < S) s + 1 else 1
        sb.appendLine("$s $next")
    }
    sb.append("1")

    val start = System.nanoTime()
    val output = solve(sb.toString())
    val ms = (System.nanoTime() - start) / 1_000_000

    val parsed = parseOutput(output)
    // In a full cycle with no kills, every station should see all loaded cargo types
    val allLoaded = parsed.values.fold(emptySet<Int>()) { acc, s -> acc + s }
    println("  S=$S  T=$S (cycle)  C=$C")
    println("  Distinct cargo types propagated: ${allLoaded.size}")
    println("  Time: ${ms}ms")
    if (ms < 10_000) {
        testsPassed++
        println("  PASS (< 10s)")
    } else {
        testsFailed++
        println("  FAIL (${ms}ms > 10s budget)")
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Entry Point
// ─────────────────────────────────────────────────────────────────────────────

fun main() {
    println("═══════════════════════════════════════════════════════════")
    println(" Railway Cargo Propagation — Comprehensive Test Suite")
    println("═══════════════════════════════════════════════════════════")

    unitTests()
    oracleCrossValidation()
    stressTestSmall()
    stressTestMedium()
    performanceTestLargeSparse()
    performanceTestDense()
    performanceTestWorstCaseCycle()

    println("\n═══════════════════════════════════════════════════════════")
    if (testsFailed == 0) {
        println(" ALL $testsPassed TESTS PASSED")
    } else {
        println(" $testsPassed passed, $testsFailed FAILED")
    }
    println("═══════════════════════════════════════════════════════════")

    if (testsFailed > 0) kotlin.system.exitProcess(1)
}
