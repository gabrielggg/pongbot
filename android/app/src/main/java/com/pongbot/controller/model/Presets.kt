package com.pongbot.controller.model

import android.content.Context
import com.pongbot.controller.robot.Commands
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.robot.PairedDevice
import com.pongbot.controller.robot.ProgramSpec
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** A saved ball program. */
data class DrillPreset(val name: String, val program: ProgramSpec, val builtIn: Boolean = false)

/**
 * A shot: the two launcher wheels and, optionally, the tilt (shot height) in steps from home.
 * Wheel speeds are PWM values from -4095 to 4095; negative turns a wheel backwards.
 */
data class ShotPreset(
    val name: String,
    val top: Int,
    val bottom: Int,
    val tilt: Int? = null,
    val builtIn: Boolean = false,
    val tested: Boolean = false,
) {
    val spin: SpinInfo get() = SpinInfo.of(top, bottom)
}

enum class SpinKind(val label: String) { TOPSPIN("Topspin"), BACKSPIN("Backspin"), NONE("No spin") }

/**
 * Spin and speed from the two wheels. The top wheel turning faster gives topspin, the bottom one backspin.
 * [spin] is the difference between the wheels as a fraction of full power (0..1), [speed] their average (-1..1), the
 * same way the wheels' own percentages count: B2048, the most they're allowed, is 50 %.
 */
data class SpinInfo(val kind: SpinKind, val spin: Double, val speed: Double) {
    companion object {
        fun of(top: Int, bottom: Int): SpinInfo {
            val difference = (top - bottom).toDouble() / Commands.PWM_FULL
            val kind = when {
                abs(difference) < 0.01 -> SpinKind.NONE
                difference > 0 -> SpinKind.TOPSPIN
                else -> SpinKind.BACKSPIN
            }
            return SpinInfo(kind, abs(difference).coerceAtMost(1.0), (top + bottom) / 2.0 / Commands.PWM_FULL)
        }
    }
}

object BuiltInPresets {
    val drills = listOf(
        DrillPreset("Classic", ProgramSpec(3, 5, 3, 2.0), builtIn = true),
        DrillPreset("Warm-up", ProgramSpec(0, 6, 0, 2.5), builtIn = true),
        DrillPreset("Whole table", ProgramSpec(2, 2, 2, 1.5), builtIn = true),
        DrillPreset("Side to side", ProgramSpec(2, 0, 2, 1.5), builtIn = true),
        DrillPreset("Left focus", ProgramSpec(4, 1, 0, 1.8), builtIn = true),
        DrillPreset("Right focus", ProgramSpec(0, 1, 4, 1.8), builtIn = true),
        DrillPreset("Footwork", ProgramSpec(1, 1, 1, 1.0), builtIn = true),
    )

    /**
     * Topspin, Backspin (a long ball) and Short backspin are the settings tested on the robot. Long topspin isn't:
     * like any untested wheels, the app works out its ball speed from the wheels (about 8.8 m/s for B1000 b0), which
     * reaches the far end at about t495. Test balls tell the app how it really flies.
     */
    val shots = listOf(
        ShotPreset("Topspin", top = 750, bottom = 0, tilt = 500, builtIn = true, tested = true),
        ShotPreset("Long topspin", top = 1000, bottom = 0, tilt = 480, builtIn = true),
        ShotPreset("Backspin", top = 500, bottom = 600, tilt = 450, builtIn = true, tested = true),
        ShotPreset("Short backspin", top = 0, bottom = 600, tilt = 500, builtIn = true, tested = true),
        ShotPreset("No spin", top = 600, bottom = 600, tilt = null, builtIn = true),
    )
}

/** The user's presets and the last robot, kept on the phone. */
class PresetStore(context: Context) {
    private val prefs = context.getSharedPreferences("pongbot", Context.MODE_PRIVATE)

    fun loadDrills(): List<DrillPreset> = readArray(KEY_DRILLS) { o ->
        DrillPreset(
            name = o.getString("name"),
            program = ProgramSpec(o.getInt("left"), o.getInt("center"), o.getInt("right"), o.getDouble("seconds")),
        )
    }

    fun saveDrills(drills: List<DrillPreset>) = writeArray(KEY_DRILLS, drills.filterNot { it.builtIn }) { d ->
        JSONObject()
            .put("name", d.name)
            .put("left", d.program.left)
            .put("center", d.program.center)
            .put("right", d.program.right)
            .put("seconds", d.program.secondsPerBall)
    }

    fun loadShots(): List<ShotPreset> = readArray(KEY_SHOTS) { o ->
        ShotPreset(
            name = o.getString("name"),
            top = o.getInt("top"),
            bottom = o.getInt("bottom"),
            tilt = if (o.has("tilt")) o.getInt("tilt") else null,
        )
    }

    fun saveShots(shots: List<ShotPreset>) = writeArray(KEY_SHOTS, shots.filterNot { it.builtIn }) { s ->
        JSONObject().put("name", s.name).put("top", s.top).put("bottom", s.bottom).apply {
            if (s.tilt != null) put("tilt", s.tilt)
        }
    }

    fun loadTargetPresets(): List<TargetPreset> = readArray(KEY_TARGET_PRESETS) { o ->
        TargetPreset(o.getString("name"), readTargetProgram(o.getJSONObject("program")))
    }

    fun saveTargetPresets(presets: List<TargetPreset>) = writeArray(KEY_TARGET_PRESETS, presets.filterNot { it.builtIn }) { p ->
        JSONObject().put("name", p.name).put("program", writeTargetProgram(p.program))
    }

    /** The targets on the Drill tab, kept between visits. */
    fun loadTargets(): TargetProgram? = try {
        prefs.getString(KEY_TARGETS, null)?.let { readTargetProgram(JSONObject(it)) }
    } catch (e: Exception) {
        null
    }

    fun saveTargets(program: TargetProgram) {
        prefs.edit().putString(KEY_TARGETS, writeTargetProgram(program).toString()).apply()
    }

    fun loadCalibration(): Calibration = try {
        prefs.getString(KEY_CALIBRATION, null)?.let { text ->
            val o = JSONObject(text)
            val tests = o.getJSONArray("tests")
            // Older saves kept tilt in degrees from home, worked out with a tilt gear ratio (64/21 if they don't say)
            val oldStepsPerDegree = Geometry.STEPS_PER_REV * 8 * o.optDouble("tiltGearRatio", OLD_TILT_GEAR_RATIO) / 360.0
            val version = o.optInt("version", 1)
            Calibration(
                // Saves from before the robot's place was measured carry the old default, 10 cm behind the end line
                behindEndLine = o.optDouble("behind", Calibration.DEFAULT_BEHIND_END_LINE)
                    .let { if (version < 3 && it == OLD_DEFAULT_BEHIND) Calibration.DEFAULT_BEHIND_END_LINE else it },
                // Saves from before the gun was known to sit on the center line carry the old default, 38 cm right
                gunLateral = o.optDouble("gunLateral", Calibration.DEFAULT_GUN_LATERAL)
                    .let { if (version < 4 && it == OLD_DEFAULT_GUN_LATERAL) Calibration.DEFAULT_GUN_LATERAL else it },
                homeAtCenter = o.optBoolean("homeAtCenter", true),
                gunHeight = o.optDouble("gunHeight", Calibration.DEFAULT_GUN_HEIGHT),
                tilt = TiltGeometry(
                    // Saves from before the tilt was measured carry the old default, t500, as if chosen
                    // Saves carry the default of their day, as if chosen: t500, then t400 until the rest was measured
                    levelSteps = o.optInt("levelTilt", TiltGeometry.DEFAULT_LEVEL_STEPS).let {
                        when {
                            version < 2 && it == OLD_DEFAULT_LEVEL -> TiltGeometry.DEFAULT_LEVEL_STEPS
                            version < 5 && it == PREVIOUS_DEFAULT_LEVEL -> TiltGeometry.DEFAULT_LEVEL_STEPS
                            else -> it
                        }
                    },
                    // 53° was the rest angle before it was measured (60°): a save with it set takes the measured one
                    restAngle = (if (o.has("restAngle")) o.getDouble("restAngle") else null)
                        ?.takeUnless { version < 5 && abs(it - OLD_REST_ANGLE) < 0.5 },
                ),
                tests = (0 until tests.length()).mapNotNull { readTest(tests.getJSONObject(it), oldStepsPerDegree) },
            )
        } ?: Calibration()
    } catch (e: Exception) {
        Calibration()
    }

    fun saveCalibration(calibration: Calibration) {
        val tests = JSONArray()
        calibration.tests.forEach { tests.put(writeTest(it)) }
        val o = JSONObject()
            .put("version", CALIBRATION_VERSION)
            .put("behind", calibration.behindEndLine)
            .put("gunHeight", calibration.gunHeight)
            .put("gunLateral", calibration.gunLateral)
            .put("homeAtCenter", calibration.homeAtCenter)
            .put("levelTilt", calibration.tilt.levelSteps)
            .put("tests", tests)
        calibration.tilt.restAngle?.let { o.put("restAngle", it) }
        prefs.edit().putString(KEY_CALIBRATION, o.toString()).apply()
    }

    private fun readStyle(o: JSONObject): ShotStyle? = try {
        ShotStyle(SpinKind.valueOf(o.getString("kind")), Level.valueOf(o.getString("level")))
    } catch (e: Exception) {
        null
    }

    private fun readTargetProgram(o: JSONObject): TargetProgram {
        val array = o.getJSONArray("targets")
        val targets = (0 until array.length()).map { i ->
            val t = array.getJSONObject(i)
            val spinJson = t.getJSONObject("spin")
            val spin = SpinChoice(
                spinJson.getString("name"),
                spinJson.getInt("top"),
                spinJson.getInt("bottom"),
                if (spinJson.has("tilt")) spinJson.getInt("tilt") else null,
            )
            Target(
                id = t.getLong("id"),
                // Saved before the band by the net was off limits, a target there moves to its edge
                point = Table.clampTarget(TablePoint(t.getDouble("depth"), t.getDouble("lateral"))),
                // Saved before targets were all training balls, a shot picked by hand becomes an intermediate training
                // ball with the same spin
                style = t.optJSONObject("style")?.let { readStyle(it) } ?: ShotStyle(spin.kind, Level.INTERMEDIATE),
                balls = t.getInt("balls").coerceIn(1, Target.MAX_BALLS),
                spin = spin,
            )
        }
        return TargetProgram(targets.take(TargetProgram.MAX_TARGETS), o.getDouble("seconds"))
    }

    private fun writeTargetProgram(program: TargetProgram): JSONObject {
        val array = JSONArray()
        program.targets.forEach { t ->
            val spin = JSONObject().put("name", t.spin.name).put("top", t.spin.top).put("bottom", t.spin.bottom)
            if (t.spin.tilt != null) spin.put("tilt", t.spin.tilt)
            array.put(
                JSONObject()
                    .put("id", t.id)
                    .put("depth", t.point.depth)
                    .put("lateral", t.point.lateral)
                    .put("balls", t.balls)
                    .put("spin", spin)
                    .put("style", JSONObject().put("kind", t.style.kind.name).put("level", t.style.level.name)),
            )
        }
        return JSONObject().put("seconds", program.secondsPerBall).put("targets", array)
    }

    private fun readTest(o: JSONObject, oldStepsPerDegree: Double): TestBall? {
        val landing = when (o.getString("landing")) {
            "spot" -> Landing.Spot(TablePoint(o.getDouble("depth"), o.getDouble("lateral")))
            "net" -> Landing.Net
            "long" -> Landing.Long
            else -> return null
        }
        val aimedAt = if (o.has("aimDepth")) TablePoint(o.getDouble("aimDepth"), o.getDouble("aimLateral")) else null
        val tilt8 = if (o.has("tilt8")) o.getDouble("tilt8") else o.getDouble("tilt") * oldStepsPerDegree
        return TestBall(Wheels(o.getInt("top"), o.getInt("bottom")), o.getDouble("pan"), tilt8, landing, aimedAt)
    }

    private fun writeTest(test: TestBall): JSONObject {
        val o = JSONObject()
            .put("top", test.wheels.top)
            .put("bottom", test.wheels.bottom)
            .put("pan", test.panDeg)
            .put("tilt8", test.tilt8)
        when (val landing = test.landing) {
            is Landing.Spot -> o.put("landing", "spot").put("depth", landing.point.depth).put("lateral", landing.point.lateral)
            Landing.Net -> o.put("landing", "net")
            Landing.Long -> o.put("landing", "long")
        }
        test.aimedAt?.let { o.put("aimDepth", it.depth).put("aimLateral", it.lateral) }
        return o
    }

    fun lastDevice(): PairedDevice? {
        val address = prefs.getString(KEY_DEVICE_ADDRESS, null) ?: return null
        return PairedDevice(prefs.getString(KEY_DEVICE_NAME, null) ?: address, address)
    }

    fun saveLastDevice(device: PairedDevice) {
        prefs.edit().putString(KEY_DEVICE_ADDRESS, device.address).putString(KEY_DEVICE_NAME, device.name).apply()
    }

    private fun <T> readArray(key: String, read: (JSONObject) -> T): List<T> = try {
        val array = JSONArray(prefs.getString(key, "[]"))
        (0 until array.length()).map { read(array.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun <T> writeArray(key: String, items: List<T>, write: (T) -> JSONObject) {
        val array = JSONArray()
        items.forEach { array.put(write(it)) }
        prefs.edit().putString(key, array.toString()).apply()
    }

    private companion object {
        const val KEY_DRILLS = "drills"
        const val KEY_SHOTS = "shots"
        const val KEY_TARGET_PRESETS = "target_programs"
        const val KEY_TARGETS = "targets"
        const val KEY_CALIBRATION = "calibration"
        const val OLD_TILT_GEAR_RATIO = 64.0 / 21.0
        const val OLD_DEFAULT_LEVEL = 500
        const val PREVIOUS_DEFAULT_LEVEL = 400
        const val OLD_DEFAULT_BEHIND = 0.10
        const val OLD_DEFAULT_GUN_LATERAL = 0.38
        const val OLD_REST_ANGLE = 53.0
        const val CALIBRATION_VERSION = 5
        const val KEY_DEVICE_ADDRESS = "device_address"
        const val KEY_DEVICE_NAME = "device_name"
    }
}
