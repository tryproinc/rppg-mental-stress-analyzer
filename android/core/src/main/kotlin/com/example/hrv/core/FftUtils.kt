package com.example.hrv.core

import org.jtransforms.fft.DoubleFFT_1D

/**
 * numpy の rfft / irfft / rfftfreq / hanning を再現するユーティリティ。
 *
 * JTransforms の DoubleFFT_1D は「実数 → 複素数」を in-place で扱うため、
 * numpy との出力フォーマットの差異を注意深く吸収する。
 *
 * numpy rfft(n) の出力長: n//2 + 1 の複素数配列
 * JTransforms realForwardFull(a): 長さ n の配列 [re0, im0, re1, im1, ...] を in-place に書く
 *   → a[0]=re0, a[1]=im0(=0), a[n-2]=re(n/2)(Nyquist, n偶数), a[n-1]=im(n/2)(=0)
 *   → 一般 k (1..n/2-1): re=a[2k], im=a[2k+1]
 */
object FftUtils {

    /**
     * numpy.hanning(n) と同じウィンドウを返す。
     * numpy は symmetric (periodic ではない) Hann ウィンドウ:
     *   w[k] = 0.5 * (1 - cos(2π * k / (n-1)))  for k=0..n-1
     */
    fun hanning(n: Int): DoubleArray {
        require(n >= 1)
        if (n == 1) return doubleArrayOf(1.0)
        return DoubleArray(n) { k -> 0.5 * (1.0 - Math.cos(2.0 * Math.PI * k / (n - 1))) }
    }

    /**
     * numpy.interp(xQuery, xKnown, yKnown) の忠実移植。
     * xKnown は単調増加と仮定（ソートしない）。
     * 範囲外クランプ: xQuery < xKnown[0] → yKnown[0], > xKnown[-1] → yKnown[-1]
     */
    fun interp(xQuery: DoubleArray, xKnown: DoubleArray, yKnown: DoubleArray): DoubleArray {
        require(xKnown.size == yKnown.size && xKnown.isNotEmpty())
        val n = xKnown.size
        return DoubleArray(xQuery.size) { qi ->
            val x = xQuery[qi]
            when {
                x <= xKnown[0] -> yKnown[0]
                x >= xKnown[n - 1] -> yKnown[n - 1]
                else -> {
                    // binary search
                    var lo = 0; var hi = n - 1
                    while (hi - lo > 1) {
                        val mid = (lo + hi) ushr 1
                        if (xKnown[mid] <= x) lo = mid else hi = mid
                    }
                    val t = (x - xKnown[lo]) / (xKnown[hi] - xKnown[lo])
                    yKnown[lo] + t * (yKnown[hi] - yKnown[lo])
                }
            }
        }
    }

    /**
     * numpy.linspace(start, stop, num) の移植。
     */
    fun linspace(start: Double, stop: Double, num: Int): DoubleArray {
        require(num >= 1)
        if (num == 1) return doubleArrayOf(start)
        return DoubleArray(num) { i -> start + i * (stop - start) / (num - 1) }
    }

    /**
     * Complex 係数コンテナ（rfft 結果を保持する）。
     * 長さは n//2 + 1。numpy の rfft と同じ並び。
     */
    data class RfftResult(val re: DoubleArray, val im: DoubleArray) {
        val size: Int get() = re.size
    }

    /**
     * numpy.fft.rfft(x) 相当。
     * 戻り値: n//2 + 1 個の複素係数 (re[], im[])。
     *
     * JTransforms realForwardFull は長さ 2*n のバッファを要求する（前半 n 要素に実数値を入れる）。
     * 出力: buf[2k]=Re[k], buf[2k+1]=Im[k] for k=0..n-1。先頭 n/2+1 個を返す。
     */
    fun rfft(x: DoubleArray): RfftResult {
        val n = x.size
        val halfN = n / 2 + 1
        val buf = DoubleArray(2 * n)           // realForwardFull は 2n バッファが必要
        for (i in 0 until n) buf[i] = x[i]    // 実数データを前半に配置（後半は 0）
        DoubleFFT_1D(n.toLong()).realForwardFull(buf)
        // buf[2k]=Re[k], buf[2k+1]=Im[k]
        val re = DoubleArray(halfN) { k -> buf[2 * k] }
        val im = DoubleArray(halfN) { k -> buf[2 * k + 1] }
        return RfftResult(re, im)
    }

    /**
     * numpy.fft.irfft(spec, n=outN) 相当。
     * spec: rfft() の戻り値 (n/2+1 個)。outN: 出力長（明示指定）。
     *
     * エルミート対称性を使って負の周波数側を補完してから complexInverse を呼ぶ。
     * complexInverse(scale=true) は 1/outN の正規化を行う（numpy irfft と同じ）。
     */
    fun irfft(spec: RfftResult, outN: Int): DoubleArray {
        val halfN = outN / 2 + 1
        val buf = DoubleArray(2 * outN)
        // 正の周波数成分 (k=0..halfN-1) を配置
        for (k in 0 until minOf(spec.size, halfN)) {
            buf[2 * k]     = spec.re[k]
            buf[2 * k + 1] = spec.im[k]
        }
        // エルミート対称: X[outN-k] = conj(X[k]) (k=1..halfN-2)
        // DC(k=0) と Nyquist(k=halfN-1) はスキップ
        for (k in 1 until halfN - 1) {
            buf[2 * (outN - k)]     =  spec.re[k]
            buf[2 * (outN - k) + 1] = -spec.im[k]
        }
        DoubleFFT_1D(outN.toLong()).complexInverse(buf, true)   // scale=true → 1/outN
        return DoubleArray(outN) { i -> buf[2 * i] }
    }

    /**
     * numpy.fft.rfftfreq(n, d=1.0/fs) 相当。
     * 戻り値: n//2+1 個の周波数 [Hz]。
     */
    fun rfftfreq(n: Int, sampleSpacing: Double = 1.0): DoubleArray {
        val halfN = n / 2 + 1
        return DoubleArray(halfN) { k -> k / (n * sampleSpacing) }
    }

    // ── パワースペクトル演算ヘルパー ─────────────────────────────────────

    /** |spec|^2 のパワー配列を返す。 */
    fun powerSpectrum(spec: RfftResult): DoubleArray =
        DoubleArray(spec.size) { k -> spec.re[k] * spec.re[k] + spec.im[k] * spec.im[k] }

    /** マスク (Boolean 配列) で spec にゼロを掛ける（バンドパス）。 */
    fun applyMask(spec: RfftResult, mask: BooleanArray): RfftResult {
        require(spec.size == mask.size)
        return RfftResult(
            re = DoubleArray(spec.size) { k -> if (mask[k]) spec.re[k] else 0.0 },
            im = DoubleArray(spec.size) { k -> if (mask[k]) spec.im[k] else 0.0 },
        )
    }
}
