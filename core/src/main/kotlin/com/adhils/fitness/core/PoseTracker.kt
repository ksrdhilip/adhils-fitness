package com.adhils.fitness.core

/** Connects camera frames to [PoseEngine] with one clock per session, so frame times always move forward. */
class PoseTracker(private val exercise: Exercise, movementCues: Boolean, private val elapsedMs: () -> Long = monotonic()) {
    private val engine = PoseEngine(exercise.effectiveCamera, movementCues)
    private var lastFrame = 0L
    var latest = PoseObservation(); private set

    /** An empty list means nobody was found, which stops the count. */
    fun frame(joints: List<Joint>, aspectRatio: Float): PoseObservation {
        lastFrame = elapsedMs()
        if (exercise.autoCounted) latest = engine.update(PoseFrame(lastFrame, joints, aspectRatio))
        return latest
    }
    /** Call regularly: when frames stop arriving, tracking has stopped too. */
    fun check(): PoseObservation {
        if (latest.tracking && elapsedMs() - lastFrame > 1500) latest = engine.pause()
        return latest
    }
    fun pause(): PoseObservation { latest = engine.pause(); return latest }

    companion object {
        fun monotonic(): () -> Long { val start = kotlin.time.TimeSource.Monotonic.markNow(); return { start.elapsedNow().inWholeMilliseconds } }
    }
}
