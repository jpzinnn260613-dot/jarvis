package br.com.jarvis.service

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import br.com.jarvis.assistant.AssistantEngine
import br.com.jarvis.assistant.AssistantState
import br.com.jarvis.assistant.JarvisState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Bolha flutuante (SYSTEM_ALERT_WINDOW) estilo HUD.
 *
 * - Tocar: começa a conversa ou, se já estiver ocupado, interrompe.
 * - Arrastar: move a bolha (a posição vale enquanto o serviço vive).
 *
 * O serviço só existe com a permissão "sobrepor outros apps" concedida;
 * sem ela, [start] nem tenta adicionar a janela.
 */
class OverlayService : android.app.Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null
    private var bubbleView: JarvisBubbleView? = null
    private var statusView: TextView? = null
    private var rootView: LinearLayout? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            JarvisState.setError("Permita \"sobrepor outros apps\" para usar a bolha flutuante.")
            stopSelf()
            return
        }
        buildOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        rootView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        bubbleView = null
        statusView = null
        rootView = null
        super.onDestroy()
    }

    private fun buildOverlay() {
        val size = dp(72)
        val bubble = JarvisBubbleView(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        val status = TextView(this).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            textSize = 12f
            setTextColor(Color.rgb(140, 255, 255))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(200, 3, 16, 28))
                setStroke(1, Color.argb(160, 0, 229, 255))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(6)
                width = dp(168)
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(bubble)
            addView(status)
        }

        bubble.setOnTouchListener(DragAndTapListener(
            onDrag = { dxPx, dyPx, downX, downY -> moveBubble(dxPx, dyPx, downX, downY) },
            onTap = { AssistantEngine.onBubbleTap() }
        ))

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = dp(16)
            y = dp(88)
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        params = layoutParams
        bubbleView = bubble
        statusView = status
        rootView = root

        runCatching {
            windowManager?.addView(root, layoutParams)
        }.onFailure {
            JarvisState.setError("Não consegui mostrar a bolha flutuante neste aparelho.")
            stopSelf()
            return
        }

        scope.launch {
            combine(
                JarvisState.state,
                JarvisState.partialAssistantText,
                JarvisState.partialUserText,
                JarvisState.wakeWordActive,
                JarvisState.lastError
            ) { state, assistant, user, wake, error ->
                OverlayUi(state, assistant, user, wake, error)
            }.collect { ui ->
                bubble.setAssistantState(ui.state)
                status.text = statusText(ui)
            }
        }
    }

    private data class OverlayUi(
        val state: AssistantState,
        val assistantText: String,
        val userText: String,
        val wakeActive: Boolean,
        val error: String?
    )

    private fun statusText(ui: OverlayUi): String = when (ui.state) {
        AssistantState.LISTENING ->
            ui.userText.ifBlank { "Ouvindo..." }
        AssistantState.THINKING -> "Pensando..."
        AssistantState.SPEAKING ->
            ui.assistantText.ifBlank { "Falando..." }
        AssistantState.ERROR ->
            ui.error ?: "Algo deu errado"
        AssistantState.IDLE ->
            if (ui.wakeActive) "Diga “Jarvis”" else "Toque para falar"
    }

    private fun moveBubble(dxPx: Float, dyPx: Float, downX: Float, downY: Float) {
        val root = rootView ?: return
        val layoutParams = params ?: return
        // Gravidade BOTTOM|END: x cresce para a esquerda, y cresce para cima.
        layoutParams.x = (downX - dxPx).toInt()
        layoutParams.y = (downY - dyPx).toInt()
        runCatching { windowManager?.updateViewLayout(root, layoutParams) }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

        /** Devolve true se a bolha foi solicitada (a permissão pode faltar). */
        fun start(context: Context): Boolean {
            if (!canDraw(context)) {
                JarvisState.setError(
                    "Permita \"sobrepor outros apps\" para usar a bolha flutuante."
                )
                return false
            }
            return runCatching {
                // Serviço comum (não é foreground): basta startService.
                context.startService(Intent(context, OverlayService::class.java))
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}

/** Arrastar move; soltar sem arrastar conta como toque. */
private class DragAndTapListener(
    private val onDrag: (dxPx: Float, dyPx: Float, downX: Float, downY: Float) -> Unit,
    private val onTap: () -> Unit
) : View.OnTouchListener {

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = currentX(view)
                startY = currentY(view)
                dragging = false
                view.performClick()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && (kotlin.math.abs(dx) > 12 || kotlin.math.abs(dy) > 12)) {
                    dragging = true
                }
                if (dragging) onDrag(dx, dy, startX.toFloat(), startY.toFloat())
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging && event.actionMasked == MotionEvent.ACTION_UP) onTap()
                return true
            }
        }
        return false
    }

    // A posição atual é lida do LayoutParams da janela via tag guardada pelo serviço.
    private fun currentX(view: View): Int =
        (view.rootView?.layoutParams as? WindowManager.LayoutParams)?.x ?: 0

    private fun currentY(view: View): Int =
        (view.rootView?.layoutParams as? WindowManager.LayoutParams)?.y ?: 0
}

/** Anéis do HUD desenhados com Canvas; pulsam conforme o estado da conversa. */
class JarvisBubbleView(context: Context) : View(context) {

    private var assistantState = AssistantState.IDLE
    private var phase = 0f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1_200L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun setAssistantState(newState: AssistantState) {
        if (assistantState == newState) return
        assistantState = newState
        animator.duration = when (newState) {
            AssistantState.SPEAKING, AssistantState.LISTENING -> 650L
            AssistantState.THINKING -> 900L
            else -> 1_600L
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = min(width, height) / 2f

        val (ringColor, coreColor) = when (assistantState) {
            AssistantState.LISTENING -> Color.rgb(0, 229, 255) to Color.rgb(0, 229, 255)
            AssistantState.SPEAKING -> Color.rgb(0, 255, 170) to Color.rgb(0, 255, 170)
            AssistantState.THINKING -> Color.rgb(255, 193, 7) to Color.rgb(255, 193, 7)
            AssistantState.ERROR -> Color.rgb(255, 82, 82) to Color.rgb(255, 82, 82)
            AssistantState.IDLE -> Color.argb(150, 0, 180, 210) to Color.argb(160, 0, 180, 210)
        }

        // halo pulsante enquanto escuta/fala
        if (assistantState == AssistantState.LISTENING || assistantState == AssistantState.SPEAKING) {
            ringPaint.color = Color.argb((90 * (1f - phase)).toInt(), 0, 229, 255)
            ringPaint.strokeWidth = 3f
            canvas.drawCircle(cx, cy, baseRadius * (0.72f + 0.25f * phase), ringPaint)
        }

        // disco interno translúcido
        corePaint.color = Color.argb(52, 0, 40, 60)
        canvas.drawCircle(cx, cy, baseRadius * 0.78f, corePaint)

        // anel externo
        ringPaint.color = ringColor
        ringPaint.strokeWidth = 3.5f
        canvas.drawCircle(cx, cy, baseRadius * 0.86f, ringPaint)

        // anel interno (o "scan" gira/fica mais forte conforme o estado)
        val innerAlpha = when (assistantState) {
            AssistantState.IDLE -> 120
            else -> (170 + 85 * phase).toInt().coerceAtMost(255)
        }
        ringPaint.color = Color.argb(innerAlpha, Color.red(ringColor), Color.green(ringColor), Color.blue(ringColor))
        ringPaint.strokeWidth = 2f
        canvas.drawCircle(cx, cy, baseRadius * 0.62f, ringPaint)

        // ticks do HUD
        ringPaint.strokeWidth = 3f
        val rotation = if (assistantState == AssistantState.SPEAKING) phase * 360f else 0f
        for (i in 0 until 4) {
            val angle = Math.toRadians((i * 90 + rotation).toDouble())
            val inner = baseRadius * 0.86f
            val outer = baseRadius * 0.98f
            val cos = Math.cos(angle).toFloat()
            val sin = Math.sin(angle).toFloat()
            canvas.drawLine(cx + cos * inner, cy + sin * inner, cx + cos * outer, cy + sin * outer, ringPaint)
        }

        // núcleo que "respira"
        val coreRadius = baseRadius * (0.20f + 0.05f * phase)
        corePaint.color = coreColor
        canvas.drawCircle(cx, cy, coreRadius, corePaint)

        // letra J central por cima do núcleo
        letterPaint.color = Color.rgb(2, 24, 38)
        letterPaint.textSize = baseRadius * 0.52f
        val textY = cy - (letterPaint.descent() + letterPaint.ascent()) / 2f
        canvas.drawText("J", cx, textY, letterPaint)
    }
}
