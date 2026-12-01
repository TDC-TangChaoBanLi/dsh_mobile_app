/**
 * 文件作用：应用进程入口，创建全局依赖容器并初始化通知渠道。
 */
package com.dshmobile.app

import android.app.Application

class DshApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.start()
    }
}
