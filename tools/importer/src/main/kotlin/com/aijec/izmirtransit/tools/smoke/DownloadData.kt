package com.aijec.izmirtransit.tools.smoke

import com.aijec.izmirtransit.core.data.importer.EshotDownloader
import com.aijec.izmirtransit.core.data.importer.OtherModesDownloader
import com.aijec.izmirtransit.core.data.importer.RailFeed
import com.aijec.izmirtransit.core.data.live.RequestPacer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.time.Clock
import kotlin.time.measureTime

/**
 * Downloads every source the shipped database is built from into research/raw, the layout
 * :tools:importer:run reads: ESHOT CSVs and GTFS, the three rail GTFS feeds, the İZBAN
 * website timetable and the İzdeniz pier timetables. About six minutes, mostly the polite
 * one-request-a-second İZBAN and İzdeniz calls.
 *
 *   ./gradlew :tools:importer:downloadData
 */
fun main(): Unit = runBlocking {
    val root = File(System.getProperty("izmir.root") ?: ".").absoluteFile
    val raw = File(root, "research/raw").apply { mkdirs() }
    val client = OkHttpClient()
    val other = OtherModesDownloader(client, RequestPacer())
    val failed = ArrayList<String>()

    /**
     * One source at a time. A source that fails (the rail and İZBAN sites sometimes time out
     * from GitHub's machines) keeps the copy CI restored from an earlier week's cache: a fetch
     * only writes once the whole file has arrived, and İZBAN and ferries are built in a
     * ".part" folder and swapped in at the end. Only a source with no copy at all fails the run.
     */
    suspend fun source(name: String, present: () -> Boolean, block: suspend () -> Unit) {
        println("$name…")
        runCatching { block() }.onFailure { error ->
            if (present()) println("WARNING: $name failed (${error.message}); keeping the earlier copy")
            else { println("ERROR: $name failed (${error.message}) and there is no earlier copy"); failed += name }
        }
    }

    val time = measureTime {
        println("ESHOT CSVs and GTFS…")
        EshotDownloader(client).download(raw)
        for (feed in RailFeed.entries) {
            source("${feed.name} GTFS", { File(File(raw, "rail"), feed.fileName).length() > 0 }) {
                other.downloadRail(feed, File(raw, "rail"))
            }
        }
        source("İZBAN timetable from izban.com.tr (about four minutes)", { File(raw, "izban-web").list()?.isNotEmpty() == true }) {
            val izban = File(raw, "izban-web.part").apply { deleteRecursively() }
            other.downloadIzban(izban, Clock.systemUTC())
            File(raw, "izban-web").deleteRecursively()
            check(izban.renameTo(File(raw, "izban-web"))) { "Could not move $izban" }
        }
        source("İzdeniz pier timetables", { File(raw, "ferry").list()?.isNotEmpty() == true }) {
            val ferry = File(raw, "ferry.part").apply { deleteRecursively() }
            other.downloadFerry(ferry)
            File(raw, "ferry").deleteRecursively()
            check(ferry.renameTo(File(raw, "ferry"))) { "Could not move $ferry" }
        }
    }
    check(failed.isEmpty()) { "No data at all for: ${failed.joinToString()}" }
    println("All sources saved to $raw in $time. Build the database with ./gradlew :tools:importer:run")
}
