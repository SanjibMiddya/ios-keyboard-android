package org.iosclone.keyboard.view

import org.iosclone.keyboard.i18n.tr

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import org.iosclone.keyboard.theme.ColorMath
import org.iosclone.keyboard.theme.ThemeColors

/**
 * iOS 26 style popup menu (globe / emoji long-press, "⋯" on wide screens, translate
 * language picker): a big rounded glass card with scrollable text rows when the list
 * exceeds available screen height, the current choice on a gray pill, and an optional
 * row of icon buttons (the one-handed keyboard positions).
 */
class IOSContextMenu(
    private val context: Context,
    private val theme: ThemeColors
) {
    data class Item(val title: String, val selected: Boolean = false, val action: () -> Unit)
    data class IconItem(val icon: String, val selected: Boolean, val description: String, val action: () -> Unit)

    private val items = mutableListOf<Item>()
    private val iconItems = mutableListOf<IconItem>()
    private var popup: PopupWindow? = null
    private val d = context.resources.displayMetrics.density

    fun item(title: String, selected: Boolean = false, action: () -> Unit) = apply { items += Item(title, selected, action) }
    fun iconItem(icon: String, selected: Boolean, description: String, action: () -> Unit) =
        apply { iconItems += IconItem(icon, selected, description, action) }

    val isShowing: Boolean get() = popup?.isShowing == true
    fun dismiss() = popup?.dismiss()

    /** Builds the card (also used directly by screenshot tests). */
    fun buildContent(): LinearLayout = buildContent(maxItemsHeightPx = 0)

    fun buildContent(maxItemsHeightPx: Int): LinearLayout {
        val panelColor = if (theme.isDark) 0xFC2C2C2E.toInt() else 0xFCFFFFFF.toInt()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(panelColor)
                cornerRadius = 26f * d
                setStroke(maxOf(1, (0.7f * d).toInt()), if (theme.isDark) 0x29FFFFFF else 0x14000000)
            }
            elevation = 18f * d
            val p = (8 * d).toInt()
            setPadding(p, p, p, p)
        }
        if (maxItemsHeightPx > 0 && items.isNotEmpty()) {
            val listCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            for (it in items) listCol.addView(row(it))
            val scroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                isNestedScrollingEnabled = true
                addView(
                    listCol,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxItemsHeightPx))
        } else {
            for (it in items) root.addView(row(it))
        }
        if (iconItems.isNotEmpty()) {
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (54 * d).toInt())
            }
            for (ic in iconItems) bar.addView(iconButton(ic))
            root.addView(bar)
        }
        return root
    }

    private fun pill(selected: Boolean) = if (!selected) null else GradientDrawable().apply {
        setColor(if (theme.isDark) 0x24FFFFFF else ColorMath.withAlpha(0xFF787880.toInt(), 0x29))
        cornerRadius = 22f * d
    }

    private fun row(item: Item): View = TextView(context).apply {
        text = tr(item.title)
        textSize = 17f
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setTextColor(theme.textPrimary)
        gravity = Gravity.CENTER_VERTICAL
        val ph = (16 * d).toInt()
        setPadding(ph, 0, ph, 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (48 * d).toInt()).apply {
            bottomMargin = (2 * d).toInt()
        }
        background = pill(item.selected)
        isClickable = true
        setOnClickListener { popup?.dismiss(); item.action() }
    }

    private fun iconButton(ic: IconItem): View = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f).apply {
            val m = (4 * d).toInt(); setMargins(m, 0, m, 0)
        }
        val id = context.resources.getIdentifier(ic.icon, "drawable", context.packageName)
        if (id != 0) setImageResource(id)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val p = (9 * d).toInt()
        setPadding(p, p, p, p)
        setColorFilter(theme.textPrimary)
        contentDescription = ic.description
        background = pill(ic.selected)
        setOnClickListener { popup?.dismiss(); ic.action() }
    }

    /**
     * Shows the card above or below [anchorView]-relative rect ([anchorLeft], [anchorTop]),
     * clamped inside the visible window and automatically scrollable when taller than available space.
     */
    fun show(anchorView: View, anchorLeft: Float, anchorTop: Float, widthDp: Int = 250, alignRight: Boolean = false, below: Boolean = false) {
        if (anchorView.windowToken == null) return
        val w = (widthDp * d).toInt()
        val loc = IntArray(2)
        anchorView.getLocationInWindow(loc)
        val margin = (8 * d).toInt()
        val windowHeight = anchorView.height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels

        val unconstrained = buildContent(maxItemsHeightPx = 0)
        unconstrained.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val naturalH = unconstrained.measuredHeight

        val maxAllowedH = if (below) {
            val belowSpace = windowHeight - (loc[1] + anchorTop.toInt() + margin) - margin * 2
            maxOf(belowSpace, (240 * d).toInt()).coerceAtMost((windowHeight * 0.65f).toInt())
        } else {
            val aboveSpace = loc[1] + anchorTop.toInt() - margin * 2
            maxOf(aboveSpace, (240 * d).toInt()).coerceAtMost((windowHeight * 0.65f).toInt())
        }

        val chromePad = (16 * d).toInt() + if (iconItems.isNotEmpty()) (54 * d).toInt() else 0
        val content: View
        val h: Int
        if (naturalH > maxAllowedH && maxAllowedH > chromePad + (80 * d).toInt()) {
            val scrollH = (maxAllowedH - chromePad).coerceAtLeast((120 * d).toInt())
            content = buildContent(maxItemsHeightPx = scrollH)
            h = maxAllowedH
        } else {
            content = unconstrained
            h = naturalH
        }

        // Never focusable: a focusable popup takes window focus from the app's text field, and
        // Android then hides the keyboard (and the menu with it), over and over.
        popup = PopupWindow(content, w, h, false).apply {
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setOnDismissListener { open.remove(this@IOSContextMenu) }
            elevation = 18f * d
            isClippingEnabled = true
        }

        var x = loc[0] + anchorLeft.toInt() - (if (alignRight) w else 0)
        x = x.coerceIn(loc[0] + margin, (loc[0] + anchorView.width - w - margin).coerceAtLeast(loc[0] + margin))
        val rawY = if (below) loc[1] + anchorTop.toInt() + margin else loc[1] + anchorTop.toInt() - h - margin
        val maxY = (windowHeight - h - margin).coerceAtLeast(margin)
        val y = rawY.coerceIn(margin, maxY)
        try {
            popup?.showAtLocation(anchorView, Gravity.NO_GRAVITY, x, y)
            open.add(this)
        } catch (_: Exception) {
        }
    }

    /** The popup itself, for tests. */
    fun popupForTest(): PopupWindow? = popup
    fun titlesForTest(): List<String> = items.map { it.title }

    companion object {
        private val open = java.util.Collections.newSetFromMap(java.util.WeakHashMap<IOSContextMenu, Boolean>())

        /** Closes any open menu (the keyboard is hiding, or a page changed). */
        fun dismissAll() {
            for (m in open.toList()) try { m.popup?.dismiss() } catch (_: Exception) {}
            open.clear()
        }

        fun anyOpenForTest(): Boolean = open.any { it.isShowing }
        fun lastForTest(): IOSContextMenu? = open.lastOrNull()
    }
}
