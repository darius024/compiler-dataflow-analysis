/*
 * Reaching Definitions Analysis
 *
 * Determines which variable definitions may reach the entry of each basic block
 * in a control flow graph. This is the textbook forward "may" dataflow analysis
 * from compiler optimization, used to drive optimizations like constant propagation,
 * dead code elimination, and use-def chain construction.
 *
 * Framework:
 *   - Domain:    Sets of definition IDs (power set lattice ordered by ⊆)
 *   - Join:      Union (a definition reaches if any path brings it)
 *   - Transfer:  out(B) = gen(B) ∪ (in(B) \ kill(B))
 *   - Direction: Forward (along CFG edges)
 *   - Boundary:  in(entry) = ∅
 *
 * gen(B)  = definitions created in block B
 * kill(B) = all other definitions of variables that B redefines
 *
 * Each variable is assumed to be defined at most once per basic block (standard
 * for well-formed basic blocks in compiler IRs).
 *
 * Solved via the same worklist algorithm used in the cargo propagation problem.
 *
 * Complexity: O((B + E) * D^2 / 64) time using BitSets,
 * where B = blocks, E = CFG edges, D = total definitions.
 */

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.ArrayDeque
import java.util.BitSet
import java.util.TreeSet

/** A basic block with precomputed gen and kill BitSets. */
data class BlockInfo(
    val originalId: Int,
    val genSet: BitSet,
    val killSet: BitSet,
)

/** Parsed control flow graph ready for analysis. */
data class ControlFlowGraph(
    val blocks: Array<BlockInfo>,
    val adjacency: Array<IntArray>,
    val entryIdx: Int,
    val defCount: Int,
    val indexToDefId: IntArray,
)

/** Reads a whitespace-separated line of integers. */
fun BufferedReader.readInts(): List<Int> = readLine().trim().split("\\s+".toRegex()).map(String::toInt)

/**
 * Parses the CFG input, remaps block and definition IDs to dense indices,
 * and precomputes gen/kill sets for each block.
 *
 * Input format:
 *   B E
 *   blockId numDefs [defId varId]*   (one line per block)
 *   from to                          (one line per edge)
 *   entryBlockId
 */
fun parseCFG(reader: BufferedReader): ControlFlowGraph {
    val (blockCount, edgeCount) = reader.readInts()

    data class RawBlock(
        val id: Int,
        val defs: List<Pair<Int, Int>>,
    )

    // Read block descriptors with their definitions
    val rawBlocks =
        Array(blockCount) {
            val parts = reader.readInts()
            val blockId = parts[0]
            val numDefs = parts[1]
            val defs =
                (0 until numDefs).map { i ->
                    parts[2 + i * 2] to parts[3 + i * 2]
                }
            RawBlock(blockId, defs)
        }

    // Read CFG edges
    val rawEdges =
        Array(edgeCount) {
            val parts = reader.readInts()
            parts[0] to parts[1]
        }

    val entryId = reader.readInts()[0]

    // Remap block IDs to dense indices [0, B)
    val blockIdToIdx = HashMap<Int, Int>(blockCount * 2)
    for (i in rawBlocks.indices) {
        blockIdToIdx[rawBlocks[i].id] = i
    }

    // Remap definition IDs to dense indices [0, D)
    val defIds = TreeSet<Int>()
    for (block in rawBlocks) {
        for ((defId, _) in block.defs) {
            defIds += defId
        }
    }
    val defIdToIdx = HashMap<Int, Int>(defIds.size * 2)
    val indexToDefId = IntArray(defIds.size)
    for ((denseIdx, originalId) in defIds.withIndex()) {
        defIdToIdx[originalId] = denseIdx
        indexToDefId[denseIdx] = originalId
    }
    val defCount = defIds.size

    // Build a map: varId -> list of all dense definition indices for that variable
    val varToDefs = HashMap<Int, MutableList<Int>>()
    for (block in rawBlocks) {
        for ((defId, varId) in block.defs) {
            varToDefs.getOrPut(varId) { mutableListOf() }.add(defIdToIdx.getValue(defId))
        }
    }

    // Compute gen and kill sets for each block
    val blocks =
        Array(blockCount) { i ->
            val raw = rawBlocks[i]
            val gen = BitSet(defCount)
            val kill = BitSet(defCount)

            // gen = all definitions in this block
            for ((defId, _) in raw.defs) {
                gen.set(defIdToIdx.getValue(defId))
            }

            // kill = all OTHER definitions of variables this block defines
            for ((defId, varId) in raw.defs) {
                val myDefIdx = defIdToIdx.getValue(defId)
                for (otherDefIdx in varToDefs[varId]!!) {
                    if (otherDefIdx != myDefIdx) {
                        kill.set(otherDefIdx)
                    }
                }
            }

            BlockInfo(raw.id, gen, kill)
        }

    // Build adjacency list with remapped block indices
    val adjLists = Array(blockCount) { mutableListOf<Int>() }
    for ((from, to) in rawEdges) {
        adjLists[blockIdToIdx.getValue(from)].add(blockIdToIdx.getValue(to))
    }

    return ControlFlowGraph(
        blocks,
        Array(blockCount) { adjLists[it].toIntArray() },
        blockIdToIdx.getValue(entryId),
        defCount,
        indexToDefId,
    )
}

/** Applies the transfer function: result = gen ∪ (inSet \ kill). */
fun applyTransfer(
    inSet: BitSet,
    block: BlockInfo,
    result: BitSet,
) {
    result.clear()
    result.or(inSet)
    result.andNot(block.killSet) // in \ kill
    result.or(block.genSet) // gen ∪ (in \ kill)
}

/**
 * Runs the worklist-based forward reaching definitions analysis.
 * Returns the "reaching in" set for each block: the set of definition IDs
 * that may reach the entry of the block along some path from the CFG entry.
 */
fun computeReachingDefs(cfg: ControlFlowGraph): Array<BitSet> {
    val blockCount = cfg.blocks.size
    val defCount = cfg.defCount

    // reachIn[b]: definitions that may reach the entry of block b
    val reachIn = Array(blockCount) { BitSet(defCount) }
    // reachOut[b]: definitions that may leave block b
    val reachOut = Array(blockCount) { BitSet(defCount) }

    // BFS to find all blocks reachable from the entry. We only analyze reachable
    // blocks so that definitions in dead code don't pollute live blocks.
    val reachable = BooleanArray(blockCount)
    val bfsQueue = ArrayDeque<Int>()
    bfsQueue.add(cfg.entryIdx)
    reachable[cfg.entryIdx] = true
    while (bfsQueue.isNotEmpty()) {
        val node = bfsQueue.poll()
        for (successor in cfg.adjacency[node]) {
            if (!reachable[successor]) {
                reachable[successor] = true
                bfsQueue.add(successor)
            }
        }
    }

    // Initialize out(B) = gen(B) for every reachable block (the standard
    // initialization from the Dragon Book). Unlike the cargo propagation
    // problem where every station loads something, blocks here can have
    // empty gen sets. Without this init, propagation dies at gen-less blocks
    // and never reaches their successors.
    val inWorklist = BooleanArray(blockCount)
    val worklist = ArrayDeque<Int>(blockCount)
    for (i in 0 until blockCount) {
        if (reachable[i]) {
            applyTransfer(reachIn[i], cfg.blocks[i], reachOut[i])
            if (!reachOut[i].isEmpty) {
                worklist.add(i)
                inWorklist[i] = true
            }
        }
    }

    // Scratch BitSet reused each iteration to avoid allocations
    val scratchOut = BitSet(defCount)

    // Iterate until the worklist is empty (fixed point reached)
    while (worklist.isNotEmpty()) {
        val current = worklist.poll()
        inWorklist[current] = false

        for (successor in cfg.adjacency[current]) {
            // Join: merge current block's out-set into successor's in-set
            val reachInBefore = reachIn[successor].clone() as BitSet
            reachIn[successor].or(reachOut[current])

            // Nothing new reached the successor, skip
            if (reachIn[successor] == reachInBefore) continue

            // In-set grew, recompute the successor's out-set
            applyTransfer(reachIn[successor], cfg.blocks[successor], scratchOut)

            // Only re-enqueue if the out-set actually changed
            if (scratchOut != reachOut[successor]) {
                reachOut[successor].clear()
                reachOut[successor].or(scratchOut)

                if (!inWorklist[successor]) {
                    worklist.add(successor)
                    inWorklist[successor] = true
                }
            }
        }
    }

    return reachIn
}

/**
 * Formats results: for each block (sorted by original ID), lists the definition
 * IDs that may reach the block's entry.
 */
fun formatReachingDefs(
    cfg: ControlFlowGraph,
    reachIn: Array<BitSet>,
): String {
    val output = StringBuilder()

    // Sort blocks by their original input ID for deterministic output
    val blocksByOriginalId = cfg.blocks.indices.sortedBy { cfg.blocks[it].originalId }

    for (blockIdx in blocksByOriginalId) {
        val block = cfg.blocks[blockIdx]

        // Walk the BitSet and map dense indices back to original definition IDs
        val reachingDefs =
            buildList {
                var bitIdx = reachIn[blockIdx].nextSetBit(0)
                while (bitIdx >= 0) {
                    add(cfg.indexToDefId[bitIdx])
                    bitIdx = reachIn[blockIdx].nextSetBit(bitIdx + 1)
                }
            }.sorted()

        // Format as "blockId: def1 def2 ..." (empty if nothing reaches)
        output.append(block.originalId).append(':')
        if (reachingDefs.isNotEmpty()) {
            output.append(' ').append(reachingDefs.joinToString(" "))
        }
        output.appendLine()
    }

    return output.toString()
}

fun main() {
    val reader = BufferedReader(InputStreamReader(System.`in`))

    // Step 1: parse CFG and compute gen/kill sets
    val cfg = parseCFG(reader)

    // Step 2: run worklist reaching definitions analysis
    val reachingDefs = computeReachingDefs(cfg)

    // Step 3: format and output
    print(formatReachingDefs(cfg, reachingDefs))
}
