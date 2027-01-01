package app.seb3thehacker.gearslip.car

import android.content.Context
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
 *  1. The car's speed (sensor 3, or what a CarPlay car sends), fresh within [FRESH_MS]. Above
 *     [MOVING_MPS] locks everything a moving car locks.
 *  2. The phone's GPS ([CarMotion]), on the same threshold.
 *  3. Only with neither, the car's driving status (sensor 13): DrivingStatusData
 *     { int32 status = 1 } is a bitmask of [Restriction]s, 0 for none. Many cars set it by gear
 *     or parking brake, so it doesn't count while there's a speed to go by.
 *
 * With no speed, a car whose gear (sensor 8) says Park is parked. The parking brake doesn't count:
 * aftermarket units are often wired to report it always on.
 *
 * With none of them, Gearslip doesn't guess that the car is parked: see [MotionJudge].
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

    enum class Source { NONE, CAR_STATUS, CAR_SPEED, PHONE_GPS, PRETEND, CAR_PARK, LOST, UNKNOWN, CONFIRMED }

    data class State(
        val moving: Boolean = false,
        val restrictions: Set<Restriction> = emptySet(),
        val source: Source = Source.NONE,
    ) {
        /** The full lock. Not knowing ([Source.UNKNOWN]) holds back only what [restricts] says. */
        val locked: Boolean get() = restrictions.isNotEmpty() && source != Source.UNKNOWN
        /** Nothing says whether the car moves, so a person may say it's parked. */
        val canConfirmParked: Boolean get() = source == Source.LOST || source == Source.UNKNOWN
        fun restricts(r: Restriction): Boolean = r in restrictions
    }

    /** What a moving car locks when it doesn't say for itself. Voice stays: it's the safe way in. */
    internal val MOVING_RESTRICTIONS = setOf(
        Restriction.VIDEO, Restriction.KEYBOARD, Restriction.CONFIG, Restriction.MESSAGE_LENGTH,
    )

    internal const val MOVING_MPS = 2.0f      // about 7 km/h
    private const val FRESH_MS = 5_000L
    private const val SETTLE_MS = 3_000L
    private const val TICK_MS = 500L
    private const val SENSOR_GEAR = 8
    private const val SENSOR_DRIVING_STATUS = 13
    internal const val GEAR_PARK = 101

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
    /** The gear the car last sent, or null. It sends one only when it changes. */
    @Volatile private var carGear: Int? = null
    /** What a CarPlay car last sent, in metres per second, and when. */
    @Volatile private var carPlaySpeed: Pair<Float, Long>? = null
    private var judge = MotionJudge()
    private var app: Context? = null
    /** When the raw signal last said "moving" or "restricted", for the settle delay. */
    private var lastActiveAt = 0L
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start(context: Context) {
        if (job?.isActive == true) return
        app = context.applicationContext
        job = scope.launch {
            while (isActive) {
                evaluate()
                delay(TICK_MS)
            }
        }
    }

    /** The car went away: back to parked, and forget what it said. */
    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        carPlaySpeed = null
        judge = MotionJudge()
        carStatus = null
        carGear = null
        lastActiveAt = 0L
        flow.value = State()
    }

    /** Called with each SensorBatch; picks out the gear and the driving status, if this one carries them. */
    fun onSensorEvent(body: ByteArray) {
        Wire.allBytes(Wire.fields(body), SENSOR_GEAR).lastOrNull()?.let { bytes ->
            val gear = Wire.varint(Wire.fields(bytes), 1)?.toInt()
            if ((gear == GEAR_PARK) != (carGear == GEAR_PARK)) {
                GearslipLog.i("driving lock: the car is ${if (gear == GEAR_PARK) "in Park" else "out of Park"}")
            }
            carGear = gear
        }
        val bytes = Wire.allBytes(Wire.fields(body), SENSOR_DRIVING_STATUS).lastOrNull() ?: return
        val status = Wire.varint(Wire.fields(bytes), 1)?.toInt() ?: 0
        if (status != carStatus) {
            GearslipLog.i("driving lock: car's driving status is $status")
            carStatus = status
        }
        evaluate()
    }

    /** A CarPlay car sent its speed. */
    fun onCarPlaySpeed(metersPerSecond: Float) {
        carPlaySpeed = metersPerSecond to SystemClock.elapsedRealtime()
    }

    /** Someone said on the phone that the car is parked. It holds until the car is seen moving. */
    @Synchronized
    fun confirmParked() {
        if (!flow.value.canConfirmParked) return
        GearslipLog.i("driving lock: someone confirmed on the phone that the car is parked")
        judge.confirmParked()
        lastActiveAt = 0L
        evaluate()
    }

    @Synchronized
    private fun evaluate() {
        // A tick already under way as the car left must not bring the lock back.
        if (job == null) return
        // Picks up location allowed after the car connected.
        app?.let(CarMotion::start)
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
            if (next.source != flow.value.source && next.canConfirmParked) {
                GearslipLog.i("driving lock: no speed from the car or the phone (${next.source})")
            }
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
        val now = SystemClock.elapsedRealtime()
        val androidAuto = CarData.state.value.let { s ->
            s.speedMps?.let { Reading(it, System.currentTimeMillis() - (s.updatedAt[CarData.SPEED] ?: 0L) < FRESH_MS) }
        }
        val carPlay = carPlaySpeed?.let { (speed, at) -> Reading(speed, now - at < FRESH_MS) }
        return judge.judge(
            car = androidAuto ?: carPlay,
            gpsMoving = if (CarMotion.hasFix) CarMotion.moving else null,
            status = carStatus,
            inPark = carGear == GEAR_PARK,
            now = now,
        )
    }
}

/** A speed the car sent, in metres per second, and whether it's recent. */
internal class Reading(val speed: Float, val fresh: Boolean)

/**
 * Turns what the car and the phone say into a [DrivingState.State], for one connection.
 *
 * With no speed, a car in Park is parked. Otherwise the lock doesn't fall open:
 *  - A car last seen moving stays locked, as in a tunnel.
 *  - Otherwise only [DrivingState.Restriction.VIDEO] is held back: video, the browser, screen
 *    sharing, and phone apps not made for driving. Typing stays, so a driver in a garage with no
 *    GPS can still enter a destination.
 *
 * Either way someone can say on the phone that the car is parked, until it's seen moving again.
 */
internal class MotionJudge {
    private var wasMoving = false
    private var confirmedParked = false
    /** The car has sent a speed above zero, so its zero means something. Some units send only zeros. */
    private var speedProven = false
    /** Likewise for the driving status, which LIVI and aftermarket units leave at 0 at any speed. */
    private var statusProven = false

    /** Since when the car has moved while its gear said Park, or null. */
    private var movingInParkSince: Long? = null
    /** Its gear kept saying Park on the move, so it means nothing on this car. */
    private var parkDisproven = false

    fun confirmParked() {
        confirmedParked = true
        wasMoving = false
    }

    fun judge(car: Reading?, gpsMoving: Boolean?, status: Int?, inPark: Boolean, now: Long): DrivingState.State {
        val carMoving = car?.let { it.speed > DrivingState.MOVING_MPS }
        if (carMoving == true) speedProven = true
        val fresh = carMoving?.takeIf { car.fresh }
        (fresh ?: gpsMoving)?.let { moving ->
            wasMoving = moving
            if (moving) confirmedParked = false
            // The GPS lags behind a car that has just parked, so only a long disagreement counts.
            if (!moving || !inPark) {
                movingInParkSince = null
            } else {
                val since = movingInParkSince ?: now.also { movingInParkSince = it }
                if (now - since >= PARK_DOUBT_MS) parkDisproven = true
            }
            return DrivingState.State(
                moving,
                if (moving) DrivingState.MOVING_RESTRICTIONS else emptySet(),
                if (fresh != null) DrivingState.Source.CAR_SPEED else DrivingState.Source.PHONE_GPS,
            )
        }
        if (inPark && !parkDisproven) {
            wasMoving = false
            return DrivingState.State(source = DrivingState.Source.CAR_PARK)
        }
        // Nothing says how fast we're going: take the car's word for what's locked.
        if (status != null && status != 0) {
            statusProven = true
            val restrictions = DrivingState.Restriction.entries.filter { status and it.bit != 0 }.toSet()
            if (restrictions.isNotEmpty()) return DrivingState.State(true, restrictions, DrivingState.Source.CAR_STATUS)
        }
        if (status == 0 && statusProven) {
            wasMoving = false
            return DrivingState.State(source = DrivingState.Source.CAR_STATUS)
        }
        // A car may send its speed only when it changes, so its last word was that it stopped.
        if (carMoving == false && speedProven && !wasMoving) return DrivingState.State(source = DrivingState.Source.CAR_SPEED)
        return when {
            confirmedParked -> DrivingState.State(source = DrivingState.Source.CONFIRMED)
            wasMoving -> DrivingState.State(true, DrivingState.MOVING_RESTRICTIONS, DrivingState.Source.LOST)
            else -> DrivingState.State(false, setOf(DrivingState.Restriction.VIDEO), DrivingState.Source.UNKNOWN)
        }
    }
    companion object {
        /** Longer than a phone fix stays fresh, so a stale one can't disprove Park by itself. */
        const val PARK_DOUBT_MS = 20_000L
    }
}
