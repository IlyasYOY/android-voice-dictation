package io.github.ilyasyoy.voicedictation.ui.design

import android.animation.ValueAnimator
import android.graphics.*
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import kotlin.math.*
import io.github.ilyasyoy.voicedictation.audio.*

internal enum class CurrentVisual { IDLE, CONNECTING, RECORDING, PROCESSING, ON_DEVICE, CHECKING, EDITING, KEPT_UNCHANGED, ATTENTION, ERROR }

/** Shared state palette and PCM-reactive shape. No microphone, network, or PCM ownership here. */
internal class CurrentDrawable : Drawable(), Animatable {
    var visual = CurrentVisual.IDLE
        set(value) { if (field != value) {
            field = value
            if (value != CurrentVisual.RECORDING) { voice = VoiceLevels.Silence; freshness = 0f }
            colors.copyInto(previousColors)
            previousInk = ink
            pigmentProgress = 0f
            if (!ValueAnimator.areAnimatorsEnabled()) settlePigment()
            invalidateSelf()
        } }
    var levels: VoiceLevelSource = VoiceLevelSource.Silent
    var hasCursorContext = false
        set(value) { if (field != value) { field = value; invalidateSelf() } }
    var contextInk = 0xFF533274.toInt()
        set(value) { if (field != value) { field = value; invalidateSelf() } }
    private var voice = VoiceLevels.Silence
    private var freshness = 0f
    private var voicePhase = 0.0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var opacity = 255
    private var running = false
    private var lastFrame = 0L
    private var phase = 0.0
    private var energy = .12f
    private val colors = SoftCurrentPalette.NeutralLayers.copyOf()
    private val previousColors = colors.copyOf()
    private var ink = SoftCurrentPalette.ink(CurrentVisual.IDLE)
    private var previousInk = ink
    private var pigmentProgress = 1f
    private var editMix = 0f
    private var editSeconds = 0f
    private val xs=FloatArray(72)
    private val ys=FloatArray(72)
    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrame).coerceIn(0, 64) / 1000f)
            lastFrame = now
            val enabled = ValueAnimator.areAnimatorsEnabled()
            advanceFrame(dt, System.nanoTime(), enabled)
            invalidateSelf()
            if (enabled) scheduleSelf(this, now + 33) else stop()
        }
    }
    /** Explicit clock keeps normalized motion identical and independently verifiable in both hosts. */
    internal fun advanceFrame(dt: Float, nowNanos: Long, motionEnabled: Boolean) {
        if (motionEnabled) {
            val target = when (visual) {
                CurrentVisual.RECORDING -> .12f
                CurrentVisual.PROCESSING, CurrentVisual.ON_DEVICE -> .48f
                CurrentVisual.EDITING -> .12f
                CurrentVisual.CONNECTING -> .28f
                else -> .12f
            }
            // Blend velocity and pigment as well as the outline: state changes never jump to a new frame.
            energy += (target - energy) * (1 - exp(-dt * 4))
            pigmentProgress = 1 - (1 - pigmentProgress) * exp(-dt * 10)
            if (pigmentProgress > .999f) pigmentProgress = 1f
            val targetColors = SoftCurrentPalette.layers(visual)
            for (i in colors.indices) colors[i] = blend(previousColors[i], targetColors[i], pigmentProgress)
            ink = blend(previousInk, SoftCurrentPalette.ink(visual), pigmentProgress)
            voice = if (visual == CurrentVisual.RECORDING) levels.current() else VoiceLevels.Silence
            freshness = voice.freshness(nowNanos)
            voicePhase += dt * (voice.loudness.safeUnit() * freshness * 7.0)
            phase += dt * (.28 + energy * 3.4)
            if (visual == CurrentVisual.EDITING) {
                editMix = (editMix + dt / .28f).coerceAtMost(1f)
                editSeconds = (editSeconds + dt).coerceAtMost(2f)
            } else {
                editMix = (editMix - dt / .18f).coerceAtLeast(0f)
                if (editMix == 0f) editSeconds = 0f
            }
        } else {
            voice = VoiceLevels.Silence; freshness = 0f
            settleMotion()
        }
    }
    private fun settleMotion() {
        settlePigment()
        editMix = if (visual == CurrentVisual.EDITING) 1f else 0f
        editSeconds = if (visual == CurrentVisual.EDITING) 2f else 0f
    }
    private fun settlePigment() {
        SoftCurrentPalette.layers(visual).copyInto(colors)
        ink = SoftCurrentPalette.ink(visual)
        pigmentProgress = 1f
    }
    override fun start() {
        if (running || !ValueAnimator.areAnimatorsEnabled()) return
        running = true; lastFrame = SystemClock.uptimeMillis(); scheduleSelf(frame, lastFrame)
    }
    override fun stop() { running = false; voice = VoiceLevels.Silence; freshness = 0f; unscheduleSelf(frame) }
    override fun isRunning() = running
    private fun blend(a: Int, b: Int, amount: Float): Int {
        fun channel(shift: Int) = (((a ushr shift) and 255) * (1-amount) + ((b ushr shift) and 255) * amount).toInt()
        return Color.argb(channel(24),channel(16),channel(8),channel(0))
    }
    override fun draw(canvas: Canvas) {
        if (!ValueAnimator.areAnimatorsEnabled()) { voice = VoiceLevels.Silence; freshness = 0f; settleMotion() }
        val w = min(bounds.width(), bounds.height()).toFloat()
        val x = bounds.exactCenterX(); val y = bounds.exactCenterY()
        paint.style = Paint.Style.FILL
        colors.forEachIndexed { layer, base ->
            // Even the strongest morph plus drift stays inside the control's touch bounds.
            val radius = w * (.40f - layer * .019f)
            for (i in 0 until 72) {
                val angle = i * 2.0 * PI / 72
                val r = radius * CurrentGeometry.radius(angle, layer, phase, voicePhase, voice, freshness)
                xs[i]=(x+r*cos(angle)+sin(phase+layer*.7)*w*.007).toFloat()
                ys[i]=(y+r*.97*sin(angle)+cos(phase*.65+layer*.5)*w*.007).toFloat()
            }
            path.reset()
            path.moveTo((xs.last()+xs.first())/2,(ys.last()+ys.first())/2)
            for (i in xs.indices) {
                val next=(i+1)%xs.size
                path.quadTo(xs[i],ys[i],(xs[i]+xs[next])/2,(ys[i]+ys[next])/2)
            }
            path.close()
            val glow = blend(base,SoftCurrentPalette.Surface,.07f)
            val travel = (sin(phase*.6)*w*.15f).toFloat()
            paint.shader = LinearGradient(x-w*.45f+travel,y-w*.35f,x+w*.45f+travel,y+w*.4f, intArrayOf(base,glow,base),floatArrayOf(0f,.55f,1f),Shader.TileMode.CLAMP)
            paint.alpha = opacity
            canvas.drawPath(path,paint)
        }
        paint.shader = null
        paint.color = ink
        paint.alpha = opacity; paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        val reveal = editMix * editMix * (3f - 2f * editMix)
        paint.alpha = (opacity * (1f - reveal)).toInt()
        paint.strokeWidth = max(1f,w*.006f)
        if (visual == CurrentVisual.CHECKING || visual == CurrentVisual.KEPT_UNCHANGED) {
            paint.alpha = opacity
            if (visual == CurrentVisual.CHECKING) {
                paint.style = Paint.Style.FILL
                repeat(3) { i -> canvas.drawCircle(x + (i - 1) * w * .105f, y, w * .025f, paint) }
            } else {
                paint.strokeWidth = max(1f, w * .036f)
                paint.strokeJoin = Paint.Join.ROUND
                path.reset()
                path.moveTo(x - w * .107f, y + w * .002f)
                path.lineTo(x - w * .034f, y + w * .075f)
                path.lineTo(x + w * .115f, y - w * .075f)
                canvas.drawPath(path, paint)
            }
            return
        }
        if (reveal < 1f) repeat(4) { line ->
            path.reset()
            for (i in 0..64) {
                val t=i/64f
                val px=x+(t-.5f)*w*.48f
                val py=y+sin(t*PI*2+line*.48+phase*.45)*sin(t*PI)*w*(.075f+energy*.035f+voice.loudness.safeUnit()*freshness*.065f)
                if (i==0) path.moveTo(px,py.toFloat()) else path.lineTo(px,py.toFloat())
            }
            canvas.drawPath(path,paint)
        }
        if (reveal > 0f) drawEditingLines(canvas, x, y, w, reveal)
        if (visual == CurrentVisual.ON_DEVICE) drawDeviceBadge(canvas, x + w * .29f, y + w * .29f, w)
        if (hasCursorContext && visual == CurrentVisual.IDLE) drawContextBrackets(canvas, x, y, w)
    }

    private fun drawContextBrackets(canvas: Canvas, x: Float, y: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1.4f, w * .038f)
        paint.color = contextInk
        paint.alpha = opacity
        for (side in listOf(-1f, 1f)) {
            val outer = x + side * w * .463f
            val inner = x + side * w * .397f
            path.reset()
            path.moveTo(inner, y - w * .22f)
            path.quadTo(outer, y - w * .22f, outer, y - w * .145f)
            path.lineTo(outer, y + w * .145f)
            path.quadTo(outer, y + w * .22f, inner, y + w * .22f)
            canvas.drawPath(path, paint)
        }
    }

    private fun drawDeviceBadge(canvas: Canvas, x: Float, y: Float, w: Float) {
        paint.style = Paint.Style.FILL
        paint.color = 0xFF144C43.toInt()
        paint.alpha = opacity
        canvas.drawRoundRect(x-w*.13f,y-w*.13f,x+w*.13f,y+w*.13f,w*.05f,w*.05f,paint)
        paint.style = Paint.Style.STROKE
        paint.color = 0xFFA0F0DC.toInt()
        paint.alpha = opacity
        paint.strokeWidth = max(1.4f, w * .009f)
        canvas.drawRoundRect(x-w*.052f,y-w*.076f,x+w*.052f,y+w*.076f,w*.018f,w*.018f,paint)
        canvas.drawLine(x-w*.018f,y+w*.044f,x+w*.018f,y+w*.044f,paint)
    }

    private fun drawEditingLines(canvas: Canvas, x: Float, y: Float, w: Float, reveal: Float) {
        val alignment = ((editSeconds - .20f) / .58f).coerceIn(0f, 1f)
        val settle = alignment * alignment * (3f - 2f * alignment)
        val pulse = if (editSeconds < .78f) 1f else .94f + .06f * sin(phase * 3.2).toFloat()
        paint.strokeWidth = max(1.3f, w * .027f)
        repeat(3) { row ->
            val stagger = (1f - settle) * (row - 1) * w * .048f
            val left = x - w * .19f + stagger
            val right = x + w * (if (row == 2) .115f else .19f) - stagger * (if (row == 1) 1.4f else .5f)
            val lineY = y + (row - 1) * w * .122f
            paint.color = ink
            paint.alpha = (opacity * reveal * pulse).toInt()
            canvas.drawLine(left, lineY, right, lineY, paint)
            val sweep = (editSeconds - .22f) / .56f
            if (sweep > 0f && sweep < 1f) {
                val at = left + (right - left) * sweep
                paint.color = blend(ink, SoftCurrentPalette.Surface, .62f)
                paint.alpha = (opacity * reveal * sin(PI * sweep).toFloat()).toInt()
                canvas.drawLine(max(left, at - w * .04f), lineY, min(right, at + w * .04f), lineY, paint)
            }
        }
    }
    override fun setAlpha(alpha: Int) { opacity=alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter=colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
