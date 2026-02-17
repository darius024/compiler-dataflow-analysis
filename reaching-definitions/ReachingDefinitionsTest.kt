/*
 * Test suite for Reaching Definitions analysis.
 *
 * Structure:
 *   - Hand-verified unit tests covering chains, diamonds, loops, unreachable
 *     blocks, pass-through blocks, multiple variables, and kill semantics.
 *   - Brute-force BFS oracle (exponential but independent verification).
 *   - Naive round-robin fixed-point oracle (same math, different implementation).
 *   - Randomized stress tests comparing the solution against both oracles.
 *   - Performance / scale tests.
 */

import java.io.BufferedReader
import java.io.StringReader

// ---------------------------------------------------------------------------
// Test harness
// ---------------------------------------------------------------------------

/** Runs the solution pipeline on an input string and returns the output. */
fun solve(input: String): String {
    val reader = BufferedReader(StringReader(input))
    val cfg = parseCFG(reader)
    val reachingDefs = computeReachingDefs(cfg)
    return formatReachingDefs(cfg, reachingDefs)
}

/** Parses the output format "blockId: d1 d2 ..." into a map. */
fun parseOutput(output: String): Map<Int, Set<Int>> {
    val result = mutableMapOf<Int, Set<Int>>()
    for (line in output.trim().lines()) {
        if (line.isBlank()) continue
        val colonIdx = line.indexOf(':')
        val blockId = line.substring(0, colonIdx).trim().toInt()
        val defStr = line.substring(colonIdx + 1).trim()
        val defSet =
            if (defStr.isEmpty()) {
                emptySet()
            } else {
                defStr.split("\\s+".toRegex()).map(String::toInt).toSet()
            }
        result[blockId] = defSet
    }
    return result
}

// ---------------------------------------------------------------------------
// Oracle 1: Brute-force BFS over (block, reachingSet) states
// ---------------------------------------------------------------------------

fun bruteForceOracle(input: String): Map<Int, Set<Int>> {
    val lines = input.trim().lines()
    var idx = 0
    val header = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
    val blockCount = header[0]
    val edgeCount = header[1]

    data class BlockDef(
        val id: Int,
        val defs: List<Pair<Int, Int>>,
    )

    val rawBlocks = mutableListOf<BlockDef>()
    repeat(blockCount) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        val numDefs = parts[1]
        val defs = (0 until numDefs).map { i -> parts[2 + i * 2] to parts[3 + i * 2] }
        rawBlocks.add(BlockDef(parts[0], defs))
    }

    val adjacency = mutableMapOf<Int, MutableList<Int>>()
    for (block in rawBlocks) adjacency[block.id] = mutableListOf()
    repeat(edgeCount) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        adjacency.getOrPut(parts[0]) { mutableListOf() }.add(parts[1])
    }

    val entryId = lines[idx].trim().toInt()

    // Precompute gen and kill using plain sets
    val blockById = rawBlocks.associateBy { it.id }

    val varToDefs = mutableMapOf<Int, MutableSet<Int>>()
    for (block in rawBlocks) {
        for ((defId, varId) in block.defs) {
            varToDefs.getOrPut(varId) { mutableSetOf() }.add(defId)
        }
    }

    fun genOf(block: BlockDef): Set<Int> = block.defs.map { it.first }.toSet()

    fun killOf(block: BlockDef): Set<Int> {
        val killed = mutableSetOf<Int>()
        for ((defId, varId) in block.defs) {
            for (otherDef in varToDefs[varId]!!) {
                if (otherDef != defId) killed.add(otherDef)
            }
        }
        return killed
    }

    // BFS over (blockId, frozenReachingSet) states
    data class State(
        val blockId: Int,
        val reaching: Set<Int>,
    )

    val reachIn = mutableMapOf<Int, MutableSet<Int>>()
    for (block in rawBlocks) reachIn[block.id] = mutableSetOf()

    val visited = mutableSetOf<State>()
    val queue = ArrayDeque<State>()

    val initial = State(entryId, emptySet())
    queue.add(initial)
    visited.add(initial)

    while (queue.isNotEmpty()) {
        val (blockId, reaching) = queue.removeFirst()

        // Record reaching definitions at this block's entry
        reachIn[blockId]!!.addAll(reaching)

        // Compute out = gen ∪ (reaching \ kill)
        val block = blockById[blockId]!!
        val gen = genOf(block)
        val kill = killOf(block)
        val outSet = gen + (reaching - kill)

        for (next in adjacency[blockId] ?: emptyList()) {
            val ns = State(next, outSet)
            if (ns !in visited) {
                visited.add(ns)
                queue.add(ns)
            }
        }
    }

    return reachIn.mapValues { it.value.toSet() }
}

// ---------------------------------------------------------------------------
// Oracle 2: Naive round-robin fixed-point iteration
// ---------------------------------------------------------------------------

fun naiveFixedPointOracle(input: String): Map<Int, Set<Int>> {
    val lines = input.trim().lines()
    var idx = 0
    val header = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
    val blockCount = header[0]
    val edgeCount = header[1]

    data class BlockDef(
        val id: Int,
        val defs: List<Pair<Int, Int>>,
    )

    val rawBlocks = mutableListOf<BlockDef>()
    repeat(blockCount) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        val numDefs = parts[1]
        val defs = (0 until numDefs).map { i -> parts[2 + i * 2] to parts[3 + i * 2] }
        rawBlocks.add(BlockDef(parts[0], defs))
    }

    val edges = mutableListOf<Pair<Int, Int>>()
    repeat(edgeCount) {
        val parts = lines[idx++].trim().split("\\s+".toRegex()).map(String::toInt)
        edges.add(parts[0] to parts[1])
    }

    val entryId = lines[idx].trim().toInt()
    val blockById = rawBlocks.associateBy { it.id }

    val varToDefs = mutableMapOf<Int, MutableSet<Int>>()
    for (block in rawBlocks) {
        for ((defId, varId) in block.defs) {
            varToDefs.getOrPut(varId) { mutableSetOf() }.add(defId)
        }
    }

    fun genOf(block: BlockDef): Set<Int> = block.defs.map { it.first }.toSet()

    fun killOf(block: BlockDef): Set<Int> {
        val killed = mutableSetOf<Int>()
        for ((defId, varId) in block.defs) {
            for (otherDef in varToDefs[varId]!!) {
                if (otherDef != defId) killed.add(otherDef)
            }
        }
        return killed
    }

    fun transfer(
        inSet: Set<Int>,
        block: BlockDef,
    ): Set<Int> = genOf(block) + (inSet - killOf(block))

    val reachIn = mutableMapOf<Int, MutableSet<Int>>()
    val reachOut = mutableMapOf<Int, MutableSet<Int>>()
    for (block in rawBlocks) {
        reachIn[block.id] = mutableSetOf()
        reachOut[block.id] = mutableSetOf()
    }

    // Find reachable blocks from entry via BFS
    val reachableIds = mutableSetOf(entryId)
    val bfsQueue = ArrayDeque<Int>()
    bfsQueue.add(entryId)
    while (bfsQueue.isNotEmpty()) {
        val node = bfsQueue.removeFirst()
        for ((from, to) in edges) {
            if (from == node && to !in reachableIds) {
                reachableIds.add(to)
                bfsQueue.add(to)
            }
        }
    }

    // Initialize out(B) = gen(B) for all reachable blocks
    for (block in rawBlocks) {
        if (block.id in reachableIds) {
            reachOut[block.id] = transfer(emptySet(), block).toMutableSet()
        }
    }

    var changed = true
    while (changed) {
        changed = false
        for ((from, to) in edges) {
            val outFrom = reachOut[from]!!
            val inTo = reachIn[to]!!

            val sizeBefore = inTo.size
            inTo.addAll(outFrom)

            if (inTo.size != sizeBefore) {
                val newOut = transfer(inTo, blockById[to]!!).toMutableSet()
                if (newOut != reachOut[to]) {
                    reachOut[to] = newOut
                    changed = true
                }
            }
        }
    }

    return reachIn.mapValues { it.value.toSet() }
}

// ---------------------------------------------------------------------------
// Assertion helpers
// ---------------------------------------------------------------------------

var testsPassed = 0
var testsFailed = 0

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

fun assertMatchesOracles(
    testName: String,
    input: String,
) {
    val sol = parseOutput(solve(input))
    val bf = bruteForceOracle(input)
    val nai = naiveFixedPointOracle(input)

    var ok = true
    for (blockId in (sol.keys + bf.keys + nai.keys)) {
        val s = sol[blockId] ?: emptySet()
        val b = bf[blockId] ?: emptySet()
        val n = nai[blockId] ?: emptySet()
        if (s != b || s != n) {
            ok = false
            testsFailed++
            println("  FAIL: $testName — block $blockId")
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

fun assertMatchesNaive(
    testName: String,
    input: String,
) {
    val sol = parseOutput(solve(input))
    val nai = naiveFixedPointOracle(input)

    var ok = true
    for (blockId in (sol.keys + nai.keys)) {
        val s = sol[blockId] ?: emptySet()
        val n = nai[blockId] ?: emptySet()
        if (s != n) {
            ok = false
            testsFailed++
            println("  FAIL: $testName — block $blockId")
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

// ---------------------------------------------------------------------------
// Unit tests (hand-verified)
// ---------------------------------------------------------------------------

fun unitTests() {
    println("\n── Unit Tests (hand-verified expected values) ──")

    // 1. Linear chain: d1(x) -> d2(y) -> d3(x). d3 kills d1.
    assertResult(
        "01 Linear chain, variable redefinition",
        "3 2\n1 1 1 10\n2 1 2 20\n3 1 3 10\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1, 2)),
    )

    // 2. Diamond: block 1 defines x, block 2 redefines x, block 3 defines y.
    //    Block 4 sees d2 from left path and (d1,d3) from right path.
    assertResult(
        "02 Diamond with redefinition",
        "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 20\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1), 4 to setOf(1, 2, 3)),
    )

    // 3. Simple loop: two blocks both define x, cycling kills.
    //    reachIn(1)={d2} (from back edge), reachIn(2)={d1}
    assertResult(
        "03 Simple loop with variable cycling",
        "2 2\n1 1 1 10\n2 1 2 10\n1 2\n2 1\n1",
        mapOf(1 to setOf(2), 2 to setOf(1)),
    )

    // 4. Pass-through block (no definitions): forwards everything unchanged
    assertResult(
        "04 Pass-through block",
        "3 2\n1 1 1 10\n2 0\n3 1 2 20\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1)),
    )

    // 5. Multiple variables in one block
    //    Block 1: d1(x), d2(y). Block 2: d3(x). Block 3: d4(y).
    //    kill(1)={d3,d4}, kill(2)={d1}, kill(3)={d2}
    assertResult(
        "05 Multiple variables per block",
        "3 2\n1 2 1 10 2 20\n2 1 3 10\n3 1 4 20\n1 2\n2 3\n1",
        mapOf(1 to emptySet(), 2 to setOf(1, 2), 3 to setOf(2, 3)),
    )

    // 6. Unreachable block: never receives any definitions
    assertResult(
        "06 Unreachable block",
        "3 1\n1 1 1 10\n2 1 2 20\n3 1 3 10\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to emptySet()),
    )

    // 7. Self-loop: entry block loops to itself, sees its own gen via back edge
    assertResult(
        "07 Self-loop on entry block",
        "1 1\n1 1 1 10\n1 1\n1",
        mapOf(1 to setOf(1)),
    )

    // 8. If-then-else: all branches define same variable
    //    Block 1: d1(x) -> Block 2: d2(x), Block 3: d3(x) -> Block 4: empty
    //    Block 4 sees d2 and d3 (both branches), d1 killed in both paths
    assertResult(
        "08 If-then-else, same variable",
        "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 10\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1), 3 to setOf(1), 4 to setOf(2, 3)),
    )

    // 9. Block with no outgoing edges (sink)
    assertResult(
        "09 Sink block",
        "2 1\n1 1 1 10\n2 1 2 20\n1 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(1)),
    )

    // 10. Chain where nothing gets killed (all different variables)
    assertResult(
        "10 Chain, no kills",
        "4 3\n1 1 1 10\n2 1 2 20\n3 1 3 30\n4 1 4 40\n1 2\n2 3\n3 4\n1",
        mapOf(
            1 to emptySet(),
            2 to setOf(1),
            3 to setOf(1, 2),
            4 to setOf(1, 2, 3),
        ),
    )

    // 11. Longer loop: 1->2->3->1. All define different variables. Everything accumulates.
    assertResult(
        "11 Three-block loop, different variables",
        "3 3\n1 1 1 10\n2 1 2 20\n3 1 3 30\n1 2\n2 3\n3 1\n1",
        mapOf(
            1 to setOf(1, 2, 3),
            2 to setOf(1, 2, 3),
            3 to setOf(1, 2, 3),
        ),
    )

    // 12. Loop where each block kills the previous block's definition
    //    1(d1:x) -> 2(d2:x) -> 3(d3:x) -> 1. All define same var.
    assertResult(
        "12 Loop, same variable everywhere",
        "3 3\n1 1 1 10\n2 1 2 10\n3 1 3 10\n1 2\n2 3\n3 1\n1",
        mapOf(1 to setOf(3), 2 to setOf(1), 3 to setOf(2)),
    )

    // 13. Entry not first listed block. d3(var 10) reaches block 1, but block 1
    //     also defines var 10 (d1), so d3 gets killed and doesn't reach block 2.
    assertResult(
        "13 Entry is not the first listed block",
        "3 2\n1 1 1 10\n2 1 2 20\n3 1 3 10\n3 1\n1 2\n3",
        mapOf(1 to setOf(3), 2 to setOf(1), 3 to emptySet()),
    )

    // 14. Block with no defs in a loop (pure pass-through in cycle)
    //    1(d1:x) -> 2(empty) -> 3(d2:x) -> 2 (back edge)
    assertResult(
        "14 Pass-through block in loop",
        "3 3\n1 1 1 10\n2 0\n3 1 2 10\n1 2\n2 3\n3 2\n1",
        mapOf(1 to emptySet(), 2 to setOf(1, 2), 3 to setOf(1, 2)),
    )

    // 15. Diamond with one branch killing, one not
    //    1(d1:x,d2:y) -> 2(d3:x) kills d1, -> 3(d4:z) kills nothing
    //    At block 4: from path via 2: {d2,d3}. From path via 3: {d1,d2,d4}.
    //    Union: {d1,d2,d3,d4}
    assertResult(
        "15 Diamond, asymmetric kills",
        "4 4\n1 2 1 10 2 20\n2 1 3 10\n3 1 4 30\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
        mapOf(1 to emptySet(), 2 to setOf(1, 2), 3 to setOf(1, 2), 4 to setOf(1, 2, 3, 4)),
    )
}

// ---------------------------------------------------------------------------
// Oracle cross-validation on handcrafted inputs
// ---------------------------------------------------------------------------

fun oracleCrossValidation() {
    println("\n── Oracle Cross-Validation (handcrafted inputs) ──")

    val cases =
        listOf(
            "Linear chain" to "3 2\n1 1 1 10\n2 1 2 20\n3 1 3 10\n1 2\n2 3\n1",
            "Diamond" to "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 20\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
            "Simple loop" to "2 2\n1 1 1 10\n2 1 2 10\n1 2\n2 1\n1",
            "Pass-through" to "3 2\n1 1 1 10\n2 0\n3 1 2 20\n1 2\n2 3\n1",
            "Self-loop" to "1 1\n1 1 1 10\n1 1\n1",
            "If-then-else" to "4 4\n1 1 1 10\n2 1 2 10\n3 1 3 10\n4 0\n1 2\n1 3\n2 4\n3 4\n1",
            "3-block loop" to "3 3\n1 1 1 10\n2 1 2 20\n3 1 3 30\n1 2\n2 3\n3 1\n1",
        )

    for ((name, input) in cases) {
        assertMatchesOracles("Oracle: $name", input)
    }
}

// ---------------------------------------------------------------------------
// Randomized stress tests — small (BFS + naive oracles)
// ---------------------------------------------------------------------------

fun stressTestSmall() {
    println("\n── Stress Tests: 200 small random CFGs (BFS + Naive oracles) ──")
    val rng = java.util.Random(42)

    for (t in 1..200) {
        val blockCount = rng.nextInt(6) + 2
        val maxEdges = (blockCount * blockCount).coerceAtMost(15)
        val edgeTarget = rng.nextInt(maxEdges) + 1
        val numVars = rng.nextInt(4) + 1
        val numDefsPerBlock = rng.nextInt(numVars.coerceAtMost(3)) + 0

        val lines = mutableListOf<String>()
        var nextDefId = 1

        // Generate blocks with random definitions
        val blockLines = mutableListOf<String>()
        for (b in 1..blockCount) {
            val nDefs = rng.nextInt(numDefsPerBlock + 1)
            // Pick nDefs distinct variables for this block
            val vars = (1..numVars).shuffled(rng).take(nDefs)
            val defParts = vars.flatMap { v -> listOf(nextDefId++, v) }
            blockLines.add("$b $nDefs ${defParts.joinToString(" ")}".trim())
        }

        // Generate edges (deduplicated)
        val edgeSet = mutableSetOf<Pair<Int, Int>>()
        while (edgeSet.size < edgeTarget && edgeSet.size < blockCount * blockCount) {
            edgeSet.add((rng.nextInt(blockCount) + 1) to (rng.nextInt(blockCount) + 1))
        }

        val sb = StringBuilder()
        sb.appendLine("$blockCount ${edgeSet.size}")
        blockLines.forEach { sb.appendLine(it) }
        edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
        val entryId = rng.nextInt(blockCount) + 1
        sb.append(entryId)

        assertMatchesOracles("Small #$t (B=$blockCount E=${edgeSet.size} V=$numVars)", sb.toString())
    }
}

// ---------------------------------------------------------------------------
// Randomized stress tests — medium (naive oracle only)
// ---------------------------------------------------------------------------

fun stressTestMedium() {
    println("\n── Stress Tests: 50 medium random CFGs (Naive oracle) ──")
    val rng = java.util.Random(123)

    for (t in 1..50) {
        val blockCount = rng.nextInt(40) + 10
        val edgeTarget = rng.nextInt(blockCount * 3) + blockCount
        val numVars = rng.nextInt(10) + 3

        val lines = mutableListOf<String>()
        var nextDefId = 1

        val blockLines = mutableListOf<String>()
        for (b in 1..blockCount) {
            val nDefs = rng.nextInt(numVars.coerceAtMost(4))
            val vars = (1..numVars).shuffled(rng).take(nDefs)
            val defParts = vars.flatMap { v -> listOf(nextDefId++, v) }
            blockLines.add("$b $nDefs ${defParts.joinToString(" ")}".trim())
        }

        val edgeSet = mutableSetOf<Pair<Int, Int>>()
        while (edgeSet.size < edgeTarget && edgeSet.size < blockCount * blockCount) {
            edgeSet.add((rng.nextInt(blockCount) + 1) to (rng.nextInt(blockCount) + 1))
        }

        val sb = StringBuilder()
        sb.appendLine("$blockCount ${edgeSet.size}")
        blockLines.forEach { sb.appendLine(it) }
        edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
        val entryId = rng.nextInt(blockCount) + 1
        sb.append(entryId)

        assertMatchesNaive("Medium #$t (B=$blockCount E=${edgeSet.size} V=$numVars)", sb.toString())
    }
}

// ---------------------------------------------------------------------------
// Performance tests
// ---------------------------------------------------------------------------

fun performanceTest() {
    println("\n── Performance: large sparse CFG ──")
    val rng = java.util.Random(999)
    val blockCount = 2000
    val numVars = 80
    var nextDefId = 1

    val blockLines = mutableListOf<String>()
    for (b in 1..blockCount) {
        val nDefs = rng.nextInt(3) + 1
        val vars = (1..numVars).shuffled(rng).take(nDefs)
        val defParts = vars.flatMap { v -> listOf(nextDefId++, v) }
        blockLines.add("$b $nDefs ${defParts.joinToString(" ")}")
    }

    val edgeSet = mutableSetOf<Pair<Int, Int>>()
    while (edgeSet.size < 6000) {
        edgeSet.add((rng.nextInt(blockCount) + 1) to (rng.nextInt(blockCount) + 1))
    }

    val sb = StringBuilder()
    sb.appendLine("$blockCount ${edgeSet.size}")
    blockLines.forEach { sb.appendLine(it) }
    edgeSet.forEach { (a, b) -> sb.appendLine("$a $b") }
    sb.append("1")

    val start = System.nanoTime()
    val output = solve(sb.toString())
    val ms = (System.nanoTime() - start) / 1_000_000

    // Count non-empty lines without fully parsing into Sets (avoids OOM on large output)
    val nonEmpty =
        output.lines().count { line ->
            val colonIdx = line.indexOf(':')
            colonIdx >= 0 && line.substring(colonIdx + 1).isNotBlank()
        }
    println("  B=$blockCount  E=${edgeSet.size}  V=$numVars  D=${nextDefId - 1}")
    println("  Blocks with reaching defs: $nonEmpty / $blockCount")
    println("  Time: ${ms}ms")
    if (ms < 10_000) {
        testsPassed++
        println("  PASS (< 10s)")
    } else {
        testsFailed++
        println("  FAIL (${ms}ms > 10s)")
    }
}

fun performanceTestDenseCycle() {
    println("\n── Performance: dense cycle (worst-case propagation) ──")
    val rng = java.util.Random(555)
    val blockCount = 1500
    val numVars = 150
    var nextDefId = 1

    val blockLines = mutableListOf<String>()
    for (b in 1..blockCount) {
        val nDefs = rng.nextInt(2) + 1
        val vars = (1..numVars).shuffled(rng).take(nDefs)
        val defParts = vars.flatMap { v -> listOf(nextDefId++, v) }
        blockLines.add("$b $nDefs ${defParts.joinToString(" ")}")
    }

    // Big cycle: 1->2->3->...->B->1
    val sb = StringBuilder()
    sb.appendLine("$blockCount $blockCount")
    blockLines.forEach { sb.appendLine(it) }
    for (b in 1..blockCount) {
        val next = if (b < blockCount) b + 1 else 1
        sb.appendLine("$b $next")
    }
    sb.append("1")

    val start = System.nanoTime()
    val output = solve(sb.toString())
    val ms = (System.nanoTime() - start) / 1_000_000

    println("  B=$blockCount  E=$blockCount (cycle)  V=$numVars  D=${nextDefId - 1}")
    println("  Time: ${ms}ms")
    if (ms < 10_000) {
        testsPassed++
        println("  PASS (< 10s)")
    } else {
        testsFailed++
        println("  FAIL (${ms}ms > 10s)")
    }
}

// ---------------------------------------------------------------------------
// Entry point
// ---------------------------------------------------------------------------

fun main() {
    println("═══════════════════════════════════════════════════════════")
    println(" Reaching Definitions — Comprehensive Test Suite")
    println("═══════════════════════════════════════════════════════════")

    unitTests()
    oracleCrossValidation()
    stressTestSmall()
    stressTestMedium()
    performanceTest()
    performanceTestDenseCycle()

    println("\n═══════════════════════════════════════════════════════════")
    if (testsFailed == 0) {
        println(" ALL $testsPassed TESTS PASSED")
    } else {
        println(" $testsPassed passed, $testsFailed FAILED")
    }
    println("═══════════════════════════════════════════════════════════")

    if (testsFailed > 0) kotlin.system.exitProcess(1)
}
