package app.seb3thehacker.gearslip.car

import android.os.SystemClock
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.Wire
import app.seb3thehacker.gearslip.notify.CarMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Whether the car is moving, and what that locks: the driving lock's one source of truth.
 *
 * Movement alone decides. Sources, best first:
 *  1. The car's speed (sensor 3), fresh within [FRESH_MS]. Above [MOVING_MPS] locks everything
 *     a moving car locks.
 *  2. The phone's GPS ([CarMotion]), on the same threshold.
 *  3. Only with neither, the car's driving status (sensor 13): DrivingStatusData
 *     { int32 status = 1 } is a bitmask of [Restriction]s, 0 for none. Many cars set it by gear
 *     or parking brake, so it doesn't count while there's a speed to go by.
 *
 * The lock comes on at once, but goes off only after [SETTLE_MS] of standing still, so a stop at
 * a light doesn't flicker it. Debug builds can pretend to move, for testing at a desk.
 */
object DrivingState {

    /** Android Auto's DrivingStatus bits. */
    enum class Restriction(val bit: Int) {
        VIDEO(1),
        KEYBOARD(2),
        VOICE(4),
        CONFIG(8),
        MESSAGE_LENGTH(16),
    }

    enum class Source { NONE, CAR_STATUS, CAR_SPEED, PHONE_GPS, PRETEND }

    data class State(
        val moving: Boolean = false,
        val restrictions: Set<Restriction> = emptySet(),
        val source: Source = Source.NONE,
    ) {
        val locked: Boolean get() = restrictions.isNotEmpty()
        fun restricts(r: Restriction): Boolean = r in restrictions
    }

    /** What a moving car locks when it doesn't say for itself. Voice stays: it's the safe way in. */
    private val MOVING_RESTRICTIONS = setOf(
        Restriction.VIDEO, Restriction.KEYBOARD, Restriction.CONFIG, Restriction.MESSAGE_LENGTH,
    )

    private const val MOVING_MPS = 2.0f      // about 7 km/h
    private const val FRESH_MS = 5_000L
    private const val SETTLE_MS = 3_000L
    private const val TICK_MS = 500L
    private const val SENSOR_DRIVING_STATUS = 13

    private val flow = MutableStateFlow(State())
    val state: StateFlow<State> = flow

    /** Shorthands for code that reads the lock once rather than watching it. */
    val moving: Boolean get() = flow.value.moving
    val locked: Boolean get() = flow.value.locked

    private val pretendFlow = MutableStateFlow(false)
    /** Debug builds only: act as if the car were moving. Release builds ignore it. */
    val pretendMoving: StateFlow<Boolean> = pretendFlow

    fun setPretendMoving(on: Boolean) {
        pretendFlow.value = on && BuildConfig.DEV_BUILD
        evaluate()
    }

    /** The car's last driving status this connection, or null if it never sent one. */
    @Volatile private var carStatus: Int? = null
    /** When the raw signal last said "moving" or "restricted", for the settle delay. */
    private var lastActiveAt = 0L
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                evaluate()
                delay(TICK_MS)
            }
        }
    }

    /** The car went away: back to parked, and forget what it said. */
    fun stop() {
        job?.cancel()
        job = null
        carStatus = null
        lastActiveAt = 0L
        flow.value = State()
    }

    /** Called with each SensorBatch; picks out the driving status, if this one carries it. */
    fun onSensorEvent(body: ByteArray) {
        val bytes = Wire.allBytes(Wire.fields(body), SENSOR_DRIVING_STATUS).lastOrNull() ?: return
        val status = Wire.varint(Wire.fields(bytes), 1)?.toInt() ?: 0
        if (status != carStatus) {
            GearslipLog.i("driving lock: car's driving status is $status")
            carStatus = status
        }
        evaluate()
    }

    @Synchronized
    private fun evaluate() {
        val now = SystemClock.elapsedRealtime()
        val raw = rawState()
        val next = if (raw.locked || raw.moving) {
            lastActiveAt = now
            raw
        } else if (flow.value.locked && now - lastActiveAt < SETTLE_MS) {
            // Still settling: keep the lock as it was until the car has stood still long enough.
            flow.value
        } else {
            raw
        }
        if (next != flow.value) {
            if (next.locked != flow.value.locked) {
                GearslipLog.i("driving lock: ${if (next.locked) "on" else "off"} (${next.source}, ${next.restrictions.joinToString()})")
                // Parked: whatever a passenger unlocked ends here, so the next drive starts locked.
                if (!next.locked) DrivingLock.clear()
            }
            flow.value = next
        }
    }

    private fun rawState(): State {
        if (pretendFlow.value) return State(true, MOVING_RESTRICTIONS, Source.PRETEND)
        val speed = CarData.state.value.let { s ->
            val at = s.updatedAt[CarData.SPEED] ?: 0L
            if (s.speedMps != null && System.currentTimeMillis() - at < FRESH_MS) s.speedMps else null
        }
        val moving = when {
            speed != null -> speed > MOVING_MPS
            CarMotion.hasFix -> CarMotion.moving
            else -> null
        }
        if (moving != null) {
            val source = if (speed != null) Source.CAR_SPEED else Source.PHONE_GPS
            return State(moving, if (moving) MOVING_RESTRICTIONS else emptySet(), source)
        }
        // Nothing says how fast we're going: take the car's word for what's locked.
        val status = carStatus ?: return State()
        val restrictions = Restriction.entries.filter { status and it.bit != 0 }.toSet()
        return State(restrictions.isNotEmpty(), restrictions, Source.CAR_STATUS)
    }
}
