package com.pongbot.controller.model

import android.content.Context
import com.pongbot.controller.robot.Commands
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
 * [spin] is the difference between the wheels as a fraction of full speed (0..1), [speed] their average (-1..1).
 */
data class SpinInfo(val kind: SpinKind, val spin: Double, val speed: Double) {
    companion object {
        fun of(top: Int, bottom: Int): SpinInfo {
            val difference = (top - bottom).toDouble() / Commands.PWM_MAX
            val kind = when {
                abs(difference) < 0.01 -> SpinKind.NONE
                difference > 0 -> SpinKind.TOPSPIN
                else -> SpinKind.BACKSPIN
            }
            return SpinInfo(kind, abs(difference).coerceAtMost(1.0), (top + bottom) / 2.0 / Commands.PWM_MAX)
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

    /** Topspin and backspin are the settings tested on the robot. */
    val shots = listOf(
        ShotPreset("Topspin", top = 750, bottom = 0, tilt = 500, builtIn = true, tested = true),
        ShotPreset("Backspin", top = 500, bottom = 600, tilt = 450, builtIn = true, tested = true),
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
        const val KEY_DEVICE_ADDRESS = "device_address"
        const val KEY_DEVICE_NAME = "device_name"
    }
}
