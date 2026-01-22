// domain/score/SnrCalculator.kt
package com.example.rush_hz_plus.domain.score

import kotlin.math.pow
import kotlin.math.sqrt

object SnrCalculator {
    private const val NOISE_WINDOW_SIZE = 30 // 최근 30프레임
    private val noiseRmsBuffer = ArrayDeque<Double>(NOISE_WINDOW_SIZE)

    fun calculate(buffer: ShortArray): Float {
        // 현재 프레임 RMS 계산
        var sum = 0.0
        for (sample in buffer) {
            sum += sample.toDouble().pow(2.0)
        }
        val currentRms = sqrt(sum / buffer.size)

        // 노이즈 버퍼 업데이트 (고정 크기 유지)
        if (noiseRmsBuffer.size >= NOISE_WINDOW_SIZE) {
            noiseRmsBuffer.removeFirst()
        }
        noiseRmsBuffer.addLast(currentRms)

        // 최근 프레임 평균 RMS를 노이즈 기준으로 사용
        val noiseRms = if (noiseRmsBuffer.isNotEmpty()) {
            noiseRmsBuffer.average()
        } else {
            1.0 // 기본값
        }

        // 상대적인 SNR (dB 단위 아님, 비율 기반)
        val snrRatio = if (noiseRms > 0) currentRms / noiseRms else 1.0

        return when {
            snrRatio < 0.5 -> 10f   // 현재 신호가 노이즈보다 훨씬 작음 → 조용함
            snrRatio > 2.0 -> -10f  // 현재 신호가 노이즈보다 훨씬 큼 → 시끄러움 (긴급 신호)
            else -> 0f              // 보통
        }
    }
}