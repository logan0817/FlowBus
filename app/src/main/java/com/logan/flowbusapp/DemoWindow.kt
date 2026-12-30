package com.logan.flowbusapp

import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding

/** 让窗口和标题栏共用底色。仅在根节点避让系统栏，子页面不重复叠加安全距离。 */
internal fun AppCompatActivity.showDemo(root: View, @StringRes screenTitle: Int? = null) {
    val light = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK !=
        Configuration.UI_MODE_NIGHT_YES
    val transparent = if (light) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        else SystemBarStyle.dark(Color.TRANSPARENT)
    // 旧系统的导航键只能显示白色。手势导航和支持深色按键的系统可直接使用页面底色。
    val navigation = if (light && Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
        SystemBarStyle.dark(Color.rgb(28, 39, 49)) else transparent
    enableEdgeToEdge(statusBarStyle = transparent, navigationBarStyle = navigation)
    setContentView(root)
    // 在系统栏和挖孔之间居中，窗口背景保留全宽。
    val maxWidth = ((if (screenTitle == null) 1080 else 680) * resources.displayMetrics.density).toInt()
    root.addOnLayoutChangeListener { view, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) ViewCompat.requestApplyInsets(view)
    }
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        val safe = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime()
        )
        val margin = (view.width - safe.left - safe.right - maxWidth).coerceAtLeast(0) / 2
        view.updatePadding(left = safe.left + margin, top = safe.top, right = safe.right + margin, bottom = safe.bottom)
        insets
    }
    root.doOnAttach {
        val controller = WindowCompat.getInsetsController(window, it)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
    }
    if (screenTitle != null) {
        root.findViewById<Toolbar>(R.id.toolbar).apply {
            setTitle(screenTitle)
            setNavigationIcon(R.drawable.ic_back)
            setNavigationContentDescription(R.string.demo_back)
            setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
    }
}
