/**
 * 文件作用：解析 Server-Sent Events 行，供 helper 事件流与单元测试共用。
 */
package com.dshmobile.app.core.net

data class SseFrame(
    val event: String?,
    val id: String?,
    val data: String,
)

class SseParser(private val onFrame: (SseFrame) -> Unit) {
    private var event: String? = null
    private var id: String? = null
    private val data = StringBuilder()

    fun accept(line: String) {
        if (line.isEmpty()) {
            dispatch()
            return
        }
        if (line.startsWith(":")) return
        val separator = line.indexOf(':')
        val field = if (separator == -1) line else line.substring(0, separator)
        var value = if (separator == -1) "" else line.substring(separator + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> event = value
            "id" -> id = value
            "data" -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(value)
            }
            "retry" -> Unit
        }
    }

    fun finish() {
        dispatch()
    }

    private fun dispatch() {
        if (data.isNotEmpty()) {
            onFrame(SseFrame(event = event, id = id, data = data.toString()))
        }
        event = null
        id = null
        data.clear()
    }
}
