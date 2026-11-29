package com.universalruntime.sync

import com.universalruntime.core.convert.UpstreamConvert
import java.lang.reflect.Method

/**
 * Micro-benchmark for the *adapter's* overhead.
 *
 * There is no IPC in this design (the upstream host runs in-process), so the only per-call cost the
 * compatibility layer adds is one cached reflective dispatch plus the map→model conversion.
 *
 * This runs on the host JVM, which is a proxy for ART, not a substitute: the same number must be
 * measured on a device to quote device latency. `demo-app` prints those measurements on-device.
 */
object ReflectionBenchmark {

    private const val WARMUP = 50_000

    private class Target {
        fun echo(value: String): Map<String, Any?> = mapOf("value" to value, "hasNextPage" to false)
    }

    data class Row(val operation: String, val nsPerOp: Double)

    fun run(iterations: Int = 500_000): List<Row> {
        val target = Target()
        val method: Method = Target::class.java.getMethod("echo", String::class.java).apply { isAccessible = true }
        var sink = 0

        repeat(WARMUP) {
            sink += (target.echo("x").size)
            sink += (method.invoke(target, "x") as Map<*, *>).size
            sink += (Target::class.java.getMethod("echo", String::class.java).invoke(target, "x") as Map<*, *>).size
        }

        fun measure(name: String, body: () -> Int): Row {
            var acc = 0
            // A few rounds, keeping the best; keeps GC noise out of the reported number.
            var best = Double.MAX_VALUE
            repeat(3) {
                val start = System.nanoTime()
                repeat(iterations) { acc += body() }
                val elapsed = System.nanoTime() - start
                best = minOf(best, elapsed.toDouble() / iterations)
            }
            sink += acc
            return Row(name, best)
        }

        val direct = measure("direct Kotlin call (baseline)") { target.echo("x").size }
        val cached = measure("cached Method.invoke (adapter path)") { (method.invoke(target, "x") as Map<*, *>).size }
        val uncached = measure("getMethod + invoke (naive path)") {
            (Target::class.java.getMethod("echo", String::class.java).invoke(target, "x") as Map<*, *>).size
        }

        val payload = List(100) { index ->
            mapOf(
                "title" to "$index" + "p",
                "url" to "https://cdn.example/$index.m3u8",
                "quality" to "1080p",
                "headers" to mapOf(
                    "Referer" to "https://site.example/watch/$index",
                    "User-Agent" to "Mozilla/5.0",
                    "Cookie" to "a=b",
                    "Origin" to "https://site.example",
                ),
                "subtitles" to listOf(mapOf("file" to "https://cdn/s.vtt", "label" to "en")),
            )
        }
        val conversionIterations = maxOf(1, iterations / 50)
        var conversionBest = Double.MAX_VALUE
        repeat(3) {
            val start = System.nanoTime()
            repeat(conversionIterations) { sink += UpstreamConvert.videos(payload).size }
            conversionBest = minOf(conversionBest, (System.nanoTime() - start).toDouble() / conversionIterations)
        }

        if (sink == Int.MIN_VALUE) println("unreachable $sink")

        return listOf(
            direct,
            cached,
            uncached,
            Row("convert 100 upstream video maps to models", conversionBest),
        )
    }

    fun print(iterations: Int = 500_000) {
        println("Adapter overhead benchmark (JVM proxy for ART; no IPC involved)")
        println("iterations per round: $iterations")
        println()
        val rows = run(iterations)
        val baseline = rows.first().nsPerOp
        println(String.format("%-46s %12s %10s", "operation", "ns/op", "vs direct"))
        println("-".repeat(72))
        rows.forEach { row ->
            val ratio = if (baseline > 0) row.nsPerOp / baseline else 0.0
            println(String.format("%-46s %12.1f %9.2fx", row.operation, row.nsPerOp, ratio))
        }
        println()
        println("The adapter performs one cached Method.invoke per upstream call plus the model conversion;")
        println("it never serialises video payloads and never forwards media bytes.")
    }
}
