/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import android.util.Log
import ch.qos.logback.classic.AsyncAppender
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.Appender
import org.slf4j.Logger.ROOT_LOGGER_NAME
import org.slf4j.LoggerFactory

/**
 * 正式包的日志配置: 根级别降到 INFO, 文件与 logcat 两个 appender 改为异步排队写出.
 *
 * 上游配置的根级别是 TRACE, 且两个 appender 都同步写 (RollingFileAppender + LogcatAppender), 每条日志
 * 都在调用线程上做一次磁盘/日志驱动 IO. 电视盒子这类低端设备上, UI 线程打日志时会直接卡住一帧.
 * 异步化之后调用线程只入队, 日志照旧落到 `app.log` 供排障 (队列满时丢弃而不是阻塞, 见 [AsyncAppender.setNeverBlock]).
 *
 * debug 构建不经过这里, 保持上游原样.
 */
object ReleaseLoggingOverrides {

    /**
     * 按 4K 条事件估算容量: INFO 级别下正常使用不会写满, 队列只在异常刷屏时丢弃旧事件.
     */
    private const val QUEUE_SIZE = 4096

    fun configure(logsDir: String, debug: Boolean) {
        AndroidLoggingConfigurator.configure(logsDir)
        if (debug) return
        kotlin.runCatching {
            applyReleaseProfile()
        }.onFailure {
            Log.e("ReleaseLoggingOverrides", "Failed to apply release logging profile", it)
        }
    }

    private fun applyReleaseProfile() {
        val loggerContext = LoggerFactory.getILoggerFactory() as LoggerContext
        val root = loggerContext.getLogger(ROOT_LOGGER_NAME)
        val appenders = root.iteratorForAppenders().asSequence().toList()
        appenders.forEach { root.detachAppender(it) }
        appenders.forEach { root.addAppender(asyncOf(loggerContext, it)) }
        root.level = Level.INFO
    }

    private fun asyncOf(
        loggerContext: LoggerContext,
        delegate: Appender<ILoggingEvent>,
    ): AsyncAppender = AsyncAppender().apply {
        name = "async-${delegate.name}"
        setContext(loggerContext)
        setQueueSize(QUEUE_SIZE)
        // 0 = 不按剩余容量提前丢弃, 只在队列真的满了才丢, 尽量保住日志
        setDiscardingThreshold(0)
        // 绝不阻塞业务线程: 宁可丢日志也不让 UI 卡在写盘上
        setNeverBlock(true)
        addAppender(delegate)
        start()
    }
}
