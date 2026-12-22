package com.natanael.phoneconnect.ble

import kotlin.math.abs
import kotlin.math.pow

/**
 * Menghaluskan pembacaan BLE RSSI dengan gabungan penolakan lonjakan (outlier)
 * dan Exponential Moving Average (EMA) agar estimasi jarak antar HP stabil.
 */
class RssiFilter(
    private val alpha: Double = 0.25,
    private val windowSize: Int = 5
) {
    private val samples = ArrayDeque<Int>(windowSize)
    private var smoothedRssi: Double? = null

    fun addSample(rawRssi: Int): Double {
        if (samples.size >= 3) {
            val median = samples.sorted()[samples.size / 2]
            // Tolak lonjakan ekstrem > 18 dBm dibanding median jendela terakhir
            if (abs(rawRssi - median) > 18) {
                val gentlyAdjusted = (median + rawRssi * 0.25) / 1.25
                return updateEma(gentlyAdjusted)
            }
        }

        if (samples.size >= windowSize) {
            samples.removeFirst()
        }
        samples.addLast(rawRssi)
        return updateEma(rawRssi.toDouble())
    }

    private fun updateEma(value: Double): Double {
        val prev = smoothedRssi
        val next = if (prev == null) value else (alpha * value + (1.0 - alpha) * prev)
        smoothedRssi = next
        return next
    }

    fun currentRssi(): Double? = smoothedRssi

    fun reset() {
        samples.clear()
        smoothedRssi = null
    }

    companion object {
        /**
         * Estimasi jarak (meter) menggunakan model log-distance path loss:
         * d = 10 ^ ((txPower - rssi) / (10 * n))
         */
        fun estimateDistanceMeters(
            rssi: Double,
            txPowerAt1m: Int = -59,
            pathLossExponent: Float = 2.2f
        ): Float {
            val exponent = (txPowerAt1m - rssi) / (10.0 * pathLossExponent.toDouble())
            val meters = 10.0.pow(exponent)
            return meters.toFloat().coerceIn(0.2f, 30.0f)
        }

        fun signalLabel(rssi: Double): String = when {
            rssi >= -60 -> "Sangat Dekat"
            rssi >= -72 -> "Dekat"
            rssi >= -82 -> "Sedang"
            rssi >= -90 -> "Jauh"
            else -> "Sangat Jauh"
        }
    }
}

/**
 * Penjaga hysteresis agar alarm tidak berkedip-kedip di sekitar batas jarak.
 */
class DistanceAlertTracker(
    private val requiredExceedTicks: Int = 2,
    private val hysteresisRatio: Float = 0.80f
) {
    private var exceedTicks = 0
    var isOutOfRange: Boolean = false
        private set
    var isAcknowledged: Boolean = false
        private set

    fun evaluate(distanceMeters: Float, thresholdMeters: Float): Boolean {
        if (distanceMeters > thresholdMeters) {
            exceedTicks++
            if (exceedTicks >= requiredExceedTicks) {
                isOutOfRange = true
                return !isAcknowledged
            }
            return false
        }

        // Reset hitungan jika sudah di bawah batas
        exceedTicks = 0
        if (distanceMeters <= thresholdMeters * hysteresisRatio) {
            isOutOfRange = false
            isAcknowledged = false
        }
        return false
    }

    fun markSignalLost(): Boolean {
        isOutOfRange = true
        return !isAcknowledged
    }

    fun acknowledge() {
        isAcknowledged = true
    }

    fun reset() {
        exceedTicks = 0
        isOutOfRange = false
        isAcknowledged = false
    }
}
