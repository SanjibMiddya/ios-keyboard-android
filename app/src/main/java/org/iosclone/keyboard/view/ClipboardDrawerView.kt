package org.iosclone.keyboard.view

import org.iosclone.keyboard.i18n.tr
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.iosclone.keyboard.clipboard.ClipboardEntry
import org.iosclone.keyboard.clipboard.ClipboardManagerHelper
import org.iosclone.keyboard.theme.ThemeColors
import java.io.File

/** What a clip looks like, for its leading icon. */
enum class ClipKind(val icon: String, val tint: Int, val tint2: Int, val label: String) {
    LINK("ic_link", 0xFF2C2C2E.toInt(), 0xFF636366.toInt(), "Link"),
    EMAIL("ic_mail", 0xFF3A3A3C.toInt(), 0xFF7C7C80.toInt(), "Email"),
    CODE("ic_number", 0xFF48484A.toInt(), 0xFF8E8E93.toInt(), "Code"),
    PHONE("ic_number", 0xFF3A3A3C.toInt(), 0xFF7C7C80.toInt(), "Phone"),
    NUMBER("ic_number", 0xFF48484A.toInt(), 0xFF8E8E93.toInt(), "Number"),
    IMAGE("ic_text_doc", 0xFF0A84FF.toInt(), 0xFF5AC8FA.toInt(), "Image"),
    TEXT("ic_text_doc", 0xFF8E8E93.toInt(), 0xFFAEAEB2.toInt(), "Text");

    companion object {
        private val url = Regex("""^(https?://|www\.)\S+$""", RegexOption.IGNORE_CASE)
        private val email = Regex("""^[\w.+-]+@[\w-]+\.[\w.-]+$""")
        private val number = Regex("""^[+\d][\d\s().,\-/#]{2,}$""")
        private val code = Regex("""^(?:\d{4,8}|[A-Z0-9]{6,8}|\d{3}[- ]\d{3})$""")
        private val phone = Regex("""^\+?[\d\s().\-]{7,}$""")

        fun of(text: String): ClipKind {
            if (text.length > 2000) return TEXT
            val t = text.trim()
            return when {
                url.matches(t) -> LINK
                email.matches(t) -> EMAIL
                code.matches(t) && t.any { it.isDigit() } -> CODE
                phone.matches(t) && t.count { it.isDigit() } in 7..15 && (t.startsWith("+") || t.contains(' ') || t.contains('-') || t.contains('(')) -> PHONE
                number.matches(t) && t.count { it.isDigit() } >= 3 -> NUMBER
                else -> TEXT
            }
        }

        fun splitLink(t: String): Pair<String, String> {
            val noScheme = t.trim().replace(Regex("^(?i)https?://"), "").removePrefix("www.")
            val slash = noScheme.indexOf('/')
            return if (slash < 0) noScheme to "" else noScheme.substring(0, slash) to noScheme.substring(slash).trimEnd('/')
        }
    }
}

class ClipboardDrawerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var onClipSelected: ((String) -> Unit)? = null
    var onEntrySelected: ((ClipboardEntry) -> Unit)? = null
    var onCloseRequested: (() -> Unit)? = null
    var historyEnabled: Boolean = true

    private var helper: ClipboardManagerHelper? = null
    private var theme: ThemeColors = ThemeColors.Light
    private val ui = GlassUi(context, theme)
    private val header = LinearLayout(context)
    private val list = LinearLayout(context)
    private val scroll = ScrollView(context)
    private val empty = LinearLayout(context)

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(ui.dp(18f), ui.dp(10f), ui.dp(12f), ui.dp(6f))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(56f)))

        val body = FrameLayout(context)
        list.orientation = VERTICAL
        list.setPadding(0, 0, 0, ui.dp(12f))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.addView(list)
        body.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        empty.orientation = VERTICAL
        empty.gravity = Gravity.CENTER
        body.addView(empty, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun bindHelper(h: ClipboardManagerHelper) {
        helper = h
        refreshClips()
    }

    fun applyTheme(t: ThemeColors) {
        theme = t
        ui.theme = t
        refreshClips()
    }

    private fun buildHeader(hasClearable: Boolean) {
        header.removeAllViews()
        header.addView(ui.text("Clipboard", 21f, bold = true), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (hasClearable) header.addView(ui.circleButton("ic_trash", tr("Clear history")) { confirmClear() })
        header.addView(ui.circleButton("ic_xmark", tr("Close")) { onCloseRequested?.invoke() })
    }

    private fun confirmClear() {
        val loc = IntArray(2); header.getLocationInWindow(loc)
        val mine = IntArray(2); getLocationInWindow(mine)
        IOSContextMenu(context, theme)
            .item("Clear Unpinned Clips") { helper?.clearHistory(); refreshClips() }
            .item("Cancel") {}
            .show(this, (width - ui.dp(230f)).toFloat(), (loc[1] - mine[1] + header.height + ui.dp(140f)).toFloat(), widthDp = 220)
    }

    var onRequestMediaPermission: (() -> Unit)? = null

    fun refreshClips() {
        val clips = helper?.getRecentClips().orEmpty()
        buildHeader(clips.any { !it.isPinned })
        list.removeAllViews()
        empty.removeAllViews()
        val needsMediaPerm = helper != null && helper!!.screenshotsEnabled() && !helper!!.hasMediaImagesPermission()
        if (needsMediaPerm && onRequestMediaPermission != null) {
            val banner = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(12f), ui.dp(8f), ui.dp(10f), ui.dp(8f))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (theme.isDark) 0x26FFFFFF else 0x12000000)
                    cornerRadius = ui.dp(12f).toFloat()
                }
                isLongClickable = false
            }
            val label = ui.text("Allow Photos for recent screenshots", 13f).apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
            val allowBtn = ui.text("Allow", 13f, bold = true).apply {
                setTextColor(theme.accentBlue)
                setPadding(ui.dp(10f), ui.dp(4f), ui.dp(6f), ui.dp(4f))
                isLongClickable = false
                setOnClickListener { onRequestMediaPermission?.invoke() }
            }
            banner.addView(label)
            banner.addView(allowBtn)
            list.addView(banner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8f)
            })
        }
        if (clips.isEmpty()) {
            scroll.visibility = View.GONE
            empty.visibility = View.VISIBLE
            empty.addView(ClipboardEmptyArt(context, theme), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(6f)
            })
            empty.addView(ui.text(if (historyEnabled) tr("Nothing Copied Yet") else tr("Clipboard History Is Off"), 19f, bold = true).apply {
                gravity = Gravity.CENTER; letterSpacing = -0.01f
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            empty.addView(ui.text(
                if (historyEnabled) tr("Copy text or images in any app and they’re here, ready to paste.") else tr("Turn it on in Keyboard Settings › Clipboard."),
                14f, theme.textSecondary
            ).apply { gravity = Gravity.CENTER; setPadding(ui.dp(36f), ui.dp(5f), ui.dp(36f), 0) },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            if (historyEnabled) {
                val tips = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
                tips.addView(tip("ic_pin", tr("Hold to pin"), ClipKind.CODE.tint))
                tips.addView(tip("ic_link", tr("Links & codes"), ClipKind.LINK.tint).apply {
                    (layoutParams as LayoutParams).marginStart = ui.dp(8f)
                })
                empty.addView(tips, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(16f) })
            }
            return
        }
        scroll.visibility = View.VISIBLE
        empty.visibility = View.GONE
        val pinned = clips.filter { it.isPinned }
        val recent = clips.filter { !it.isPinned }
        if (pinned.isNotEmpty()) section("Pinned", pinned)
        if (recent.isNotEmpty()) section("Recent", recent)
    }

    private fun tip(icon: String, label: String, tint: Int) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ui.dp(10f), ui.dp(6f), ui.dp(12f), ui.dp(6f))
        background = ui.rounded(ui.cardColor(), 14f, ui.hairline())
        addView(ImageView(context).apply {
            setImageDrawable(ui.icon(icon)); setColorFilter(tint)
            layoutParams = LayoutParams(ui.dp(14f), ui.dp(14f)).apply { marginEnd = ui.dp(6f) }
        })
        addView(ui.text(label, 13f, theme.textPrimary))
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    }

    private fun tile(kind: ClipKind, sizeDp: Float = 34f) = ImageView(context).apply {
        setImageDrawable(ui.icon(kind.icon)); setColorFilter(Color.WHITE)
        val p = ui.dp(sizeDp * 0.24f); setPadding(p, p, p, p)
        background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(kind.tint2, kind.tint)
        ).apply { cornerRadius = ui.dp(sizeDp * 0.27f).toFloat() }
        elevation = ui.dp(1f).toFloat()
        layoutParams = LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp))
    }

    private fun decodeThumbnail(path: String, targetPx: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while (opts.outWidth / sample > targetPx * 2 && opts.outHeight / sample > targetPx * 2) {
                sample *= 2
            }
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) {
            null
        }
    }

    private fun imageTile(path: String): View {
        val size = ui.dp(52f)
        val bmp = decodeThumbnail(path, size)
        if (bmp == null) return tile(ClipKind.IMAGE, 44f)
        val radius = ui.dp(10f).toFloat()
        return ImageView(context).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            clipToOutline = true
            layoutParams = LayoutParams(size, size)
        }
    }

    private fun section(title: String, clips: List<ClipboardEntry>) {
        list.addView(ui.caption(title))
        val group = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ui.rounded(ui.cardColor(), 18f, ui.hairline())
            clipToOutline = true
        }
        clips.forEachIndexed { i, clip ->
            group.addView(row(clip))
            if (i < clips.lastIndex) group.addView(ui.separator(64f))
        }
        list.addView(group, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(ui.dp(12f), 0, ui.dp(12f), ui.dp(4f))
        })
    }

    private fun row(clip: ClipboardEntry): View {
        val isImg = clip.isImage
        val kind = if (isImg) ClipKind.IMAGE else ClipKind.of(clip.text)
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(14f), ui.dp(10f), ui.dp(14f), ui.dp(10f))
            minimumHeight = ui.dp(58f)
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(ui.pressColor()), null,
                android.graphics.drawable.ColorDrawable(Color.WHITE)
            )
            if (isImg && clip.imagePath != null) {
                addView(imageTile(clip.imagePath))
            } else {
                addView(tile(kind))
            }

            val texts = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(ui.dp(14f), 0, ui.dp(8f), 0)
            }

            if (isImg && clip.imagePath != null) {
                val file = File(clip.imagePath)
                val ext = file.extension.uppercase().ifBlank { "IMG" }
                val kb = (file.length() / 1024L).coerceAtLeast(1L)
                texts.addView(ui.text("$ext Image", 15.5f, bold = true).apply { maxLines = 1 })
                texts.addView(ui.text("${kb} KB · ${tr(ago(clip.timestamp))}", 12.5f, theme.textSecondary).apply {
                    setPadding(0, ui.dp(4f), 0, 0)
                })
            } else {
                val oneLine = clip.text.take(600).trim().replace(Regex("\\s+"), " ")
                if (kind == ClipKind.LINK) {
                    val (host, path) = ClipKind.splitLink(oneLine)
                    texts.addView(ui.text(host, 15.5f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    if (path.isNotEmpty()) texts.addView(ui.text(path, 13.5f, theme.textSecondary).apply {
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; setPadding(0, ui.dp(1f), 0, 0)
                    })
                } else {
                    texts.addView(ui.text(oneLine, 15.5f).apply {
                        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                        setLineSpacing(0f, 1.1f)
                        if (kind == ClipKind.CODE) { letterSpacing = 0.12f; typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD) }
                    })
                }
                texts.addView(ui.text("${tr(kind.label)} · ${tr(ago(clip.timestamp))}", 12.5f, theme.textSecondary).apply {
                    setPadding(0, ui.dp(4f), 0, 0)
                })
            }

            addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (clip.isPinned) addView(ImageView(context).apply {
                setImageDrawable(ui.icon("ic_pin")); setColorFilter(theme.accentBlue)
                layoutParams = LayoutParams(ui.dp(15f), ui.dp(15f))
            })
            isClickable = true
            setOnClickListener {
                val entryCb = onEntrySelected
                if (entryCb != null) entryCb.invoke(clip) else onClipSelected?.invoke(clip.text)
            }
            setOnLongClickListener { showClipMenu(it, clip); true }
        }
    }

    private fun ago(ts: Long): String {
        val now = System.currentTimeMillis()
        return if (now - ts < 60_000L) tr("Just now")
        else DateUtils.getRelativeTimeSpanString(ts, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
    }

    private fun showClipMenu(anchor: View, clip: ClipboardEntry) {
        val h = helper ?: return
        val loc = IntArray(2); anchor.getLocationInWindow(loc)
        val mine = IntArray(2); getLocationInWindow(mine)
        IOSContextMenu(context, theme)
            .item(if (clip.isPinned) tr("Unpin") else tr("Pin")) { h.pinClip(clip.id, !clip.isPinned); refreshClips() }
            .item("Copy") {
                if (clip.isImage) h.copyImageToClipboard(clip) else h.copyToClipboard(clip.text, clip.htmlText)
            }
            .item("Delete") { h.deleteClip(clip.id); refreshClips() }
            .show(this, (loc[0] - mine[0]).toFloat() + ui.dp(12f), (loc[1] - mine[1]).toFloat() + anchor.height / 2f, widthDp = 190)
    }
}
