package com.example.svadvisor

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var syncManager: AutoSyncManager
    private lateinit var statusView: TextView
    private lateinit var syncInfoView: TextView

    private val overlayPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshStatus()
            if (canDrawOverlays()) {
                requestScreenCapture()
            }
        }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                startOverlayService(result.resultCode, result.data!!)
            } else {
                statusView.text = "画面キャプチャがキャンセルされました"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        syncManager = AutoSyncManager(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val titleView = TextView(this).apply {
            text = "SV Advisor"
            textSize = 28f
            setTextColor(Color.WHITE)
        }

        val descView = TextView(this).apply {
            text = "完全自動オーバーレイ（手動入力ゼロ / 起動時自動同期）"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 12, 0, 28)
        }

        statusView = TextView(this).apply {
            text = "権限確認中..."
            textSize = 15f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 12)
        }

        syncInfoView = TextView(this).apply {
            text = "辞書: 確認中..."
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 0, 0, 32)
        }

        val startBtn = Button(this).apply {
            text = "自動オーバーレイ開始"
            setOnClickListener {
                if (!canDrawOverlays()) {
                    requestOverlayPermission()
                } else {
                    requestScreenCapture()
                }
            }
        }

        val stopBtn = Button(this).apply {
            text = "停止"
            setOnClickListener {
                val stopIntent = Intent(this@MainActivity, OverlayService::class.java).apply {
                    action = OverlayService.ACTION_STOP
                }
                startService(stopIntent)
                statusView.text = "停止しました"
            }
        }

        root.addView(titleView)
        root.addView(descView)
        root.addView(statusView)
        root.addView(syncInfoView)
        root.addView(startBtn)
        root.addView(stopBtn)
        setContentView(root)

        refreshStatus()
        triggerStartupSync()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun triggerStartupSync() {
        syncManager.loadCachedImmediately()
        updateSyncView(syncManager.currentStatus())
        lifecycleScope.launch {
            val status = syncManager.syncOnStartup()
            updateSyncView(status)
        }
    }

    private fun updateSyncView(status: SyncStatus) {
        syncInfoView.text = "辞書: ${status.state} / v${status.version} / ${status.cardCount}枚"
    }

    private fun canDrawOverlays(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        }
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun startOverlayService(resultCode: Int, data: Intent) {
        val intent = Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_START
            putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
            putExtra(OverlayService.EXTRA_DATA_INTENT, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        statusView.text = "オーバーレイ起動中"
    }

    private fun refreshStatus() {
        statusView.text = if (canDrawOverlays()) {
            "重ねて表示: 許可済み（ボタンを押して開始）"
        } else {
            "重ねて表示: 未許可（開始時に設定画面が開きます）"
        }
    }
}
