package com.logan.flowbusapp

import android.app.Application
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        // API 21、22 只支持白色状态栏图标，整页沿用深色主题以保留对比度。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        }
    }

}
