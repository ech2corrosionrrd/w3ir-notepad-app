package com.w3ir.notepad.util

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp

object ThemeHelper {

    fun applyTheme(activity: Activity, theme: AppTheme) {
        val styleRes = when (theme.resolve(activity)) {
            AppTheme.LCD -> R.style.Theme_W3ir_Lcd
            AppTheme.AMOLED -> R.style.Theme_W3ir_Amoled
            else -> R.style.Theme_W3ir_Classic
        }
        activity.setTheme(styleRes)
        applyFontToTheme(activity, (activity.application as W3irApp).prefs.font)
    }

    /**
     * Lays the chosen font over the activity theme, so dialogs and menus built later use it too.
     * Theme.applyStyle changes the theme in place: call again when the font changes at runtime.
     */
    fun applyFontToTheme(activity: Activity, font: AppFont) {
        val overlay = when (font) {
            AppFont.PIXEL -> R.style.FontOverlay_W3ir_Pixel
            AppFont.MONOSPACE -> R.style.FontOverlay_W3ir_Monospace
            AppFont.SYSTEM -> R.style.FontOverlay_W3ir_System
        }
        activity.theme.applyStyle(overlay, true)
    }

    /**
     * Draws the app edge-to-edge (mandatory when targeting Android 15+) without hiding UI:
     * the first child of [root] (the header bar) grows under the status bar in its own color,
     * and the root is padded for navigation bars, display cutouts and the keyboard.
     */
    @Suppress("DEPRECATION")
    fun applyEdgeToEdge(activity: Activity, root: View, header: View? = (root as? ViewGroup)?.getChildAt(0)) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        // Draw into the camera-cutout area too (insets below keep content clear of it).
        // Without this MIUI/HyperOS letterboxes the status-bar strip in black for "unknown" apps.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val headerBaseHeight = header?.layoutParams?.height ?: 0
        val headerBasePaddingTop = header?.paddingTop ?: 0

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(left = bars.left, right = bars.right, bottom = maxOf(bars.bottom, ime.bottom))
            if (header != null) {
                header.updatePadding(top = headerBasePaddingTop + bars.top)
                if (headerBaseHeight > 0) header.updateLayoutParams { height = headerBaseHeight + bars.top }
            } else {
                v.updatePadding(top = bars.top)
            }
            WindowInsetsCompat.CONSUMED
        }

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = isLight(resolveColor(activity, R.attr.w3irHeaderBg))
        controller.isAppearanceLightNavigationBars = isLight(resolveColor(activity, R.attr.w3irBg))
    }

    private fun isLight(color: Int): Boolean = ColorUtils.calculateLuminance(color) > 0.5

    fun resolveColor(context: Context, @AttrRes attrRes: Int): Int {
        val tv = TypedValue()
        context.theme.resolveAttribute(attrRes, tv, true)
        return tv.data
    }

    fun resolveLabelColor(context: Context, colorLabel: Int): Int {
        val res = when (colorLabel) {
            1 -> R.color.label_blue
            2 -> R.color.label_green
            3 -> R.color.label_amber
            4 -> R.color.label_red
            5 -> R.color.label_purple
            else -> R.color.label_none
        }
        return ContextCompat.getColor(context, res)
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    private var pixelTypeface: Typeface? = null

    fun typefaceFor(context: Context, font: AppFont): Typeface = when (font) {
        AppFont.PIXEL -> pixelTypeface
            ?: (runCatching { ResourcesCompat.getFont(context, R.font.w3ir_pixel) }.getOrNull() ?: Typeface.MONOSPACE)
                .also { pixelTypeface = it }
        AppFont.MONOSPACE -> Typeface.MONOSPACE
        AppFont.SYSTEM -> Typeface.SANS_SERIF
    }

    fun applyFontToViewTree(root: View, font: AppFont) {
        val typeface = typefaceFor(root.context, font)
        val letterSpacing = if (font == AppFont.PIXEL) 0.03f else 0f
        applyRecursive(root, typeface, letterSpacing)
    }

    private fun applyRecursive(view: View, typeface: Typeface, letterSpacing: Float) {
        if (view is TextView) {
            val style = view.typeface?.style ?: Typeface.NORMAL
            view.setTypeface(typeface, style)
            view.letterSpacing = letterSpacing
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyRecursive(view.getChildAt(i), typeface, letterSpacing)
            }
        }
    }
}
