package com.example.hrv.cv

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker.FaceLandmarkerOptions
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/**
 * Python版 camera.py の FaceRoiExtractor を Android MediaPipe Tasks + OpenCV で再実装。
 *
 * - ランドマークインデックスは Python 版と完全に同一 (468点モデル共通)
 * - ROI平均は OpenCV cv2.fillPoly + cv2.mean と同等
 * - 頭部姿勢推定は OpenCV solvePnP + Rodrigues で数値パリティを確保
 * - モデルは assets/face_landmarker.task に同梱 (オフライン方針維持)
 */
class FaceRoiExtractor(context: Context) : AutoCloseable {

    // ── ランドマークインデックス (Python版と同一) ─────────────────────────
    private val FOREHEAD_IDX  = intArrayOf(10, 67, 69, 108, 151, 337, 299, 297)
    private val LEFT_CHEEK_IDX  = intArrayOf(137, 123, 50, 207, 187, 192)
    private val RIGHT_CHEEK_IDX = intArrayOf(366, 352, 280, 427, 411, 416)
    private val ROI_GROUPS = listOf(FOREHEAD_IDX, LEFT_CHEEK_IDX, RIGHT_CHEEK_IDX)

    private val POSE_LANDMARK_IDX = intArrayOf(1, 152, 234, 454, 61, 291)
    private val NOSE_TIP_IDX = 1
    private val MIN_ROI_PIXELS = 200

    // 汎用3D フェイスモデル (Python版 _POSE_MODEL_PTS と同値)
    private val POSE_MODEL_PTS = MatOfPoint3f(
        Point3(  0.0,    0.0,   0.0),
        Point3(  0.0, -330.0, -65.0),
        Point3(-225.0,  170.0,-135.0),
        Point3( 225.0,  170.0,-135.0),
        Point3(-150.0, -150.0,-125.0),
        Point3( 150.0, -150.0,-125.0),
    )

    private var camMatrix: Mat? = null
    private var camMatrixSize: Pair<Int, Int>? = null
    private val distCoeffs = MatOfDouble(0.0, 0.0, 0.0, 0.0)

    private val landmarker: FaceLandmarker

    init {
        fun makeOpts(useGpu: Boolean) = FaceLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath("face_landmarker.task")
                    .apply { if (useGpu) setDelegate(Delegate.GPU) }
                    .build()
            )
            .setRunningMode(RunningMode.IMAGE)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .build()
        // GPU推論で5-10倍の高速化を試みる。非対応端末はCPUにフォールバック
        landmarker = try {
            FaceLandmarker.createFromOptions(context, makeOpts(useGpu = true))
        } catch (_: Exception) {
            FaceLandmarker.createFromOptions(context, makeOpts(useGpu = false))
        }
    }

    /**
     * `r`/`g`/`b`は額・左頬・右頬を統合した3領域の合算値(既存解析・:coreの`CameraRppgSource`が
     * 使う後方互換フィールド)。`foreheadG`等はregion別の値で、撮影品質判定([CaptureQuality])が
     * 「指向性照明で片頬だけ暗い」「うつむきで額が影」を検出するために個別に必要。
     * `foreheadValid`等は該当領域が`MIN_ROI_PIXELS`以上検出できたかを示す
     * (顔の向きで片頬が隠れる場合にfalseになる)。
     */
    data class RoiSample(
        val r: Double, val g: Double, val b: Double,
        val valid: Boolean, val faceDetected: Boolean,
        val foreheadR: Double = 0.0, val foreheadG: Double = 0.0, val foreheadB: Double = 0.0,
        val foreheadValid: Boolean = false,
        val leftCheekR: Double = 0.0, val leftCheekG: Double = 0.0, val leftCheekB: Double = 0.0,
        val leftCheekValid: Boolean = false,
        val rightCheekR: Double = 0.0, val rightCheekG: Double = 0.0, val rightCheekB: Double = 0.0,
        val rightCheekValid: Boolean = false,
        val noseX: Double = 0.0, val noseY: Double = 0.0,
        val pitch: Double = 0.0, val yaw: Double = 0.0, val roll: Double = 0.0,
        val poseValid: Boolean = false,
        // Compose Canvas描画用: 全468点の正規化座標、フロントカメラ左右反転済み
        val allLandmarks: List<Pair<Float, Float>> = emptyList(),
    )

    /**
     * BGRビットマップ 1 フレームから ROI RGB 平均値と頭部姿勢を算出する。
     * drawOverlay=true の場合、解析完了後にビットマップ上にメッシュを描画する。
     */
    fun process(bitmapBgr: Bitmap, drawOverlay: Boolean = false): RoiSample {
        val w = bitmapBgr.width; val h = bitmapBgr.height

        // MediaPipe は ARGB_8888 を期待する。既にその形式なら複製せずそのまま使う（メモリリーク防止）。
        // 複製した場合は detect 後に必ず recycle する。これを怠ると 180 秒測定で数GBリークしOOMで落ちる。
        val needCopy = bitmapBgr.config != Bitmap.Config.ARGB_8888
        val bitmapRgb = if (needCopy) bitmapBgr.copy(Bitmap.Config.ARGB_8888, false) else bitmapBgr
        val result = try {
            val mpImage = BitmapImageBuilder(bitmapRgb).build()
            landmarker.detect(mpImage)
        } finally {
            if (needCopy && bitmapRgb !== bitmapBgr) {
                try { bitmapRgb.recycle() } catch (_: Throwable) {}
            }
        }

        if (result.faceLandmarks().isEmpty()) {
            return RoiSample(0.0, 0.0, 0.0, valid = false, faceDetected = false)
        }
        val landmarks = result.faceLandmarks()[0]

        // ROI抽出 (解析は overlay描画の前)
        val sample = roiSample(bitmapBgr, landmarks, w, h)
        val (pitch, yaw, roll, poseValid) = estimatePose(landmarks, w, h)
        val noseX = landmarks[NOSE_TIP_IDX].x().toDouble()
        val noseY = landmarks[NOSE_TIP_IDX].y().toDouble()

        // 全468ランドマーク点をCanvas描画用に収集（フロントカメラ左右反転済み）
        val allLandmarks = try {
            landmarks.map { lm -> Pair(1.0f - lm.x(), lm.y()) }
        } catch (_: Exception) { emptyList() }

        return sample.copy(
            noseX = noseX, noseY = noseY,
            pitch = pitch, yaw = yaw, roll = roll, poseValid = poseValid,
            allLandmarks = allLandmarks,
        )
    }

    private fun roiSample(
        bitmap: Bitmap,
        landmarks: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>,
        w: Int, h: Int,
    ): RoiSample {
        // OpenCV Matに変換(ネイティブ実装、旧来のgetPixels+ビットシフト手動展開より高速)。
        // bitmapがARGB_8888であることは呼び出し元(process())で保証されている。
        val mat = Mat()
        Utils.bitmapToMat(bitmap, mat)

        // BGR 変換 (OpenCV cv2.mean は BGR チャンネル順)
        val matBgr = Mat(); Imgproc.cvtColor(mat, matBgr, Imgproc.COLOR_RGBA2BGR)

        // region別マスクを個別に作る(撮影品質判定で額・左頬・右頬を統合前に単独評価するため)。
        val regionMasks = ROI_GROUPS.map { idxList ->
            val regionMask = Mat.zeros(h, w, CvType.CV_8UC1)
            val pts = polygonPoints(landmarks, idxList, w, h)
            if (pts != null) Imgproc.fillPoly(regionMask, listOf(pts), Scalar(255.0))
            regionMask
        }
        val regionMeans = regionMasks.map { regionMask ->
            if (Core.countNonZero(regionMask) >= MIN_ROI_PIXELS) Core.mean(matBgr, regionMask) else null
        }

        val combinedMask = Mat.zeros(h, w, CvType.CV_8UC1)
        var anyRegion = false
        for (regionMask in regionMasks) {
            if (Core.countNonZero(regionMask) > 0) {
                Core.bitwise_or(combinedMask, regionMask, combinedMask)
                anyRegion = true
            }
        }

        val result = if (!anyRegion || Core.countNonZero(combinedMask) < MIN_ROI_PIXELS) {
            RoiSample(0.0, 0.0, 0.0, valid = false, faceDetected = true)
        } else {
            val combinedMean = Core.mean(matBgr, combinedMask) // mean[0]=B, mean[1]=G, mean[2]=R
            val fh = regionMeans[0]; val lc = regionMeans[1]; val rc = regionMeans[2]
            RoiSample(
                r = combinedMean.`val`[2], g = combinedMean.`val`[1], b = combinedMean.`val`[0],
                valid = true, faceDetected = true,
                foreheadR = fh?.`val`?.get(2) ?: 0.0, foreheadG = fh?.`val`?.get(1) ?: 0.0,
                foreheadB = fh?.`val`?.get(0) ?: 0.0, foreheadValid = fh != null,
                leftCheekR = lc?.`val`?.get(2) ?: 0.0, leftCheekG = lc?.`val`?.get(1) ?: 0.0,
                leftCheekB = lc?.`val`?.get(0) ?: 0.0, leftCheekValid = lc != null,
                rightCheekR = rc?.`val`?.get(2) ?: 0.0, rightCheekG = rc?.`val`?.get(1) ?: 0.0,
                rightCheekB = rc?.`val`?.get(0) ?: 0.0, rightCheekValid = rc != null,
            )
        }

        mat.release(); matBgr.release(); combinedMask.release()
        regionMasks.forEach { it.release() }
        return result
    }

    private data class Pose(val pitch: Double, val yaw: Double, val roll: Double, val valid: Boolean)

    private fun estimatePose(
        landmarks: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>,
        w: Int, h: Int,
    ): Pose {
        val imgPts = MatOfPoint2f()
        val rvec = Mat(); val tvec = Mat(); val rmat = Mat()
        return try {
            imgPts.fromArray(*POSE_LANDMARK_IDX.map {
                Point(landmarks[it].x() * w.toDouble(), landmarks[it].y() * h.toDouble())
            }.toTypedArray())
            val cam = cameraMatrix(w, h)
            val ok = Calib3d.solvePnP(POSE_MODEL_PTS, imgPts, cam, distCoeffs, rvec, tvec,
                false, Calib3d.SOLVEPNP_ITERATIVE)
            if (!ok) return Pose(0.0, 0.0, 0.0, false)

            Calib3d.Rodrigues(rvec, rmat)
            // OpenCV JavaのMat.get(row,col)は「その座標のチャンネル値」を返すだけで、
            // (0,0)から9要素のrow-major配列が取れるわけではない(CV_64Fは1チャンネルなので
            // 常に長さ1)。旧コードのr[3]/r[6]/r[7]/r[8]は配列外参照でArrayIndexOutOfBounds
            // となり、呼び出し元のcatch(Exception)で握りつぶされてpose_valid=falseに
            // 落ちていた(=このアプリの姿勢推定は実質的に常に無効だった)。
            fun m(i: Int, j: Int) = rmat.get(i, j)[0]

            val sy = sqrt(m(0, 0) * m(0, 0) + m(1, 0) * m(1, 0))
            // 標準的な回転行列→オイラー角分解(pitch=X回転, yaw=Y回転, roll=Z回転)。
            // 旧コードはr[]を誤ってrow-major添字扱いしていた副作用で、pitchに実際は
            // yaw相当の式、yawにroll相当の式が入るラベル入れ替わりも起きていたため、
            // 値の意味を含めて修正する。
            val pitch = Math.toDegrees(atan2(m(2, 1), m(2, 2)))
            val yaw   = Math.toDegrees(atan2(-m(2, 0), sy))
            val roll  = Math.toDegrees(atan2(m(1, 0), m(0, 0)))

            Pose(pitch, yaw, roll, true)
        } catch (_: Exception) {
            Pose(0.0, 0.0, 0.0, false)
        } finally {
            // early return / 例外いずれの経路でも OpenCV Mat を必ず解放する
            try { imgPts.release() } catch (_: Throwable) {}
            try { rvec.release() } catch (_: Throwable) {}
            try { tvec.release() } catch (_: Throwable) {}
            try { rmat.release() } catch (_: Throwable) {}
        }
    }

    private fun cameraMatrix(w: Int, h: Int): Mat {
        if (camMatrix != null && camMatrixSize == Pair(w, h)) return camMatrix!!
        val f = w.toDouble()
        camMatrix = Mat(3, 3, CvType.CV_64F).apply {
            put(0, 0, f,   0.0, w / 2.0,
                    0.0, f,   h / 2.0,
                    0.0, 0.0, 1.0)
        }
        camMatrixSize = Pair(w, h)
        return camMatrix!!
    }

    private fun polygonPoints(
        landmarks: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>,
        idxList: IntArray, w: Int, h: Int,
    ): MatOfPoint? {
        return try {
            MatOfPoint().apply {
                fromArray(*idxList.map {
                    Point(landmarks[it].x() * w.toDouble(), landmarks[it].y() * h.toDouble())
                }.toTypedArray())
            }
        } catch (_: Exception) { null }
    }


    override fun close() {
        landmarker.close()
        camMatrix?.release()
        distCoeffs.release()
        POSE_MODEL_PTS.release()
    }
}
