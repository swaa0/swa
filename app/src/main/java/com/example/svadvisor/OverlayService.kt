package com.example.svadvisor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class OverlayService : Service() {

    companion object {
        const val ACTION_START = "com.example.svadvisor.action.START"
        const val ACTION_STOP = "com.example.svadvisor.action.STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA_INTENT = "extra_data_intent"

        private const val CHANNEL_ID = "sv_advisor_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val POLL_INTERVAL_MS = 1500L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private lateinit var syncManager: AutoSyncManager
    private lateinit var captureController: CaptureController
    private lateinit var advisorEngine: MatchAdvisorEngine

    private var bubbleView: View? = null
    private var panelView: View? = null
    private var highlightView: View? = null

    private var isExpanded = false
    private var isPaused = false
    private var currentStepIndex = 0
    private var latestPlan: MatchPlan? = null
    private var pollJob: Job? = null

    private var bubbleText: TextView? = null
    private var statusText: TextView? = null
    private var guessText: TextView? = null
    private var stepText: TextView? = null
    private var watchText: TextView? = null
    private var syncText: TextView? = null
    private var pauseButton: Button? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        syncManager = AutoSyncManager(this)
        captureController = CaptureController(this)
        advisorEngine = MatchAdvisorEngine(syncManager)

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("起動準備中..."))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -1)
                val dataIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA_INTENT)
                }

                if (resultCode == -1 || dataIntent == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForeground(NOTIFICATION_ID, buildNotification("画面解析中（自動同期対応）"))

                serviceScope.launch {
                    val syncStatus = syncManager.syncOnStartup()
                    val started = captureController.start(resultCode, dataIntent)
                    if (!started) {
                        stopSelf()
                        return@launch
                    }

                    advisorEngine.resetMatch()
                    mountOverlayViews()
                    updateSyncLabel(syncStatus)
                    startPollingLoop()
                }
            }
        }
        return START_STICKY
    }

    private fun mountOverlayViews() {
        removeOverlayViews()

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val bubble = TextView(this).apply {
            text = "SV\n解析中"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = android.view.Gravity.CENTER
            setPadding(24, 24, 24, 24)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC1E293B"))
                setStroke(4, Color.parseColor("#38BDF8"))
            }
        }

        val bubbleParams = WindowManager.LayoutParams(
            160,
            160,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 320
        }

        attachDraggable(bubble, bubbleParams) {
            toggleExpanded()
        }

        windowManager.addView(bubble, bubbleParams)
        bubbleView = bubble
        bubbleText = bubble

        val panel = buildPanelView()
        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP
            x = 0
            y = 120
        }
        panel.visibility = View.GONE
        windowManager.addView(panel, panelParams)
        panelView = panel

        val ring = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(8, Color.parseColor("#FACC15"))
                setColor(Color.TRANSPARENT)
            }
            visibility = View.GONE
        }
        val ringParams = WindowManager.LayoutParams(
            140,
            140,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 460
            y = 1750
        }
        windowManager.addView(ring, ringParams)
        highlightView = ring
    }

    private fun buildPanelView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.parseColor("#EE0F172A"))
                setStroke(3, Color.parseColor("#38BDF8"))
            }
        }

        val status = TextView(this).apply {
            text = "状態: 自動解析中"
            textSize = 13f
            setTextColor(Color.parseColor("#7DD3FC"))
        }
        val guess = TextView(this).apply {
            text = "相手デッキ: 判別中"
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        val step = TextView(this).apply {
            text = "次の一手: 待機中"
            textSize = 15f
            setTextColor(Color.parseColor("#FDE047"))
            setPadding(0, 8, 0, 8)
        }
        val watch = TextView(this).apply {
            text = "警戒カード: -"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        val sync = TextView(this).apply {
            text = "辞書: 同期待ち"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 4, 0, 12)
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val prevBtn = Button(this).apply {
            text = "前へ"
            setOnClickListener { moveStep(-1) }
        }
        val nextBtn = Button(this).apply {
            text = "次へ"
            setOnClickListener { moveStep(1) }
        }
        val pauseBtn = Button(this).apply {
            text = "一時停止"
            setOnClickListener { togglePause() }
        }
        val hideBtn = Button(this).apply {
            text = "畳む"
            setOnClickListener { toggleExpanded() }
        }

        controls.addView(prevBtn)
        controls.addView(nextBtn)
        controls.addView(pauseBtn)
        controls.addView(hideBtn)

        root.addView(status)
        root.addView(guess)
        root.addView(step)
        root.addView(watch)
        root.addView(sync)
        root.addView(controls)

        statusText = status
        guessText = guess
        stepText = step
        watchText = watch
        syncText = sync
        pauseButton = pauseBtn
        return root
    }

    private fun attachDraggable(
        view: View,
        params: WindowManager.LayoutParams,
        onTap: () -> Unit
    ) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > 12 || kotlin.math.abs(dy) > 12) {
                        moved = true
                    }
                    params.x = (initialX + dx).coerceAtLeast(0)
                    params.y = (initialY + dy).coerceAtLeast(0)
                    runCatching { windowManager.updateViewLayout(v, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.performClick()
                        onTap()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleExpanded() {
        isExpanded = !isExpanded
        panelView?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        bubbleView?.visibility = if (isExpanded) View.GONE else View.VISIBLE
    }

    private fun togglePause() {
        isPaused = !isPaused
        pauseButton?.text = if (isPaused) "再開" else "一時停止"
        statusText?.text = if (isPaused) "状態: 一時停止中" else "状態: 自動解析中"
        bubbleText?.text = if (isPaused) "SV\n停止" else "SV\n解析中"
    }

    private fun moveStep(delta: Int) {
        val plan = latestPlan ?: return
        if (plan.steps.isEmpty()) return
        currentStepIndex = (currentStepIndex + delta).coerceIn(0, plan.steps.lastIndex)
        renderPlan(plan)
    }

    private fun startPollingLoop() {
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            var simulatedTurn = 1
            while (true) {
                delay(POLL_INTERVAL_MS)
                if (isPaused) continue

                val frame = captureController.captureFrame()
                val bundle = syncManager.currentBundle()
                val sampleHand = bundle.cards.values.take(4)
                val sampleEnemyBoard = bundle.cards.values.drop(1).take(1)
                val enemyCard = bundle.cards["r_loot_2"] ?: bundle.cards.values.firstOrNull()

                val snapshot = BoardSnapshot(
                    turn = simulatedTurn,
                    pp = simulatedTurn.coerceAtMost(10),
                    enemyPp = simulatedTurn.coerceAtMost(10),
                    myHp = 20,
                    enemyHp = if (frame != null) 14 else 16,
                    enemyLeaderClass = "ロイヤル",
                    myHand = sampleHand,
                    myBoard = emptyList(),
                    enemyBoard = sampleEnemyBoard,
                    newlySeenEnemyCards = if (simulatedTurn % 3 == 0 && enemyCard != null) {
                        listOf(enemyCard)
                    } else {
                        emptyList()
                    }
                )

                val plan = advisorEngine.analyze(snapshot)
                latestPlan = plan
                currentStepIndex = 0
                renderPlan(plan)
                simulatedTurn = if (simulatedTurn >= 10) 1 else simulatedTurn + 1
            }
        }
    }

    private fun renderPlan(plan: MatchPlan) {
        val step = plan.steps.getOrNull(currentStepIndex)
        val badge = if (plan.lethal) "【リーサル】" else "【T${plan.turn}】"

        guessText?.text = "相手: ${plan.guess.archetypeName} (${plan.guess.confidence}%)"
        stepText?.text = if (step != null) {
            "$badge ${step.stepNumber}/${plan.steps.size}: ${step.summary}"
        } else {
            "$badge 手順計算中"
        }
        watchText?.text = "警戒: ${plan.guess.watchWarnings.joinToString(" / ").ifBlank { "-" }}"
        bubbleText?.text = if (plan.lethal) "SV\nLTH!" else "SV\nT${plan.turn}"

        val ringParams = highlightView?.layoutParams as? WindowManager.LayoutParams
        if (step != null && ringParams != null) {
            when (step.highlight.zone) {
                TargetZone.HAND -> {
                    ringParams.x = 240 + step.highlight.slotIndex * 150
                    ringParams.y = 1980
                    highlightView?.visibility = View.VISIBLE
                }
                TargetZone.ENEMY_BOARD -> {
                    ringParams.x = 420
                    ringParams.y = 920
                    highlightView?.visibility = View.VISIBLE
                }
                TargetZone.ENEMY_LEADER -> {
                    ringParams.x = 470
                    ringParams.y = 420
                    highlightView?.visibility = View.VISIBLE
                }
                TargetZone.MY_BOARD -> {
                    ringParams.x = 420
                    ringParams.y = 1420
                    highlightView?.visibility = View.VISIBLE
                }
                TargetZone.NONE -> {
                    highlightView?.visibility = View.GONE
                }
            }
            runCatching { windowManager.updateViewLayout(highlightView, ringParams) }
        }
    }

    private fun updateSyncLabel(status: SyncStatus) {
        syncText?.text = "辞書: ${status.state} (v${status.version} / ${status.cardCount}枚)"
    }

    private fun removeOverlayViews() {
        listOf(bubbleView, panelView, highlightView).forEach { v ->
            if (v != null) {
                runCatching { windowManager.removeView(v) }
            }
        }
        bubbleView = null
        panelView = null
        highlightView = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SV Advisor Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, OverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SV Advisor")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopPending)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        pollJob?.cancel()
        serviceScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        removeOverlayViews()
        captureController.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
