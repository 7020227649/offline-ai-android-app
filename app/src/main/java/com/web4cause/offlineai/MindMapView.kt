package com.web4cause.offlineai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive Mind Map canvas supporting:
 * - Smooth horizontal tree layout with curved Bezier connectors
 * - Color-coded depth branches
 * - Pan, pinch-to-zoom, and tap-to-select nodes
 * - Crisp PNG bitmap rendering for sharing/export
 */
class MindMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class PlacedNode(
        val node: MindNode,
        val rect: RectF,
        val depth: Int,
        val branchColor: Int,
        val parentCenterX: Float?,
        val parentCenterY: Float?
    )

    private var rootNode: MindNode? = null
    private var selectedNodeId: String? = null
    private val placedNodes = mutableListOf<PlacedNode>()
    private var contentBounds = RectF()
    private var onNodeSelected: ((MindNode) -> Unit)? = null

    private var scaleFactor = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var needsFit = true

    private val density = context.resources.displayMetrics.density
    private val branchPalette = intArrayOf(
        Color.parseColor("#10B981"), // emerald
        Color.parseColor("#F59E0B"), // amber
        Color.parseColor("#A855F7"), // purple
        Color.parseColor("#06B6D4"), // cyan
        Color.parseColor("#EC4899"), // pink
        Color.parseColor("#6366F1")  // indigo
    )

    private val bgColor = Color.parseColor("#0F172A")
    private val rootFill = Color.parseColor("#2563EB")
    private val leafFill = Color.parseColor("#1E293B")
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = 13.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val rootTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFFF")
        textSize = 15.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val edgePath = Path()

    private val padH = 14f * density
    private val padV = 10f * density
    private val hGap = 52f * density
    private val vGap = 16f * density
    private val maxNodeTextW = 165f * density
    private val cornerR = 12f * density

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val prev = scaleFactor
            scaleFactor = (scaleFactor * detector.scaleFactor).coerceIn(0.3f, 2.8f)
            val ratio = scaleFactor / prev
            offsetX = detector.focusX - (detector.focusX - offsetX) * ratio
            offsetY = detector.focusY - (detector.focusY - offsetY) * ratio
            invalidate()
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            if (scaleDetector.isInProgress) return true
            offsetX -= distanceX
            offsetY -= distanceY
            invalidate()
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val worldX = (e.x - offsetX) / scaleFactor
            val worldY = (e.y - offsetY) / scaleFactor
            val hit = placedNodes.lastOrNull { it.rect.contains(worldX, worldY) }
            if (hit != null) {
                selectedNodeId = hit.node.id
                onNodeSelected?.invoke(hit.node)
                invalidate()
            }
            return true
        }
    })

    fun setOnNodeSelectedListener(listener: (MindNode) -> Unit) {
        onNodeSelected = listener
    }

    fun setMindMap(root: MindNode?, selectId: String? = null, fitView: Boolean = false) {
        rootNode = root
        selectedNodeId = selectId ?: root?.id
        recomputeLayout()
        if (fitView) {
            needsFit = true
            fitToScreen()
        }
        invalidate()
    }

    fun setSelectedNodeId(id: String?) {
        selectedNodeId = id
        invalidate()
    }

    fun fitToScreen() {
        if (width <= 0 || height <= 0 || placedNodes.isEmpty()) {
            needsFit = true
            return
        }
        val cw = contentBounds.width().coerceAtLeast(1f)
        val ch = contentBounds.height().coerceAtLeast(1f)
        val margin = 32f * density
        val sx = (width - margin * 2f) / cw
        val sy = (height - margin * 2f) / ch
        scaleFactor = min(sx, sy).coerceIn(0.32f, 1.35f)
        offsetX = width / 2f - contentBounds.centerX() * scaleFactor
        offsetY = height / 2f - contentBounds.centerY() * scaleFactor
        needsFit = false
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (needsFit) fitToScreen()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val scaled = scaleDetector.onTouchEvent(event)
        val scrolled = gestureDetector.onTouchEvent(event)
        return scaled || scrolled || super.onTouchEvent(event)
    }

    private fun wrapLines(text: String, paint: Paint): List<String> {
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("")
        val lines = mutableListOf<String>()
        var current = words[0]
        for (i in 1 until words.size) {
            val candidate = "$current ${words[i]}"
            if (paint.measureText(candidate) <= maxNodeTextW) {
                current = candidate
            } else {
                lines.add(current)
                current = words[i]
            }
        }
        lines.add(current)
        return lines
    }

    private val heightCache = HashMap<String, Float>()
    private val sizeCache = HashMap<String, Pair<Float, Float>>()

    private fun measureNodeSize(node: MindNode, depth: Int): Pair<Float, Float> {
        val key = "${node.id}:$depth"
        sizeCache[key]?.let { return it }
        val p = if (depth == 0) rootTextPaint else textPaint
        val lines = wrapLines(node.label, p)
        val maxLineW = lines.maxOfOrNull { p.measureText(it) } ?: 60f * density
        val lineH = (p.fontMetrics.descent - p.fontMetrics.ascent) * 1.15f
        val w = (maxLineW + padH * 2f).coerceAtLeast(80f * density)
        val h = (lines.size * lineH + padV * 2f).coerceAtLeast(40f * density)
        val size = w to h
        sizeCache[key] = size
        return size
    }

    private fun subtreeHeight(node: MindNode, depth: Int): Float {
        heightCache[node.id]?.let { return it }
        val (_, nh) = measureNodeSize(node, depth)
        val total = if (node.children.isEmpty()) {
            nh
        } else {
            val childrenH = node.children.sumOf { subtreeHeight(it, depth + 1).toDouble() }.toFloat() +
                vGap * (node.children.size - 1)
            max(nh, childrenH)
        }
        heightCache[node.id] = total
        return total
    }

    private fun recomputeLayout() {
        placedNodes.clear()
        heightCache.clear()
        sizeCache.clear()
        val root = rootNode ?: return
        placeRecursive(root, depth = 0, x = 0f, topY = 0f, branchColor = rootFill, parentX = null, parentY = null)

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in placedNodes) {
            minX = min(minX, p.rect.left)
            minY = min(minY, p.rect.top)
            maxX = max(maxX, p.rect.right)
            maxY = max(maxY, p.rect.bottom)
        }
        contentBounds = RectF(minX, minY, maxX, maxY)
    }

    private fun placeRecursive(
        node: MindNode,
        depth: Int,
        x: Float,
        topY: Float,
        branchColor: Int,
        parentX: Float?,
        parentY: Float?
    ) {
        val (nw, nh) = measureNodeSize(node, depth)
        val totalH = subtreeHeight(node, depth)
        val nodeTop = topY + (totalH - nh) / 2f
        val rect = RectF(x, nodeTop, x + nw, nodeTop + nh)
        placedNodes.add(PlacedNode(node, rect, depth, branchColor, parentX, parentY))

        if (node.children.isEmpty()) return

        var cursorY = topY
        val childrenSum = node.children.sumOf { subtreeHeight(it, depth + 1).toDouble() }.toFloat() +
            vGap * (node.children.size - 1)
        if (childrenSum < totalH) {
            cursorY += (totalH - childrenSum) / 2f
        }

        val childX = rect.right + hGap
        for ((index, child) in node.children.withIndex()) {
            val cColor = if (depth == 0) branchPalette[index % branchPalette.size] else branchColor
            val cSubH = subtreeHeight(child, depth + 1)
            placeRecursive(child, depth + 1, childX, cursorY, cColor, rect.right, rect.centerY())
            cursorY += cSubH + vGap
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(bgColor)
        if (placedNodes.isEmpty()) return

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scaleFactor, scaleFactor)
        drawMap(canvas, highlightSelected = true)
        canvas.restore()
    }

    private fun drawMap(canvas: Canvas, highlightSelected: Boolean) {
        // Draw curved connectors first
        for (p in placedNodes) {
            val px = p.parentCenterX ?: continue
            val py = p.parentCenterY ?: continue
            val cx = p.rect.left
            val cy = p.rect.centerY()
            val midX = (px + cx) / 2f

            edgePaint.color = p.branchColor
            edgePath.reset()
            edgePath.moveTo(px, py)
            edgePath.cubicTo(midX, py, midX, cy, cx, cy)
            canvas.drawPath(edgePath, edgePaint)
        }

        // Draw rounded node cards
        for (p in placedNodes) {
            val isSelected = highlightSelected && p.node.id == selectedNodeId
            nodePaint.color = when (p.depth) {
                0 -> rootFill
                1 -> p.branchColor
                else -> leafFill
            }
            canvas.drawRoundRect(p.rect, cornerR, cornerR, nodePaint)

            strokePaint.color = if (isSelected) Color.parseColor("#FFFFFF") else p.branchColor
            strokePaint.strokeWidth = (if (isSelected) 3f else 1.5f) * density
            canvas.drawRoundRect(p.rect, cornerR, cornerR, strokePaint)

            val tp = if (p.depth == 0) rootTextPaint else textPaint
            val lines = wrapLines(p.node.label, tp)
            val fm = tp.fontMetrics
            val lineH = (fm.descent - fm.ascent) * 1.15f
            val totalTextH = lines.size * lineH
            var baselineY = p.rect.centerY() - totalTextH / 2f - fm.ascent

            for (line in lines) {
                canvas.drawText(line, p.rect.left + padH, baselineY, tp)
                baselineY += lineH
            }
        }
    }

    fun renderToBitmap(): Bitmap? {
        if (placedNodes.isEmpty()) return null
        val margin = (48f * density).toInt()
        val bw = (contentBounds.width() + margin * 2).toInt().coerceIn(400, 2048)
        val bh = (contentBounds.height() + margin * 2).toInt().coerceIn(300, 2048)
        val scale = min(
            (bw - margin * 2f) / contentBounds.width().coerceAtLeast(1f),
            (bh - margin * 2f) / contentBounds.height().coerceAtLeast(1f)
        )

        val bmp = runCatching {
            Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)
        canvas.save()
        canvas.translate(
            bw / 2f - contentBounds.centerX() * scale,
            bh / 2f - contentBounds.centerY() * scale
        )
        canvas.scale(scale, scale)
        drawMap(canvas, highlightSelected = false)
        canvas.restore()

        // Watermark
        val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 11f * density
        }
        canvas.drawText("Offline Ai • web4cause.com", 18f * density, bh - 14f * density, wmPaint)
        return bmp
    }
}
