package com.example.cardtally.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object AgentSessionTitleHelper {
    private const val DEFAULT_TITLE_PREFIX = "新会话-"

    fun createDefaultTitle(
        timestamp: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val format = SimpleDateFormat("yyyy年MM月dd日", Locale.CHINA).apply {
            this.timeZone = timeZone
        }
        return "$DEFAULT_TITLE_PREFIX${format.format(Date(timestamp))}"
    }

    fun isDefaultTitle(title: String): Boolean = title.startsWith(DEFAULT_TITLE_PREFIX)
}
