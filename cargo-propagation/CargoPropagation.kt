/*
 * Railway Cargo Propagation
 *
 * Models the problem as a forward "may" dataflow analysis (which is similar to
 * the framework compilers use for reaching definitions). Each station acts like
 * a basic block with a gen/kill transfer function:
 *
 *   depart(s) = (arrive(s) - {unload(s)}) ∪ {load(s)}
 *
 * We solve for the least fixed point using a worklist algorithm. Arrival sets at each
 * station can only grow (as union is the join), and the transfer is monotone, so this
 * always converges. Cargo sets are stored as BitSets for efficient bulk operations.
 *
 * Complexity: O((S + T) * C^2 / 64) time, O((S + T) + S * C / 64) space,
 * where S = stations, T = tracks, C = distinct cargo types.
 */

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.ArrayDeque
import java.util.BitSet
import java.util.TreeSet

/** Station with IDs remapped to dense indices for array/BitSet access. */
data class StationInfo(
    val originalId: Int,
    val unloadIdx: Int,
    val loadIdx: Int,
)

/** Parsed railway network ready for analysis. */
data class RailwayNetwork(
    val stations: Array<StationInfo>,
    val adjacency: Array<IntArray>,
    val startIdx: Int,
    val cargoCount: Int,
    val indexToCargoId: IntArray,
)

/** Reads a whitespace-separated line of integers. */
fun BufferedReader.readInts(): List<Int> = readLine().trim().split("\\s+".toRegex()).map(String::toInt)

/**
 * Parses the problem input and remaps all station/cargo IDs to dense contiguous
 * ranges [0, S) and [0, C). This lets us use direct array indexing and BitSets
 * instead of hash maps in the analysis loop.
 */
fun parseInput(reader: BufferedReader): RailwayNetwork {
    val (stationCount, trackCount) = reader.readInts()

    data class RawStation(
        val id: Int,
        val unload: Int,
        val load: Int,
    )

    // Read station descriptors
    val rawStations =
        Array(stationCount) {
            val parts = reader.readInts()
            RawStation(parts[0], parts[1], parts[2])
        }

    // Read directed edges
    val rawEdges =
        Array(trackCount) {
            val parts = reader.readInts()
            parts[0] to parts[1]
        }

    val startId = reader.readInts()[0]

    // Build station ID -> dense index mapping
    val stationIdToIdx = HashMap<Int, Int>(stationCount * 2)
    for (i in rawStations.indices) {
        stationIdToIdx[rawStations[i].id] = i
    }

    // Build cargo ID -> dense index mapping (sorted so output stays in natural order)
    val cargoIds = TreeSet<Int>()
    for (station in rawStations) {
        cargoIds += station.unload
        cargoIds += station.load
    }
    val cargoIdToIdx = HashMap<Int, Int>(cargoIds.size * 2)
    val indexToCargoId = IntArray(cargoIds.size)
    for ((denseIdx, originalId) in cargoIds.withIndex()) {
        cargoIdToIdx[originalId] = denseIdx
        indexToCargoId[denseIdx] = originalId
    }

    // Build station info array with remapped indices
    val stations =
        Array(stationCount) { i ->
            StationInfo(
                rawStations[i].id,
                cargoIdToIdx.getValue(rawStations[i].unload),
                cargoIdToIdx.getValue(rawStations[i].load),
            )
        }

    // Build adjacency list with remapped station indices
    val adjLists = Array(stationCount) { mutableListOf<Int>() }
    for ((from, to) in rawEdges) {
        adjLists[stationIdToIdx.getValue(from)].add(stationIdToIdx.getValue(to))
    }

    return RailwayNetwork(
        stations,
        Array(stationCount) { adjLists[it].toIntArray() },
        stationIdToIdx.getValue(startId),
        cargoIds.size,
        indexToCargoId,
    )
}

/** Applies the gen/kill transfer: result = (arrive - {unload}) ∪ {load}. */
fun applyTransfer(
    arrive: BitSet,
    station: StationInfo,
    result: BitSet,
) {
    result.clear()
    result.or(arrive)
    result.clear(station.unloadIdx)
    result.set(station.loadIdx)
}

/**
 * Runs the worklist-based forward dataflow analysis. Propagates cargo sets along
 * edges until no arrival set changes (a fixed point has been reached).
 * Returns the arrival set for each station.
 */
fun computeArrivalSets(network: RailwayNetwork): Array<BitSet> {
    val stationCount = network.stations.size
    val cargoCount = network.cargoCount

    // arrive[s]: cargo types that may be on a train when it arrives at s
    val arrive = Array(stationCount) { BitSet(cargoCount) }
    // depart[s]: cargo types on a train after it processes station s
    val depart = Array(stationCount) { BitSet(cargoCount) }

    // Seed the start station: arrives with nothing, departs with {load(s0)}
    applyTransfer(arrive[network.startIdx], network.stations[network.startIdx], depart[network.startIdx])

    // FIFO worklist with a guard array to avoid duplicate entries
    val inWorklist = BooleanArray(stationCount)
    val worklist = ArrayDeque<Int>(stationCount)
    worklist.add(network.startIdx)
    inWorklist[network.startIdx] = true

    // Scratch BitSet reused each iteration to avoid allocations
    val scratchDepart = BitSet(cargoCount)

    // Iterate until the worklist is empty (fixed point reached)
    while (worklist.isNotEmpty()) {
        val current = worklist.poll()
        inWorklist[current] = false

        for (successor in network.adjacency[current]) {
            // Join: merge current departure set into successor's arrival set
            val arrivalBefore = arrive[successor].clone() as BitSet
            arrive[successor].or(depart[current])

            // Nothing new arrived, skip
            if (arrive[successor] == arrivalBefore) continue

            // Arrival grew, recompute successor's departure set
            applyTransfer(arrive[successor], network.stations[successor], scratchDepart)

            // Only re-enqueue if the departure set actually changed
            if (scratchDepart != depart[successor]) {
                depart[successor].clear()
                depart[successor].or(scratchDepart)

                if (!inWorklist[successor]) {
                    worklist.add(successor)
                    inWorklist[successor] = true
                }
            }
        }
    }

    return arrive
}

/**
 * Formats results: for each station (sorted by original ID), lists the cargo
 * types that may be present on an arriving train.
 */
fun formatResults(
    network: RailwayNetwork,
    arrive: Array<BitSet>,
): String {
    val output = StringBuilder()

    // Sort stations by their original input ID for deterministic output
    val stationsByOriginalId = network.stations.indices.sortedBy { network.stations[it].originalId }

    for (stationIdx in stationsByOriginalId) {
        val station = network.stations[stationIdx]

        // Walk the BitSet to collect all set bits, then map each dense index
        // back to its original cargo ID for human-readable output
        val arrivingCargo =
            buildList {
                var bitIdx = arrive[stationIdx].nextSetBit(0)
                while (bitIdx >= 0) {
                    add(network.indexToCargoId[bitIdx])
                    bitIdx = arrive[stationIdx].nextSetBit(bitIdx + 1)
                }
            }.sorted()

        // Format as "stationId: cargo1 cargo2 ..." (empty list if no cargo arrives)
        output.append(station.originalId).append(':')
        if (arrivingCargo.isNotEmpty()) {
            output.append(' ').append(arrivingCargo.joinToString(" "))
        }
        output.appendLine()
    }

    return output.toString()
}

fun main() {
    val reader = BufferedReader(InputStreamReader(System.`in`))

    // Step 1: parse input and remap to dense indices
    val network = parseInput(reader)

    // Step 2: run worklist dataflow analysis
    val arrivalSets = computeArrivalSets(network)

    // Step 3: format and output
    print(formatResults(network, arrivalSets))
}
