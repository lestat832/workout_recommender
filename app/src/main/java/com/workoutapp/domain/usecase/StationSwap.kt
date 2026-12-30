package com.workoutapp.domain.usecase

import com.workoutapp.data.database.HomeGymMovementCatalog
import com.workoutapp.domain.model.WorkoutFormat

internal const val MAX_TRX_PER_SESSION = 2

/** The only cardio an EMOM may use, so its stations stay structured and repeatable. */
internal val EMOM_CARDIO_IDS = setOf(
    "custom_row_200_400m",
    "custom_jump_rope_40_60s"
)

/**
 * Identifies "Heavy DB" movements by their stable id prefix. These are the
 * one-DB heavy compound lifts (goblet squat, lunge, row, push press) that
 * load the session hardest and are capped at one per EMOM.
 */
internal fun HomeGymMovementCatalog.Movement.isHeavy(): Boolean =
    id.startsWith("custom_heavy_")

internal fun HomeGymMovementCatalog.Movement.isTrx(): Boolean =
    equipment == "Suspension Trainer"

/** Picks which movements may replace one station without breaking the session limits. */
object StationSwap {

    /**
     * Returns the movements in [pool] that can take the place of
     * `stations[index]`. The TRX and heavy limits are judged against the other
     * stations, because the one being swapped is leaving. Stations loop, so
     * the first and last are neighbours.
     */
    fun candidates(
        stations: List<HomeGymMovementCatalog.Movement>,
        index: Int,
        pool: List<HomeGymMovementCatalog.Movement>,
        format: WorkoutFormat
    ): List<HomeGymMovementCatalog.Movement> {
        val n = stations.size
        val currentIds = stations.map { it.id }.toSet()
        val others = stations.filterIndexed { i, _ -> i != index }
        val neighbours = listOf((index - 1 + n) % n, (index + 1) % n)
            .filter { it != index }
            .map { stations[it] }

        val trxAllowed = others.count { it.isTrx() } < MAX_TRX_PER_SESSION && neighbours.none { it.isTrx() }
        val heavyAllowed = format != WorkoutFormat.EMOM || others.none { it.isHeavy() }

        return pool.filter { candidate ->
            candidate.id !in currentIds &&
                (format != WorkoutFormat.EMOM ||
                    candidate.bucket != HomeGymMovementCatalog.Bucket.CARDIO ||
                    candidate.id in EMOM_CARDIO_IDS) &&
                (trxAllowed || !candidate.isTrx()) &&
                (heavyAllowed || !candidate.isHeavy())
        }
    }
}
