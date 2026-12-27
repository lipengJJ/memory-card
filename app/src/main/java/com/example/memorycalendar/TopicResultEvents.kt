package com.example.memorycalendar

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

/** UI hints only: durable results live in SQLite. A stopped screen must never block analysis. */
internal fun <T> topicResultEvents() = MutableSharedFlow<T>(
    extraBufferCapacity = 64,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
)
