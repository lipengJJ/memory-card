package com.example.memorycalendar

import java.util.concurrent.atomic.AtomicLong

/** Counts time spent in each stage across all workers, excluding dispatcher queue time. */
internal class AnalysisTiming {
    class Stage(private val label: String) {
        val nanos = AtomicLong()
        val calls = AtomicLong()

        inline fun <T> measure(block: () -> T): T {
            val start = System.nanoTime()
            try {
                return block()
            } finally {
                nanos.addAndGet(System.nanoTime() - start)
                calls.incrementAndGet()
            }
        }

        override fun toString() = "$label=${nanos.get() / 1_000_000}ms/${calls.get()}"
    }

    private val start = System.nanoTime()
    val name = Stage("name")
    val decode = Stage("decode")
    val quality = Stage("quality")
    val digest = Stage("digest")
    val ocr = Stage("ocr")
    val face = Stage("face")
    val clip = Stage("clip")

    override fun toString() = "wall=${(System.nanoTime() - start) / 1_000_000}ms " +
        "$name $decode $quality $digest $ocr $face $clip"
}
