/*
 * Test suite for Reaching Definitions analysis.
 *
 * - 15 hand-verified unit tests covering chains, diamonds, loops, kills
 * - BFS oracle (exponential, correct by construction) for small inputs
 * - Naive round-robin fixed-point oracle (HashSets, no BitSet) for medium inputs
 * - 200 small + 50 medium randomized stress tests against oracles
 * - 2 performance benchmarks on large CFGs
 */

import java.io.BufferedReader
import java.io.StringReader

// -- Test harness -------------------------------------------------------------

fun solve(input: String): String {
    val reader = BufferedReader(StringReader(input))
    val cfg = parseCFG(reader)
    val reachingDefs = computeReachingDefs(cfg)
    return formatReachingDefs(cfg, reachingDefs)
}

fun parseOutput(output: String): Map<Int, Set<Int>> =
    output.trim().lines().filter { it.isNotBlank() }.associate { line ->
        val colonIdx = line.indexOf(':')
        val id = line.substring(0, colonIdx).trim().toInt()
        val rest = line.substring(colonIdx + 1).trim()
        id to if (rest.isEmpty()) emptySet() else rest.split("\\s+".toRegex()).map(String::toInt).toSet()
    }

// -- Shared test input model --------------------------------------------------

data class TestBlock(
    val id: Int,
    val defs: List<Pair<Int, Int>>,
)

data class TestCFG(
    val blocks: List<TestBlock>,
    val blockById: Map<Int, TestBlock>,
    val adjacency: Map<Int, List<Int>>,
    val edges: List<Pair<Int, Int>>,
    val entryId: Int,
    val varToDefs: Map<Int, Set<Int>>,
)

fun parseTestCFG(input: String): TestCFG {
    val lines = input.trim().lines()
    var idx = 0
    val (blockCount, edgeCount) = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)

    val blocks = mutableListOf<TestBlock>()
    repeat(blockCount) {
        val p = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        val numDefs = p[1]
        blocks.add(TestBlock(p[0], (0 until numDefs).map { i -> p[2 + i * 2] to p[3 + i * 2] }))
    }

    val adj = blocks.associate { it.id to mutableListOf<Int>() }.toMutableMap()
    val edges = mutableListOf<Pair<Int, Int>>()
    repeat(edgeCount) {
        val p = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        adj.getOrPut(p[0]) { mutableListOf() }.add(p[1])
        edges.add(p[0] to p[1])
    }

    val varToDefs = mutableMapOf<Int, MutableSet<Int>>()
    for (block in blocks) {
        for ((defId, varId) in block.defs) varToDefs.getOrPut(varId) { mutableSetOf() }.add(defId)
    }

    return TestCFG(blocks, blocks.associateBy { it.id }, adj, edges, lines[idx].trim().toInt(), varToDefs)
}

fun genOf(block: TestBlock): Set<Int> = block.defs.map { it.first }.toSet()

fun killOf(
    block: TestBlock,
    varToDefs: Map<Int, Set<Int>>,
): Set<Int> =
    buildSet {
        for ((defId, varId) in block.defs) {
            for (other in varToDefs[varId]!!) if (other != defId) add(other)
        }
    }

fun transfer(
    inSet: Set<Int>,
    block: TestBlock,
    varToDefs: Map<Int, Set<Int>>,
): Set<Int> = genOf(block) + (inSet - killOf(block, varToDefs))

// -- Random input generation --------------------------------------------------

fun generateCFGInput(
    rng: java.util.Random,
    blockCount: Int,
    numVars: Int,
    edgeTarget: Int,
    maxDefsPerBlock: Int,
): String {
    var nextDefId = 1
    val sb = StringBuilder()

    val blockLines =
        (1..blockCount).map { b ->
            val nDefs = rng.nextInt(maxDefsPerBlock + 1)
            val vars = (1..numVars).shuffled(rng).take(nDefs)
            val defParts = vars.flatMap { v -> listOf(nextDefId++, v) }
            "$b $nDefs ${defParts.joinToString(" ")}".trim()
        }

    val edgeSet = mutableSetOf<Pair<Int, Int>>()
    while (edgeSet.size < edgeTarget && edgeSet.size < blockCount * blockCount) {
        edgeSet.add((rng.nextInt(blockCount) + 1) to (rng.nextInt(blockCount) + 1))
    }

    sb.appendLine("$blockCount ${edgeSet.size}")
    blockLines.forEach { sb.appendLine(it) }
    edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
    sb.append(rng.nextInt(blockCount) + 1)
    return sb.toString()
}

// -- Oracle 1: BFS over (block, reachingSet) states ---------------------------

fun bruteForceOracle(input: String): Map<Int, Set<Int>> {
    val cfg = parseTestCFG(input)

    data class State(
        val blockId: Int,
        val reaching: Set<Int>,
    )

    val reachIn = cfg.blocks.associate { it.id to mutableSetOf<Int>() }.toMutableMap()
    val visited = mutableSetOf<State>()
    val queue = ArrayDeque<State>()
    State(cfg.entryId, emptySet()).also {
        visited.add(it)
        queue.add(it)
    }

    while (queue.isNotEmpty()) {
        val (blockId, reaching) = queue.removeFirst()
        reachIn[blockId]!!.addAll(reaching)

        val block = cfg.blockById[blockId]!!
        val outSet = genOf(block) + (reaching - killOf(block, cfg.varToDefs))

        for (next in cfg.adjacency[blockId] ?: emptyList()) {
            State(next, outSet).takeIf { it !in visited }?.also {
                visited.add(it)
                queue.add(it)
            }
        }
    }

    return reachIn.mapValues { it.value.toSet() }
}

// -- Oracle 2: Naive round-robin fixed-point ----------------------------------

fun naiveFixedPointOracle(input: String): Map<Int, Set<Int>> {
    val cfg = parseTestCFG(input)

    val reachIn = cfg.blocks.associate { it.id to mutableSetOf<Int>() }.toMutableMap()
    val reachOut = cfg.blocks.associate { it.id to mutableSetOf<Int>() }.toMutableMap()

    // Find reachable blocks from entry via BFS
    val reachable = mutableSetOf(cfg.entryId)
    val bfsQueue = ArrayDeque<Int>()
    bfsQueue.add(cfg.entryId)
    while (bfsQueue.isNotEmpty()) {
        val node = bfsQueue.removeFirst()
        for ((from, to) in cfg.edges) {
            if (from == node && to !in reachable) {
                reachable.add(to)
                bfsQueue.add(to)
            }
        }
    }

    // Initialize out(B) = gen(B) for reachable blocks
    for (block in cfg.blocks) {
        if (block.id in reachable) {
            reachOut[block.id] = transfer(emptySet(), block, cfg.varToDefs).toMutableSet()
        }
    }

    var changed = true
    while (changed) {
        changed = false
        for ((from, to) in cfg.edges) {
            val inTo = reachIn[to]!!
            val sizeBefore = inTo.size
            inTo.addAll(reachOut[from]!!)
            if (inTo.size != sizeBefore) {
                val newOut = transfer(inTo, cfg.blockById[to]!!, cfg.varToDefs).toMutableSet()
                if (newOut != reachOut[to]) {
                    reachOut[to] = newOut
                    changed = true
                }
            }
        }
    }

    return reachIn.mapValues { it.value.toSet() }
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
            println("  FAIL: $name — block $id\n    Solution: $s\n    BFS: $b\n    Naive: $n")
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
            println("  FAIL: $name — block $id\n    Solution: $s\n    Naive: $n")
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

    // d1(x) -> d2(y) -> d3(x). d3 kills d1.
    assertResult(
        "Linear chain, redefinition",
        "3 2\n1 1 1 10\n2 1 2 20\n3 1 3 10\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1, 2)),
    )

    // Block 1 defines x, block 2 redefines x, block 3 defines y. Block 4 merges both.
    assertResult(
        "Diamond with redefinition",
        "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 20\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1), 4 to setOf(1, 2, 3)),
    )

    // Two blocks both define x; cycling kills via back edge
    assertResult(
        "Simple loop, variable cycling",
        "2 2\n1 1 1 10\n2 1 2 10\n1 2\n2 1\n1",
        mapOf(1 to setOf(2), 2 to setOf(1)),
    )

    assertResult(
        "Pass-through block",
        "3 2\n1 1 1 10\n2 0\n3 1 2 20\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1)),
    )

    // Block 1: d1(x),d2(y). Block 2: d3(x). Block 3: d4(y).
    assertResult(
        "Multiple variables per block",
        "3 2\n1 2 1 10 2 20\n2 1 3 10\n3 1 4 20\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(1, 2), 3 to setOf(2, 3)),
    )

    assertResult(
        "Unreachable block",
        "3 1\n1 1 1 10\n2 1 2 20\n3 1 3 10\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to emptySet()),
    )

    assertResult("Self-loop on entry", "1 1\n1 1 1 10\n1 1\n1", mapOf(1 to setOf(1)))

    // All branches define same variable. Block 4 sees d2,d3 but not d1 (killed on both paths).
    assertResult(
        "If-then-else, same variable",
        "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 10\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1), 4 to setOf(2, 3)),
    )

    assertResult(
        "Sink block",
        "2 1\n1 1 1 10\n2 1 2 20\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(1)),
    )

    assertResult(
        "Chain, no kills",
        "4 3\n1 1 1 10\n2 1 2 20\n3 1 3 30\n4 1 4 40\n1 2\n2 3\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1, 2), 4 to setOf(1, 2, 3)),
    )

    // 3-block loop, all different vars — everything accumulates everywhere
    assertResult(
        "Loop, different variables",
        "3 3\n1 1 1 10\n2 1 2 20\n3 1 3 30\n1 2\n2 3\n3 1\n1",
        mapOf(1 to setOf(1, 2, 3), 2 to setOf(1, 2, 3), 3 to setOf(1, 2, 3)),
    )

    // 3-block loop, all same var — each block only sees predecessor's def
    assertResult(
        "Loop, same variable everywhere",
        "3 3\n1 1 1 10\n2 1 2 10\n3 1 3 10\n1 2\n2 3\n3 1\n1",
        mapOf(1 to setOf(3), 2 to setOf(1), 3 to setOf(2)),
    )

    // d3(var 10) reaches block 1, but block 1 redefines var 10, killing d3 before block 2
    assertResult(
        "Entry is not first listed block",
        "3 2\n1 1 1 10\n2 1 2 20\n3 1 3 10\n3 1\n1 2\n3",
        mapOf(1 to setOf(3), 2 to setOf(1), 3 to emptySet()),
    )

    assertResult(
        "Pass-through in loop",
        "3 3\n1 1 1 10\n2 0\n3 1 2 10\n1 2\n2 3\n3 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(1, 2), 3 to setOf(1, 2)),
    )

    // Diamond with asymmetric kills: left kills d1, right doesn't
    assertResult(
        "Diamond, asymmetric kills",
        "4 4\n1 2 1 10 2 20\n2 1 3 10\n3 1 4 30\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1, 2), 3 to setOf(1, 2), 4 to setOf(1, 2, 3, 4)),
    )
}

// -- Oracle cross-validation --------------------------------------------------

fun oracleCrossValidation() {
    println("\n── Oracle Cross-Validation ──")
    listOf(
        "Linear chain" to "3 2\n1 1 1 10\n2 1 2 20\n3 1 3 10\n1 2\n2 3\n1",
        "Diamond" to "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 20\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        "Simple loop" to "2 2\n1 1 1 10\n2 1 2 10\n1 2\n2 1\n1",
        "Pass-through" to "3 2\n1 1 1 10\n2 0\n3 1 2 20\n1 2\n2 3\n1",
        "Self-loop" to "1 1\n1 1 1 10\n1 1\n1",
        "If-then-else" to "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 10\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        "3-block loop" to "3 3\n1 1 1 10\n2 1 2 20\n3 1 3 30\n1 2\n2 3\n3 1\n1",
    ).forEach { (name, input) -> assertMatchesOracles("Oracle: $name", input) }
}

// -- Stress tests: small (both oracles) ---------------------------------------

fun stressTestSmall() {
    println("\n── Stress Tests: 200 small random CFGs ──")
    val rng = java.util.Random(42)
    for (t in 1..200) {
        val b = rng.nextInt(6) + 2
        val v = rng.nextInt(4) + 1
        val e = rng.nextInt((b * b).coerceAtMost(15)) + 1
        val maxDefs = rng.nextInt(v.coerceAtMost(3))
        assertMatchesOracles("Small #$t (B=$b V=$v)", generateCFGInput(rng, b, v, e, maxDefs))
    }
}

// -- Stress tests: medium (naive oracle) --------------------------------------

fun stressTestMedium() {
    println("\n── Stress Tests: 50 medium random CFGs ──")
    val rng = java.util.Random(123)
    for (t in 1..50) {
        val b = rng.nextInt(40) + 10
        val v = rng.nextInt(10) + 3
        val e = rng.nextInt(b * 3) + b
        val maxDefs = rng.nextInt(v.coerceAtMost(4))
        assertMatchesNaive("Medium #$t (B=$b V=$v)", generateCFGInput(rng, b, v, e, maxDefs))
    }
}

// -- Performance benchmarks ---------------------------------------------------

fun performanceTests() {
    println("\n── Performance ──")

    // Large sparse CFG
    val rng1 = java.util.Random(999)
    var input1 = generateCFGInput(rng1, 2000, 80, 6000, 3)
    var start = System.nanoTime()
    solve(input1)
    var ms = (System.nanoTime() - start) / 1_000_000
    println("  Large sparse (B=2000 E=6000 V=80) — ${ms}ms")
    if (ms < 10_000) {
        testsPassed++
        println("  PASS")
    } else {
        testsFailed++
        println("  FAIL")
    }

    // Dense cycle — worst-case propagation
    val rng2 = java.util.Random(555)
    val blockCount = 1500
    val numVars = 150
    var nextDefId = 1
    val sb = StringBuilder()
    sb.appendLine("$blockCount $blockCount")
    for (b in 1..blockCount) {
        val nDefs = rng2.nextInt(2) + 1
        val vars = (1..numVars).shuffled(rng2).take(nDefs)
        val defParts = vars.flatMap { v -> listOf(nextDefId++, v) }
        sb.appendLine("$b $nDefs ${defParts.joinToString(" ")}")
    }
    for (b in 1..blockCount) sb.appendLine("$b ${if (b < blockCount) b + 1 else 1}")
    sb.append("1")
    start = System.nanoTime()
    solve(sb.toString())
    ms = (System.nanoTime() - start) / 1_000_000
    println("  Dense cycle (B=1500 V=150) — ${ms}ms")
    if (ms < 10_000) {
        testsPassed++
        println("  PASS")
    } else {
        testsFailed++
        println("  FAIL")
    }
}

// -- Entry point --------------------------------------------------------------

fun main() {
    println("═══════════════════════════════════════════════════")
    println(" Reaching Definitions — Test Suite")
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
