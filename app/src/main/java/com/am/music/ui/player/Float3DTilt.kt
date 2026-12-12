package com.am.music.ui.player

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * 手机姿态（相对「第一次拿到数据时」那个角度）→ 两个 -1..1 的偏移。
 *
 * 移植自 3D-Float-for-iOS 的 `FLWMotion`：
 * - 用姿态向量算 roll / pitch，减掉基准角度，得到相对增量，不跟设备的绝对朝向绑定；
 * - 除以 0.45 弧度归一，再限幅到 ±1，正常手腕转动的量程刚好铺满；
 * - 取不到传感器（平板、模拟器、部分机型）时静默降级，画面只剩呼吸和拖拽倾斜，
 *   绝不因为「没有陀螺仪」让播放页报警或空一块。
 */
internal data class Float3DTilt(
    val x: Float = 0f,
    val y: Float = 0f,
    val available: Boolean = false,
)

@Composable
internal fun rememberFloat3DTilt(enabled: Boolean = true): Float3DTilt {
    val context = LocalContext.current
    var tilt by remember { mutableStateOf(Float3DTilt()) }

    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (manager == null || sensor == null) return@DisposableEffect onDispose { }

        val rotation = FloatArray(9)
        val angles = FloatArray(3)
        var basePitch = 0f
        var baseRoll = 0f
        var hasBase = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
                SensorManager.getOrientation(rotation, angles)
                val pitch = angles[1]
                val roll = angles[2]
                if (!hasBase) {
                    basePitch = pitch
                    baseRoll = roll
                    hasBase = true
                }
                val targetX = (wrapAngle(pitch - basePitch) / 0.45f).coerceIn(-1f, 1f)
                val targetY = (wrapAngle(roll - baseRoll) / 0.45f).coerceIn(-1f, 1f)
                // 一阶低通：传感器 50Hz 直出会让封面抖成筛子，跟手但不能毛刺
                val sx = tilt.x + (targetX - tilt.x) * SMOOTHING
                val sy = tilt.y + (targetY - tilt.y) * SMOOTHING
                if (kotlin.math.abs(sx - tilt.x) < 0.002f && kotlin.math.abs(sy - tilt.y) < 0.002f) return
                tilt = Float3DTilt(x = sx, y = sy, available = true)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        runCatching { manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME) }
        onDispose { runCatching { manager.unregisterListener(listener) } }
    }
    return tilt
}

private const val SMOOTHING = 0.18f

private fun wrapAngle(value: Float): Float {
    var v = value
    while (v > Math.PI.toFloat()) v -= (Math.PI * 2).toFloat()
    while (v < -Math.PI.toFloat()) v += (Math.PI * 2).toFloat()
    return v
}
