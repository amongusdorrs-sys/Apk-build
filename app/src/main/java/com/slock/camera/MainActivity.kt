package com.slock.camera

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Environment
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var recordButton: Button
    private lateinit var stabilizeButton: Button
    private lateinit var executor: ExecutorService
    private var recorder: Recorder? = null
    private var recording: Recording? = null
    private var latestVideo: File? = null
    private var outputVideo: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = Executors.newSingleThreadExecutor()
        buildUi()
        if (hasPermissions()) startCamera() else ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 41)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(22, 26, 22, 18); setBackgroundColor(0xFF080D12.toInt()) }
        val title = TextView(this).apply { text = "S-LOCK"; textSize = 27f; setTextColor(0xFF72E6C1.toInt()); setPadding(0, 0, 0, 4) }
        val subtitle = TextView(this).apply { text = "SOFTWARE VIDEO STABILIZER"; textSize = 11f; setTextColor(0xFF91A4B5.toInt()) }
        preview = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        val previewParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 18; bottomMargin = 16 }
        status = TextView(this).apply { text = "Готово к съёмке"; textSize = 14f; setTextColor(0xFFEAF2F7.toInt()); setPadding(2, 8, 2, 12) }
        recordButton = Button(this).apply { text = "●  НАЧАТЬ ЗАПИСЬ"; setOnClickListener { toggleRecording() } }
        stabilizeButton = Button(this).apply { text = "✦  СТАБИЛИЗИРОВАТЬ ПОСЛЕДНЕЕ ВИДЕО"; isEnabled = false; setOnClickListener { stabilizeLast() } }
        root.addView(title); root.addView(subtitle); root.addView(preview, previewParams); root.addView(status)
        root.addView(recordButton, LinearLayout.LayoutParams(-1, -2)); root.addView(stabilizeButton, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun hasPermissions() = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val previewUseCase = androidx.camera.core.Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))).build()
            val video = VideoCapture.withOutput(recorder!!)
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewUseCase, video)
                status.text = "Камера готова · FHD, если поддерживается"
            } catch (e: Exception) { status.text = "Ошибка камеры: ${e.localizedMessage}" }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun toggleRecording() {
        val active = recording
        if (active != null) {
            active.stop(); recording = null
            recordButton.text = "●  НАЧАТЬ ЗАПИСЬ"
            status.text = "Сохранение видео…"
            return
        }
        val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val file = File(dir, "SLOCK_$stamp.mp4")
        val options = FileOutputOptions.Builder(file).build()
        recording = recorder?.prepareRecording(this, options)?.withAudioEnabled()?.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> { latestVideo = file; recordButton.text = "■  ОСТАНОВИТЬ"; status.text = "Идёт запись…" }
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    if (!event.hasError()) { latestVideo = file; stabilizeButton.isEnabled = true; status.text = "Видео сохранено · готово к стабилизации" }
                    else status.text = "Ошибка записи: ${event.error}"
                    recordButton.text = "●  НАЧАТЬ ЗАПИСЬ"
                }
            }
        }
    }

    private fun stabilizeLast() {
        val input = latestVideo ?: return
        val out = File(input.parentFile, input.nameWithoutExtension + "_STABILIZED.mp4")
        outputVideo = out
        stabilizeButton.isEnabled = false
        recordButton.isEnabled = false
        status.text = "Анализ движения и стабилизация… Это может занять время."
        // Two-pass vid.stab: estimate camera motion, then compensate it with a smoothed trajectory.
        val detect = "-y -i \"${input.absolutePath}\" -vf vidstabdetect=shakiness=8:accuracy=15:result=\"${File(cacheDir, "transforms.trf").absolutePath}\" -f null -"
        val transform = "-y -i \"${input.absolutePath}\" -vf vidstabtransform=input=\"${File(cacheDir, "transforms.trf").absolutePath}\":smoothing=30:optzoom=2:zoom=5:interpol=bicubic -c:v libx264 -preset ultrafast -crf 20 -c:a copy \"${out.absolutePath}\""
        FFmpegKit.executeAsync(detect) { first ->
            if (!ReturnCode.isSuccess(first.returnCode)) {
                runOnUiThread { status.text = "Стабилизация недоступна: сборка FFmpeg не содержит vid.stab."; stabilizeButton.isEnabled = true; recordButton.isEnabled = true }
                return@executeAsync
            }
            FFmpegKit.executeAsync(transform) { second ->
                runOnUiThread {
                    recordButton.isEnabled = true
                    stabilizeButton.isEnabled = true
                    if (ReturnCode.isSuccess(second.returnCode) && out.exists() && out.length() > 0) {
                        status.text = "Готово! Стабилизированное видео: ${out.name}"
                        Toast.makeText(this, "Файл сохранён в Movies приложения S-Lock", Toast.LENGTH_LONG).show()
                    } else status.text = "Не удалось обработать видео. Оригинал сохранён."
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && hasPermissions()) startCamera() else status.text = "Нужны разрешения камеры и микрофона."
    }
    override fun onDestroy() { super.onDestroy(); executor.shutdown() }
}
