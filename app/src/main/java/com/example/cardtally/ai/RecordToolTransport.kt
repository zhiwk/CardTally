package com.example.cardtally.ai

import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.AiRequestTimeouts
import org.json.JSONArray

internal fun interface RecordToolCallHandle {
    fun cancel()
}

internal interface RecordToolTransport {
    fun configureTimeoutProvider(provider: () -> AiRequestTimeouts) = Unit

    fun send(
        config: MiniMaxConfig,
        messages: JSONArray,
        allowWrites: Boolean,
        allowRecordRows: Boolean,
        allowAggregate: Boolean,
        allowRecordOptions: Boolean,
        callback: (RecordToolClient.Result) -> Unit
    ): RecordToolCallHandle
}

internal class OkHttpRecordToolTransport : RecordToolTransport {
    private val client = RecordToolClient()

    override fun configureTimeoutProvider(provider: () -> AiRequestTimeouts) {
        client.configureTimeoutProvider(provider)
    }

    override fun send(
        config: MiniMaxConfig,
        messages: JSONArray,
        allowWrites: Boolean,
        allowRecordRows: Boolean,
        allowAggregate: Boolean,
        allowRecordOptions: Boolean,
        callback: (RecordToolClient.Result) -> Unit
    ): RecordToolCallHandle {
        val call = client.send(
            config, messages, allowWrites, allowRecordRows, allowAggregate, allowRecordOptions, callback
        )
        return RecordToolCallHandle { call.cancel() }
    }
}
