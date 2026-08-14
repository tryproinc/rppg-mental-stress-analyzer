package com.example.hrv.core

import kotlin.math.*
import kotlin.math.roundToInt

/**
 * Python版 rppg.py の RppgProcessor を忠実に移植。
 * 依存: FftUtils (JTransforms経由) のみ。Android非依存。
 *
 * signal フォーマット: List<DoubleArray> または List<List<Double>>
 *   各行 = [timestamp_sec, r, g, b, roi_valid(1.0/0.0)]
 *   roi_valid は省略可 (省略時は有効扱い)
 */
data class RppgResult(
    val valid: Boolean = false,
    val mode: String = "hr",
    val hrBpm: Double = 0.0,
    val hrvRmssdMs: Double = 0.0,
    val hrvSdnnMs: Double = 0.0,
    val hrvPnn50Pct: Double = 0.0,
    val lfHf: Double = 0.0,
    val ibiMs: List<Double> = emptyList(),
    val snrDb: Double = 0.0,
    val usedSec: Double = 0.0,
    val fpsEffective: Double = 0.0,
    val beatCount: Int = 0,
    val message: String = "",
    /**
     * 脈波の信号対雑音比 = 生理帯(RPPG_BAND_LOW_HZ〜HIGH_HZ)の最大パワー ÷
     * センサーノイズ床(NOISE_LOW_HZ〜NOISE_HIGH_HZ帯の中央値パワー)。
     *
     * 実運用のカメラrPPG(VitalsFusion実機・187セッション)を解析した結果、失敗の原因は
     * 「低周波の妨害に真の脈波が競り負ける」のではなく、多くの場合**脈波そのものが
     * ノイズ床に埋もれて存在しない**ことだった(成功群の中央値506 vs 失敗群112、約4.5倍差)。
     * 存在しない信号は後処理では取り出せないため、検出して「信頼度低」として扱うのが
     * 唯一有効な対処。0.0 = 算出不能(フレーム不足等)。
     */
    val pulseSnr: Double = 0.0,
)

object RppgProcessor {

    private const val FPS_MIN = 20.0

    // pulseSnr のノイズ床帯域。生理帯(240bpm=4Hzが上限)より上で、想定fps(20-30程度)の
    // ナイキストより下に取る。実機187セッションの検証で使った値をそのまま採用。
    private const val NOISE_LOW_HZ = 5.0
    private const val NOISE_HIGH_HZ = 10.0

    // ノイズ床上限の実効ナイキストに対する安全マージン。実機の実効fpsぴったりの
    // ナイキストまで許すと端の推定が不安定なため、9割までに抑える。
    private const val NYQUIST_MARGIN = 0.9

    /** signal: 各行 [ts, r, g, b, (roi_valid)] */
    fun compute(signal: List<DoubleArray>, mode: String = "hr"): RppgResult {
        val effectiveMode = if (mode.lowercase() == "hrv") "hrv" else "hr"
        val (ts, rgb) = extractValid(signal)
        if (ts.isEmpty()) return RppgResult(mode = effectiveMode, message = "有効なROI信号がありません。")

        val usedSec = ts.last() - ts.first()
        if (usedSec < Config.RPPG_MIN_SEC || ts.size < Config.MIN_VALID_FRAMES) {
            return RppgResult(mode = effectiveMode, usedSec = usedSec,
                message = "計測時間が不足しています（%.1f秒、%d フレーム）。".format(usedSec, ts.size))
        }

        val fpsEff = if (usedSec > 0) (ts.size - 1) / usedSec else 0.0
        val fs = Config.RPPG_RESAMPLE_FPS
        val n = maxOf(8, (usedSec * fs).roundToInt())
        val grid = FftUtils.linspace(ts.first(), ts.last(), n)

        // リサンプリング (np.interp)
        val rCh = FftUtils.interp(grid, ts, DoubleArray(rgb.size) { rgb[it][0] })
        val gCh = FftUtils.interp(grid, ts, DoubleArray(rgb.size) { rgb[it][1] })
        val bCh = FftUtils.interp(grid, ts, DoubleArray(rgb.size) { rgb[it][2] })

        val pulse = chrom(rCh, gCh, bCh)
            ?: return RppgResult(mode = effectiveMode, usedSec = usedSec, fpsEffective = fpsEff,
                message = "脈波信号を抽出できませんでした。")

        val allZero = pulse.all { abs(it) < 1e-12 }
        if (allZero) return RppgResult(mode = effectiveMode, usedSec = usedSec, fpsEffective = fpsEff,
            message = "脈波信号を抽出できませんでした。")

        // ノイズ床比は band-pass 前の pulse に対して測る (bandpassFft は帯域外を周波数領域で
        // ゼロ化するため、band 側でノイズ床(5-10Hz)を測ると常にほぼ0になってしまう)。
        // rawFpsEff (リサンプリング前の実効fps) を渡し、ノイズ床上限を実機のナイキスト周波数
        // 未満に動的に制限する(下記pulseSnrRatioのコメント参照)。
        val pulseSnr = pulseSnrRatio(pulse, fs, fpsEff)

        val band = bandpassFft(pulse, fs, Config.RPPG_BAND_LOW_HZ, Config.RPPG_BAND_HIGH_HZ)
        val (hrBpm, snrDb) = hrFromFft(band, fs)
        val valid = hrBpm > 0.0

        if (effectiveMode == "hrv" && valid) {
            // 検出したHR周辺に絞った狭帯域で脈波を再抽出し、ピーク検出を安定化させる。
            // 広帯域(0.7-4.0Hz)のままだと体動(低周波)・高周波ノイズで脈波がギザギザになり
            // ピークを取りこぼしてRMSSDが数百msに膨らむ（実機データで確認済み）。
            // HR自体は広帯域FFTで安定して取れるため、狭帯域はピーク検出専用に使う。
            val hrHz = hrBpm / 60.0
            val half = Config.HRV_PEAK_BAND_HALF_HZ
            val lo = maxOf(Config.RPPG_BAND_LOW_HZ, hrHz - half)
            val hi = minOf(Config.RPPG_BAND_HIGH_HZ, hrHz + half)
            val bandNarrow = bandpassFft(pulse, fs, lo, hi)
            val hrv = fillHrv(bandNarrow, fs, hrBpm)

            return RppgResult(
                valid = true, mode = effectiveMode,
                hrBpm = hrBpm, snrDb = snrDb,
                usedSec = usedSec, fpsEffective = fpsEff,
                hrvRmssdMs = hrv.rmssdMs, hrvSdnnMs = hrv.sdnnMs,
                hrvPnn50Pct = hrv.pnn50Pct, lfHf = hrv.lfHf,
                ibiMs = hrv.ibiMs, beatCount = hrv.beatCount,
                message = hrv.message, pulseSnr = pulseSnr,
            )
        }

        return RppgResult(
            valid = valid, mode = effectiveMode,
            hrBpm = hrBpm, snrDb = snrDb,
            usedSec = usedSec, fpsEffective = fpsEff,
            message = if (!valid) "心拍を検出できませんでした。" else "",
            pulseSnr = pulseSnr,
        )
    }

    // ── 内部処理 ─────────────────────────────────────────────────────────

    internal fun extractValid(signal: List<DoubleArray>): Pair<DoubleArray, Array<DoubleArray>> {
        val tsList = mutableListOf<Double>()
        val rgbList = mutableListOf<DoubleArray>()
        for (row in signal) {
            if (row.size < 4) continue
            val t = row[0]; val r = row[1]; val g = row[2]; val b = row[3]
            val roiValid = if (row.size > 4) row[4] != 0.0 else true
            if (!roiValid) continue
            if (!t.isFinite() || !r.isFinite() || !g.isFinite() || !b.isFinite()) continue
            tsList.add(t)
            rgbList.add(doubleArrayOf(r, g, b))
        }
        if (tsList.isEmpty()) return Pair(DoubleArray(0), emptyArray())
        // ソート (argsort 相当)
        val indices = tsList.indices.sortedBy { tsList[it] }
        val ts = DoubleArray(indices.size) { tsList[indices[it]] }
        val rgb = Array(indices.size) { rgbList[indices[it]] }
        // 重複タイムスタンプ除去 (diff > 1e-6)
        val keep = BooleanArray(ts.size) { true }
        for (i in 1 until ts.size) if (ts[i] - ts[i - 1] <= 1e-6) keep[i] = false
        val validIdx = keep.indices.filter { keep[it] }
        return Pair(
            DoubleArray(validIdx.size) { ts[validIdx[it]] },
            Array(validIdx.size) { rgb[validIdx[it]] },
        )
    }

    /** CHROM法 (de Haan & Jeanne, 2013) */
    internal fun chrom(r: DoubleArray, g: DoubleArray, b: DoubleArray): DoubleArray? {
        fun norm(x: DoubleArray): DoubleArray {
            val m = x.average()
            return if (abs(m) > 1e-6) DoubleArray(x.size) { x[it] / m }
            else DoubleArray(x.size) { x[it] - m }
        }
        val rn = norm(r); val gn = norm(g); val bn = norm(b)
        val xs = DoubleArray(r.size) { 3.0 * rn[it] - 2.0 * gn[it] }
        val ys = DoubleArray(r.size) { 1.5 * rn[it] + gn[it] - 1.5 * bn[it] }
        val sx = xs.std(); val sy = ys.std()
        val alpha = if (sy < 1e-9) 0.0 else sx / sy
        val pulse = DoubleArray(xs.size) { xs[it] - alpha * ys[it] }
        val mean = pulse.average()
        return DoubleArray(pulse.size) { pulse[it] - mean }
    }

    /** numpy.fft.rfft + マスク + irfft によるバンドパスフィルタ */
    internal fun bandpassFft(x: DoubleArray, fs: Double, lo: Double, hi: Double): DoubleArray {
        val n = x.size
        if (n < 4) return x
        val win = FftUtils.hanning(n)
        val mean = x.average()
        val xw = DoubleArray(n) { (x[it] - mean) * win[it] }
        val spec = FftUtils.rfft(xw)
        val freqs = FftUtils.rfftfreq(n, 1.0 / fs)
        val mask = BooleanArray(spec.size) { k -> freqs[k] >= lo && freqs[k] <= hi }
        val masked = FftUtils.applyMask(spec, mask)
        return FftUtils.irfft(masked, n)
    }

    /** FFTピーク周波数→心拍数 + SNR */
    internal fun hrFromFft(band: DoubleArray, fs: Double): Pair<Double, Double> {
        val n = band.size
        if (n < 4) return Pair(0.0, 0.0)
        val win = FftUtils.hanning(n)
        val mean = band.average()
        val xw = DoubleArray(n) { (band[it] - mean) * win[it] }
        val spec = FftUtils.rfft(xw)
        val power = FftUtils.powerSpectrum(spec)
        val freqs = FftUtils.rfftfreq(n, 1.0 / fs)

        val bandMask = BooleanArray(power.size) { k ->
            freqs[k] >= Config.RPPG_BAND_LOW_HZ && freqs[k] <= Config.RPPG_BAND_HIGH_HZ
        }
        val bandIdx = bandMask.indices.filter { bandMask[it] }
        if (bandIdx.isEmpty() || bandIdx.sumOf { power[it] } <= 0.0) return Pair(0.0, 0.0)

        val peakIdx = bandIdx.maxByOrNull { power[it] }!!
        val hrBpm = freqs[peakIdx] * 60.0
        val peakF = freqs[peakIdx]

        val sigPower = bandIdx.filter { k ->
            abs(freqs[k] - peakF) <= 0.2 || abs(freqs[k] - 2.0 * peakF) <= 0.2
        }.sumOf { power[it] }
        val noisePower = bandIdx.filter { k ->
            !(abs(freqs[k] - peakF) <= 0.2 || abs(freqs[k] - 2.0 * peakF) <= 0.2)
        }.sumOf { power[it] }

        val snrDb = if (noisePower <= 1e-12) 20.0
        else 10.0 * log10(maxOf(sigPower, 1e-12) / noisePower)

        return Pair(hrBpm, snrDb)
    }

    /**
     * 脈波S/N ([RppgResult.pulseSnr]参照)。band-pass **前** の pulse に対して、独立に
     * ハニング窓+FFTをかけ、生理帯の最大パワーとノイズ床帯(5-10Hz)の中央値パワーの比を返す。
     * 算出不能(データ不足・ノイズ床0・fps不足で帯域確保不可)なら0.0。
     *
     * @param rawFpsEff リサンプリング**前**の実効fps(カメラの実際のフレームレート由来、
     *   [compute]内の`fpsEff`と同一)。ノイズ床帯(既定5-10Hz)は元々VitalsFusionの
     *   ~25-27fps実装(ナイキスト~12.5-13.5Hz)で校正された値だが、OSS版はMediaPipeを
     *   スロットルせず実行するため実機fpsが~16fps程度(ナイキスト~8Hz)に留まることがある。
     *   この場合ノイズ床の上側(8-10Hz)は実在しない周波数成分(リサンプリング補間の
     *   アーティファクト)を拾ってしまい、pulseSnrが最大2倍程度過大評価される
     *   (実機3セッションの解析で確認済み)。ノイズ床上限を実際のナイキスト×0.9未満に
     *   動的に制限することでこれを避け、帯域が確保できないほどfpsが低い場合は
     *   算出不能(0.0)を返す。
     */
    internal fun pulseSnrRatio(pulse: DoubleArray, fs: Double, rawFpsEff: Double): Double {
        val n = pulse.size
        if (n < 4) return 0.0

        val noiseHigh = minOf(NOISE_HIGH_HZ, (rawFpsEff / 2.0) * NYQUIST_MARGIN)
        if (noiseHigh <= NOISE_LOW_HZ) return 0.0

        val win = FftUtils.hanning(n)
        val mean = pulse.average()
        val xw = DoubleArray(n) { (pulse[it] - mean) * win[it] }
        val power = FftUtils.powerSpectrum(FftUtils.rfft(xw))
        val freqs = FftUtils.rfftfreq(n, 1.0 / fs)

        var bandMax = 0.0
        val noise = mutableListOf<Double>()
        for (k in power.indices) {
            val f = freqs[k]
            if (f in Config.RPPG_BAND_LOW_HZ..Config.RPPG_BAND_HIGH_HZ && power[k] > bandMax) bandMax = power[k]
            if (f in NOISE_LOW_HZ..noiseHigh) noise.add(power[k])
        }
        if (noise.isEmpty() || bandMax <= 0.0) return 0.0
        val floor = noise.medianNp()
        return if (floor > 0.0) bandMax / floor else 0.0
    }

    // ── HRV ─────────────────────────────────────────────────────────────

    private data class HrvResult(
        val rmssdMs: Double, val sdnnMs: Double, val pnn50Pct: Double,
        val lfHf: Double, val ibiMs: List<Double>, val beatCount: Int, val message: String,
    )

    private fun fillHrv(band: DoubleArray, fs: Double, hrBpm: Double): HrvResult {
        // FFT HR から期待IBIを推定してminDistanceを決める。
        // 期待IBIの60%を最小間隔とし、真の拍間に偽ピークが挿入されるのを抑制する。
        val expectedIbiMs = if (hrBpm > 0.0) 60000.0 / hrBpm else 0.0
        val expectedIbiSamples = if (hrBpm > 0.0) (fs * 60.0 / hrBpm) else 0.0
        val minDist = maxOf((fs * 0.4).toInt(), (expectedIbiSamples * 0.6).toInt())
        val peaks = findPeaks(band, minDistance = minDist)
        if (peaks.size < 4) {
            return HrvResult(0.0, 0.0, 0.0, 0.0, emptyList(), peaks.size,
                "拍数が不足しHRVは参考値です。")
        }
        val beatCount = peaks.size
        val ibiRaw = DoubleArray(peaks.size - 1) { (peaks[it + 1] - peaks[it]) / fs * 1000.0 }

        // 物理範囲フィルタ（30-200bpm相当）
        var ibiList = ibiRaw.filter { it >= 300.0 && it <= 2000.0 }

        // アーティファクト補正: FFT HR は信頼できるため、そこから求めた期待IBIを基準に、
        // 大きく外れたIBI（拍の取りこぼし≒2倍・偽拍≒0.5倍）を除去する。
        // これがないとカメラrPPGの不規則なピーク検出でRMSSDが数百msに膨らむ。
        if (expectedIbiMs > 0.0) {
            val lo = expectedIbiMs * 0.7
            val hi = expectedIbiMs * 1.4
            val filtered = ibiList.filter { it in lo..hi }
            if (filtered.size >= 3) ibiList = filtered
        }

        // メディアン基準の外れ値除去（期待IBIが取れない場合の保険）
        if (ibiList.size >= 3) {
            val med = ibiList.medianNp()
            if (med > 0.0) {
                // 上限1.25: 拍の取りこぼし(≒中央値の1.3-2倍の長いIBI)を除去してRMSSD膨張を抑える
                val filtered = ibiList.filter { it >= med * 0.7 && it <= med * 1.25 }
                if (filtered.size >= 3) ibiList = filtered
            }
        }

        if (ibiList.size < 3) {
            return HrvResult(0.0, 0.0, 0.0, 0.0, emptyList(), beatCount,
                "有効なIBIが不足しHRVは参考値です。")
        }
        val ibiArr = ibiList.toDoubleArray()
        val diffIbi = DoubleArray(ibiArr.size - 1) { ibiArr[it + 1] - ibiArr[it] }
        val rmssd = sqrt(diffIbi.map { it * it }.average())
        val sdnn = ibiArr.std()
        val pnn50 = diffIbi.count { abs(it) > 50.0 }.toDouble() / diffIbi.size * 100.0
        val lfHf = computeLfHf(ibiArr)
        return HrvResult(rmssd, sdnn, pnn50, lfHf, ibiList, beatCount, "")
    }

    /**
     * ピーク検出: Python版の _find_peaks を忠実移植。
     * 振幅降順で貪欲選択 (min_distance サンプル以上の間隔を確保)。
     */
    internal fun findPeaks(x: DoubleArray, minDistance: Int): IntArray {
        val md = maxOf(1, minDistance)
        if (x.size < 3) return IntArray(0)
        // 局所最大値候補 (両隣より大きい)
        val cand = (1 until x.size - 1).filter { i -> x[i] > x[i - 1] && x[i] >= x[i + 1] }
        if (cand.isEmpty()) return IntArray(0)
        val mean = x.average(); val std = x.std()
        val thr = mean + 0.3 * std
        val above = cand.filter { x[it] > thr }
        if (above.isEmpty()) return IntArray(0)
        // 振幅降順にソートして間隔 >= minDistance のものだけ採用
        val order = above.sortedByDescending { x[it] }
        val chosen = mutableListOf<Int>()
        for (p in order) {
            if (chosen.all { abs(p - it) >= md }) chosen.add(p)
        }
        return chosen.sorted().toIntArray()
    }

    /** LF/HF (タコグラム再サンプリング + FFT) */
    private fun computeLfHf(ibiMs: DoubleArray): Double {
        if (ibiMs.size < 4) return 0.0
        val cumMs = DoubleArray(ibiMs.size).also { a ->
            a[0] = ibiMs[0]; for (i in 1 until ibiMs.size) a[i] = a[i - 1] + ibiMs[i]
        }
        val t = DoubleArray(cumMs.size) { (cumMs[it] - cumMs[0]) / 1000.0 }
        if (t.last() <= 0) return 0.0
        val fsRe = 4.0
        val gridSize = (t.last() * fsRe).toInt()
        if (gridSize < 8) return 0.0
        val grid = FftUtils.linspace(0.0, t.last() - 1.0 / fsRe, gridSize)
        val ibiMean = ibiMs.average()
        val series = FftUtils.interp(grid, t, DoubleArray(ibiMs.size) { ibiMs[it] - ibiMean })
        val win = FftUtils.hanning(series.size)
        val xw = DoubleArray(series.size) { series[it] * win[it] }
        val spec = FftUtils.rfft(xw)
        val power = FftUtils.powerSpectrum(spec)
        val freqs = FftUtils.rfftfreq(series.size, 1.0 / fsRe)
        val lf = freqs.indices.filter { freqs[it] >= 0.04 && freqs[it] < 0.15 }.sumOf { power[it] }
        val hf = freqs.indices.filter { freqs[it] >= 0.15 && freqs[it] < 0.40 }.sumOf { power[it] }
        return if (hf <= 1e-12) 0.0 else lf / hf
    }
}

// ── DoubleArray 統計ヘルパー ──────────────────────────────────────────────────

internal fun DoubleArray.std(): Double {
    if (size < 2) return 0.0
    val m = average()
    return sqrt(sumOf { (it - m) * (it - m) } / size)
}

/**
 * numpy.median と同じ定義(偶数長は中央2要素の平均)で中央値を返す。0要素なら0.0。
 * pulseSnr の閾値はPython側解析で校正しているため、素朴な`sorted()[size/2]`との
 * 定義差(偶数長で最大2%程度)を残すと閾値付近で判定がずれる。
 */
internal fun List<Double>.medianNp(): Double {
    if (isEmpty()) return 0.0
    val s = sorted()
    val mid = s.size / 2
    return if (s.size % 2 == 0) (s[mid - 1] + s[mid]) / 2.0 else s[mid]
}

