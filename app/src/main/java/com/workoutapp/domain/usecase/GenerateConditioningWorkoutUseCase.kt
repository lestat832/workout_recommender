package com.workoutapp.domain.usecase

import com.workoutapp.data.database.HomeGymMovementCatalog
import com.workoutapp.data.database.HomeGymMovementCatalog.Bucket
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.GeneratedConditioningWorkout
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.repository.ExerciseRepository
import com.workoutapp.domain.repository.WorkoutRepository
import javax.inject.Inject

/**
 * Generates a Home Gym conditioning workout from the hand-curated
 * [HomeGymMovementCatalog]. Picks an EMOM or AMRAP format and composes
 * the station list according to the sequencing rule
 * **legs → pull → push → core**.
 *
 *  - EMOM (20 min, always 4-station): usually lower + upper-pull +
 *    upper-push + (core ∪ conditioning). Occasionally swaps to
 *    cardio + lower + upper + (core ∪ conditioning), with cardio
 *    limited to row/jump rope so the format stays structured and
 *    repeatable. This remains the "structured strength" format.
 *  - AMRAP (15 min, always 4-station): cardio + lower + upper
 *    (upper-pull ∪ upper-push) + (core ∪ conditioning). The "loose metcon"
 *    format — cardio-first by design for metabolic conditioning, but with
 *    enough room for a real lift combo instead of only one strength slot.
 *
 * Monthly de-duplication fingerprints the sorted movement ids and compares
 * against any conditioning workout completed at this gym this calendar month.
 * Up to [MAX_RETRIES] resamples on match; falls back to the last candidate
 * after exhaustion.
 */
class GenerateConditioningWorkoutUseCase @Inject constructor(
    private val exerciseRepository: ExerciseRepository,
    private val workoutRepository: WorkoutRepository
) {
    private enum class TemplateFamily {
        ENGINE_STRENGTH,
        GYMNASTICS_LITE,
        DB_KB_GRIND,
        TRX_SLIDER_CONTROL,
        DIRTY_METCON
    }

    companion object {
        // EMOM runs 4 stations × 5 rounds = full 20 min. Each 60s station
        // has built-in rest, so the long duration is sustainable.
        const val EMOM_DURATION_MINUTES = 20
        // AMRAP is continuous effort with no built-in rest. 15 min hits the
        // sweet spot for a 4-station metcon — long enough to feel the
        // grind, short enough to keep pace honest instead of turning into
        // a pace-yourself slog.
        const val AMRAP_DURATION_MINUTES = 15
        private const val MAX_RETRIES = 5
        private const val MAX_TRX_PER_SESSION = 2
        private const val EMOM_CARDIO_VARIANT_CHANCE = 0.35
        private val EMOM_CARDIO_IDS = setOf(
            "custom_row_200_400m",
            "custom_jump_rope_40_60s"
        )
    }

    /**
     * Predicts the next conditioning format by alternating from the last
     * completed conditioning workout at this gym within the current week.
     * Falls back to EMOM when no history exists or the last workout was
     * in a prior week.
     */
    suspend fun predictNextFormat(gymId: Long): WorkoutFormat {
        // Use conditioning-only lookup so mixed-format history at this gym
        // (hypothetical today; real if future versions allow) can't let a
        // strength session misdirect EMOM/AMRAP alternation.
        val lastWorkout = workoutRepository.getLastCompletedConditioningWorkoutByGym(gymId)
        if (lastWorkout == null) return WorkoutFormat.EMOM

        val weekStart = currentWeekStartMonday()
        if (lastWorkout.date.before(weekStart)) return WorkoutFormat.EMOM

        return when (lastWorkout.format) {
            WorkoutFormat.EMOM -> WorkoutFormat.AMRAP
            WorkoutFormat.AMRAP -> WorkoutFormat.EMOM
            else -> WorkoutFormat.EMOM
        }
    }

    private fun currentWeekStartMonday(): java.util.Date {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        val daysFromMonday = (cal.get(java.util.Calendar.DAY_OF_WEEK) - java.util.Calendar.MONDAY + 7) % 7
        cal.add(java.util.Calendar.DAY_OF_YEAR, -daysFromMonday)
        return cal.time
    }

    suspend operator fun invoke(
        gymId: Long,
        formatOverride: WorkoutFormat? = null,
        excludedIds: Set<String> = emptySet()
    ): GeneratedConditioningWorkout {
        // Skip-button flow: when the caller forces a format (user tapped skip
        // on the NextWorkoutCard), use it verbatim. Otherwise pick fresh via
        // predictNextFormat so this path stays consistent with the preview.
        val format = formatOverride ?: predictNextFormat(gymId)
        val expectedCount = expectedStationCount(format)

        val existingFingerprints = workoutRepository
            .getConditioningWorkoutsInMonth(gymId)
            .take(2)
            .map { fingerprint(it.exercises.map { e -> e.exercise.id }) }
            .toSet()

        // Only honor caller-supplied exclusions (e.g. Shuffle All excluding
        // the current preview). We intentionally do not block movements from
        // the previous conditioning workout anymore; monthly dedup + shuffle
        // memory already preserve variety, and the hard N=1 lockout made the
        // Home Gym pool feel too restrictive.
        val cooldownIds = excludedIds

        var candidateIds = pickMovementIds(format, cooldownIds)
        var attempts = 0
        while (fingerprint(candidateIds) in existingFingerprints && attempts < MAX_RETRIES) {
            candidateIds = pickMovementIds(format, cooldownIds)
            attempts++
        }

        val exercises = candidateIds.mapNotNull { exerciseRepository.getExerciseById(it) }
        if (exercises.size < expectedCount) {
            throw IllegalStateException(
                "Home gym catalog incomplete: $format expected $expectedCount exercises, " +
                    "found ${exercises.size}. Check HomeGymCatalogSeeder ran on install " +
                    "and that every bucket the $format shape requires is populated."
            )
        }

        return GeneratedConditioningWorkout(
            format = format,
            exercises = exercises,
            durationMinutes = when (format) {
                WorkoutFormat.EMOM -> EMOM_DURATION_MINUTES
                WorkoutFormat.AMRAP -> AMRAP_DURATION_MINUTES
                else -> EMOM_DURATION_MINUTES
            }
        )
    }

    private fun expectedStationCount(format: WorkoutFormat): Int = when (format) {
        WorkoutFormat.EMOM -> 4
        WorkoutFormat.AMRAP -> 4
        else -> error("Unsupported conditioning format: $format")
    }

    /**
     * Picks movement ids according to the format-specific builder rules.
     *
     * EMOM keeps an ordered station sequence so ConditioningWorkoutScreen can
     * render the returned list top-to-bottom as the visible loop during the
     * session. The default shape is **legs → pull → push → core**.
     *
     * Template families layer on top of those bucket rules so sessions feel
     * more intentional than flat random picks. Current families borrow from
     * common limited-equipment programming patterns:
     *   - engine + strength
     *   - gymnastics-lite
     *   - DB/KB grind
     *   - TRX/slider control
     *   - dirty metcon
     *
     * Some EMOMs use a narrow cardio variant: cardio + lower + upper +
     * closer. Cardio is limited to row/jump rope and kept occasional so
     * EMOM stays meaningfully different from the cardio-first AMRAP shape.
     *
     * AMRAP stays looser than EMOM, but uses cardio + lower + upper +
     * closer so the workout can carry a richer combo than a single strength
     * slot.
     *
     * EMOM also enforces a "one Heavy DB per session" cap: picking a heavy
     * movement in an earlier strength slot excludes heavies from subsequent
     * strength slots. Prevents brutal all-heavy metcons where a 60s clock
     * across three compound lifts degrades form by round 3-4.
     */
    private fun pickMovementIds(format: WorkoutFormat, cooldownIds: Set<String>): List<String> {
        val byBucket = HomeGymMovementCatalog.byBucket()
        val cardio = byBucket[Bucket.CARDIO].orEmpty()
        val lower = byBucket[Bucket.LOWER_BODY].orEmpty()
        val pull = byBucket[Bucket.UPPER_PULL].orEmpty()
        val push = byBucket[Bucket.UPPER_PUSH].orEmpty()
        val core = byBucket[Bucket.CORE].orEmpty()
        val conditioning = byBucket[Bucket.CONDITIONING_BODYWEIGHT].orEmpty()
        val template = chooseTemplate(format)

        val cardioPool = templateCardioPool(template, cardio)
        val lowerPool = templateLowerPool(template, lower)
        val pullPoolBase = templatePullPool(template, pull)
        val pushPoolBase = templatePushPool(template, push)
        val corePool = templateCorePool(template, core)
        val conditioningPool = templateConditioningPool(template, conditioning)

        // Apply caller-supplied exclusions with safe fallback. Every bucket
        // pool passes through this before selection.
        fun cooled(list: List<HomeGymMovementCatalog.Movement>) =
            list.filterNot { it.id in cooldownIds }.ifEmpty { list }

        // TRX rerolls draw from the full buckets, because a template pool can
        // be all TRX and leave nothing to swap in.
        // Rerolls never add a heavy lift, so the one-heavy-dumbbell limit still holds.
        fun reroll(list: List<HomeGymMovementCatalog.Movement>) = cooled(list).filterNot { it.isHeavy() }

        val usedFamilies = mutableSetOf<String>()

        // Three-tier fallback: prefer (family-unique ∧ cooldown-fresh); fall
        // back to cooldown-fresh alone if the family filter empties the pool;
        // fall back to the raw bucket if cooldown empties it too. Priority
        // order: always-pick-something > cooldown > family dedup. Family is
        // the softest constraint because monthly fingerprint + MAX_RETRIES
        // already handle "don't repeat the identical workout" downstream.
        fun pickFrom(pool: List<HomeGymMovementCatalog.Movement>): HomeGymMovementCatalog.Movement {
            val familyAndCooled = pool
                .filterNot { it.id in cooldownIds }
                .filter { familyOf(it) == null || familyOf(it) !in usedFamilies }
            val chosen = when {
                familyAndCooled.isNotEmpty() -> familyAndCooled.random()
                else -> cooled(pool).random()
            }
            familyOf(chosen)?.let { usedFamilies.add(it) }
            return chosen
        }

        return when (format) {
            WorkoutFormat.EMOM -> {
                val emomCardioPool = cardioPool.filter { it.id in EMOM_CARDIO_IDS }
                val useCardioVariant =
                    template == TemplateFamily.ENGINE_STRENGTH &&
                        emomCardioPool.isNotEmpty() &&
                        Math.random() < EMOM_CARDIO_VARIANT_CHANCE
                val picks = if (useCardioVariant) {
                    val cardioPick = pickFrom(emomCardioPool)
                    val legsPick = pickFrom(lowerPool)
                    val upperPool = if (legsPick.isHeavy()) {
                        (pullPoolBase + pushPoolBase).filterNot { it.isHeavy() }
                    } else {
                        pullPoolBase + pushPoolBase
                    }
                    val upperPick = pickFrom(upperPool.ifEmpty { pullPoolBase + pushPoolBase })
                    val closerPick = pickFrom(corePool + conditioningPool)
                    mutableListOf(cardioPick, legsPick, upperPick, closerPick)
                } else {
                    val legsPick = pickFrom(lowerPool)
                    val pullPool = if (legsPick.isHeavy()) pullPoolBase.filterNot { it.isHeavy() } else pullPoolBase
                    val pullPick = pickFrom(pullPool.ifEmpty { pullPoolBase })
                    val heavyUsed = legsPick.isHeavy() || pullPick.isHeavy()
                    val pushPool = if (heavyUsed) pushPoolBase.filterNot { it.isHeavy() } else pushPoolBase
                    val pushPick = pickFrom(pushPool.ifEmpty { pushPoolBase })
                    val closerPick = pickFrom(corePool + conditioningPool)
                    mutableListOf(legsPick, pullPick, pushPick, closerPick)
                }
                // Pass cooldown-filtered buckets to the post-processing helpers
                // so TRX rerolls cannot reintroduce an excluded movement.
                val trxBuckets = if (useCardioVariant) {
                    listOf(
                        reroll(emomCardioPool),
                        reroll(lower),
                        reroll(pull + push),
                        reroll(core + conditioning)
                    )
                } else {
                    listOf(
                        reroll(lower),
                        reroll(pull),
                        reroll(push),
                        reroll(core + conditioning)
                    )
                }
                capTrx(picks, trxBuckets)
                enforceTrxAdjacency(picks, trxBuckets)
                picks.map { it.id }
            }
            WorkoutFormat.AMRAP -> {
                val cardioPick = pickFrom(cardioPool)
                val lowerPick = pickFrom(lowerPool)
                val upperPick = pickFrom(pullPoolBase + pushPoolBase)
                val closerPick = pickFrom(corePool + conditioningPool)
                val picks = mutableListOf(cardioPick, lowerPick, upperPick, closerPick)
                val trxBuckets = listOf(
                    reroll(cardio),
                    reroll(lower),
                    reroll(pull + push),
                    reroll(core + conditioning)
                )
                capTrx(picks, trxBuckets)
                enforceTrxAdjacency(picks, trxBuckets)
                picks.map { it.id }
            }
            else -> error("Unsupported conditioning format: $format")
        }
    }

    /**
     * Identifies movement "family" for dedup within a single generated
     * session. Returns null if no pattern matches — unrecognized movements
     * are treated as their own unique family and never conflict.
     *
     * Scope intentionally narrow: push-up variants and burpee variants only.
     * Expanding to other roots (squat/row/twist) is easy to get wrong because
     * e.g. Goblet Squat and Wall Ball Squat are legitimately different
     * movements. Add new entries only when a real duplication is observed.
     */
    private fun familyOf(m: HomeGymMovementCatalog.Movement): String? {
        return when {
            "Push-Up" in m.name -> "pushup"
            "Burpee" in m.name -> "burpee"
            else -> null
        }
    }

    /**
     * Identifies "Heavy DB" movements by their stable id prefix. These are
     * the four one-DB heavy compound lifts (goblet squat, lunge, row, push
     * press) that load the session hardest and are capped at one per EMOM.
     */
    private fun HomeGymMovementCatalog.Movement.isHeavy(): Boolean =
        id.startsWith("custom_heavy_")

    private fun HomeGymMovementCatalog.Movement.isTrx(): Boolean =
        equipment == "Suspension Trainer"

    private fun chooseTemplate(format: WorkoutFormat): TemplateFamily {
        val pool = when (format) {
            WorkoutFormat.EMOM -> listOf(
                TemplateFamily.ENGINE_STRENGTH,
                TemplateFamily.GYMNASTICS_LITE,
                TemplateFamily.DB_KB_GRIND,
                TemplateFamily.TRX_SLIDER_CONTROL
            )
            WorkoutFormat.AMRAP -> listOf(
                TemplateFamily.ENGINE_STRENGTH,
                TemplateFamily.GYMNASTICS_LITE,
                TemplateFamily.DB_KB_GRIND,
                TemplateFamily.TRX_SLIDER_CONTROL,
                TemplateFamily.DIRTY_METCON
            )
            else -> listOf(TemplateFamily.ENGINE_STRENGTH)
        }
        return pool.random()
    }

    private fun templateCardioPool(
        template: TemplateFamily,
        base: List<HomeGymMovementCatalog.Movement>
    ): List<HomeGymMovementCatalog.Movement> = prefer(base) {
        when (template) {
            TemplateFamily.ENGINE_STRENGTH -> it.equipment in setOf("Indoor Rower", "Jump Rope")
            TemplateFamily.GYMNASTICS_LITE -> it.equipment in setOf("Jump Rope", "Bodyweight")
            TemplateFamily.DB_KB_GRIND -> it.equipment in setOf("Indoor Rower", "Jump Rope")
            TemplateFamily.TRX_SLIDER_CONTROL -> it.equipment in setOf("Jump Rope", "Bodyweight")
            TemplateFamily.DIRTY_METCON -> it.equipment in setOf("Bodyweight", "Punching Bag", "Jump Rope")
        }
    }

    private fun templateLowerPool(
        template: TemplateFamily,
        base: List<HomeGymMovementCatalog.Movement>
    ): List<HomeGymMovementCatalog.Movement> = prefer(base) {
        when (template) {
            TemplateFamily.ENGINE_STRENGTH -> it.equipment in setOf("Dumbbell", "Kettlebell", "Plyo Box")
            TemplateFamily.GYMNASTICS_LITE -> it.equipment in setOf("Bodyweight", "Plyo Box")
            TemplateFamily.DB_KB_GRIND -> it.equipment in setOf("Dumbbell", "Kettlebell")
            TemplateFamily.TRX_SLIDER_CONTROL -> it.equipment in setOf("Suspension Trainer", "Sliders")
            TemplateFamily.DIRTY_METCON -> it.equipment in setOf("Bodyweight", "Plyo Box", "Medicine Ball")
        }
    }

    private fun templatePullPool(
        template: TemplateFamily,
        base: List<HomeGymMovementCatalog.Movement>
    ): List<HomeGymMovementCatalog.Movement> = prefer(base) {
        when (template) {
            TemplateFamily.ENGINE_STRENGTH -> it.equipment in setOf("Dumbbell", "Pull-Up Bar", "Suspension Trainer")
            TemplateFamily.GYMNASTICS_LITE -> it.equipment in setOf("Pull-Up Bar", "Suspension Trainer")
            TemplateFamily.DB_KB_GRIND -> it.equipment in setOf("Dumbbell", "Pull-Up Bar")
            TemplateFamily.TRX_SLIDER_CONTROL -> it.equipment == "Suspension Trainer"
            TemplateFamily.DIRTY_METCON -> it.equipment in setOf("Pull-Up Bar", "Bodyweight", "Suspension Trainer")
        }
    }

    private fun templatePushPool(
        template: TemplateFamily,
        base: List<HomeGymMovementCatalog.Movement>
    ): List<HomeGymMovementCatalog.Movement> = prefer(base) {
        when (template) {
            TemplateFamily.ENGINE_STRENGTH -> it.equipment in setOf("Dumbbell", "Bodyweight", "Sliders")
            TemplateFamily.GYMNASTICS_LITE -> it.equipment in setOf("Bodyweight", "Pull-Up Bar", "Suspension Trainer")
            TemplateFamily.DB_KB_GRIND -> it.equipment in setOf("Dumbbell", "Bodyweight")
            TemplateFamily.TRX_SLIDER_CONTROL -> it.equipment in setOf("Suspension Trainer", "Sliders")
            TemplateFamily.DIRTY_METCON -> it.equipment in setOf("Bodyweight", "Plyo Box", "Sliders")
        }
    }

    private fun templateCorePool(
        template: TemplateFamily,
        base: List<HomeGymMovementCatalog.Movement>
    ): List<HomeGymMovementCatalog.Movement> = prefer(base) {
        when (template) {
            TemplateFamily.ENGINE_STRENGTH -> it.equipment in setOf("Ab Wheel", "Bodyweight", "Medicine Ball", "Pull-Up Bar")
            TemplateFamily.GYMNASTICS_LITE -> it.equipment in setOf("Bodyweight", "Pull-Up Bar", "Ab Wheel")
            TemplateFamily.DB_KB_GRIND -> it.equipment in setOf("Ab Wheel", "Medicine Ball", "Kettlebell", "Bodyweight")
            TemplateFamily.TRX_SLIDER_CONTROL -> it.equipment in setOf("Suspension Trainer", "Sliders")
            TemplateFamily.DIRTY_METCON -> it.equipment in setOf("Bodyweight", "Medicine Ball", "Pull-Up Bar")
        }
    }

    private fun templateConditioningPool(
        template: TemplateFamily,
        base: List<HomeGymMovementCatalog.Movement>
    ): List<HomeGymMovementCatalog.Movement> = prefer(base) {
        when (template) {
            TemplateFamily.ENGINE_STRENGTH -> it.equipment in setOf("Bodyweight", "Kettlebell", "Medicine Ball")
            TemplateFamily.GYMNASTICS_LITE -> it.equipment in setOf("Bodyweight", "Pull-Up Bar", "Suspension Trainer")
            TemplateFamily.DB_KB_GRIND -> it.equipment in setOf("Kettlebell", "Medicine Ball", "Bodyweight")
            TemplateFamily.TRX_SLIDER_CONTROL -> it.equipment in setOf("Suspension Trainer", "Sliders")
            TemplateFamily.DIRTY_METCON -> it.equipment in setOf("Bodyweight", "Plyo Box", "Medicine Ball", "Suspension Trainer")
        }
    }

    private inline fun prefer(
        base: List<HomeGymMovementCatalog.Movement>,
        predicate: (HomeGymMovementCatalog.Movement) -> Boolean
    ): List<HomeGymMovementCatalog.Movement> {
        val filtered = base.filter(predicate)
        return if (filtered.isNotEmpty()) filtered else base
    }

    /**
     * Enforces max 2 TRX exercises per session to avoid excessive strap
     * adjustment overhead within 60-second EMOM windows. Re-rolls excess
     * TRX picks from the same bucket pool. If no non-TRX alternative
     * exists in a bucket, keeps the original pick.
     */
    private fun capTrx(
        picks: MutableList<HomeGymMovementCatalog.Movement>,
        bucketPools: List<List<HomeGymMovementCatalog.Movement>>
    ) {
        val trxIndices = picks.indices.filter { picks[it].isTrx() }
        if (trxIndices.size <= MAX_TRX_PER_SESSION) return
        for (i in trxIndices.drop(MAX_TRX_PER_SESSION)) {
            val pool = bucketPools[i].filterNot { it.isTrx() || it.id in picks.map { p -> p.id } }
            if (pool.isNotEmpty()) picks[i] = pool.random()
        }
    }

    /**
     * Enforces that no two TRX exercises land in adjacent stations, including
     * the wraparound edge (last station → first station). Wraparound matters
     * in EMOM because stations loop continuously; in AMRAP because the block
     * cycles while the clock runs. After [capTrx] guarantees ≤2 TRX per
     * session, violations reduce to: "one pair of TRX picks at neighboring
     * positions mod N."
     *
     * Re-roll strategy: when position `i` and position `(i+1) mod N` are both
     * TRX, replace the latter with a non-TRX movement from its bucket,
     * excluding any movement already in [picks]. Pool-exhaustion is tolerated
     * — we accept the adjacency rather than fail generation.
     */
    private fun enforceTrxAdjacency(
        picks: MutableList<HomeGymMovementCatalog.Movement>,
        bucketPools: List<List<HomeGymMovementCatalog.Movement>>
    ) {
        val n = picks.size
        if (n < 2) return
        repeat(n) {
            val violation = (0 until n).firstOrNull { i ->
                val next = (i + 1) % n
                picks[i].isTrx() && picks[next].isTrx()
            } ?: return
            val replaceAt = (violation + 1) % n
            val usedIds = picks.map { it.id }.toSet()
            val pool = bucketPools[replaceAt]
                .filterNot { it.isTrx() || it.id in usedIds }
            if (pool.isEmpty()) return
            picks[replaceAt] = pool.random()
        }
    }

    private fun fingerprint(ids: List<String>): String = ids.sorted().joinToString(",")
}
