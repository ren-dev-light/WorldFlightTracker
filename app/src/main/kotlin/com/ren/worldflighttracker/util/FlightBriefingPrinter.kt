package com.ren.worldflighttracker.util

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.ren.worldflighttracker.domain.model.UiLanguage
import com.ren.worldflighttracker.ui.FlightTrackerUiState
import java.io.FileOutputStream
import java.util.Locale

object FlightBriefingPrinter {

    fun printFlightBriefing(activityContext: Context, state: FlightTrackerUiState) {
        require(activityContext is Activity) {
            "PrintManager requires an Activity Context"
        }
        val printManager = activityContext.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val rawCallsign = state.selectedFlight?.displayCallsign ?: "WorldRadar"
        val safeCallsign = rawCallsign.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "WorldRadar" }
        val jobName = "WorldFlightTracker_Briefing_$safeCallsign"

        printManager.print(
            jobName,
            object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes,
                    cancellationSignal: CancellationSignal?,
                    callback: LayoutResultCallback,
                    extras: Bundle?
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onLayoutCancelled()
                        return
                    }
                    val info = PrintDocumentInfo.Builder("$jobName.pdf")
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(1)
                        .build()
                    callback.onLayoutFinished(info, oldAttributes != newAttributes)
                }

                override fun onWrite(
                    pages: Array<out PageRange>?,
                    destination: ParcelFileDescriptor,
                    cancellationSignal: CancellationSignal?,
                    callback: WriteResultCallback
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onWriteCancelled()
                        return
                    }
                    val pdf = PdfDocument()
                    try {
                        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
                        val page = pdf.startPage(pageInfo)
                        drawBriefingPage(page.canvas, state)
                        pdf.finishPage(page)

                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
                            return
                        }

                        FileOutputStream(destination.fileDescriptor).use { out ->
                            pdf.writeTo(out)
                        }
                        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    } catch (e: Exception) {
                        callback.onWriteFailed(e.message)
                    } finally {
                        pdf.close()
                    }
                }
            },
            null
        )
    }

    private fun drawWrappedLine(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxWidthPx: Float,
        lineStepPx: Float,
        maxBottomY: Float,
        paint: Paint
    ): Float {
        if (text.isBlank()) return startY
        var y = startY
        var idx = 0
        while (idx < text.length && y <= maxBottomY) {
            val count = paint.breakText(text, idx, text.length, true, maxWidthPx, null)
            if (count <= 0) break
            canvas.drawText(text.substring(idx, idx + count), x, y, paint)
            y += lineStepPx
            idx += count
        }
        return y
    }

    private fun drawBriefingPage(canvas: Canvas, state: FlightTrackerUiState) {
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 18f
            isFakeBoldText = true
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(51, 65, 85)
            textSize = 11.5f
        }

        val maxLineWidth = 515f
        val maxBottomY = 790f
        var y = 48f
        canvas.drawText("WorldFlightTracker — Flight & ATC Briefing", 40f, y, titlePaint)
        y += 28f

        val flight = state.selectedFlight
        if (flight != null) {
            y = drawWrappedLine(
                canvas,
                "Callsign: ${flight.displayCallsign} | ICAO24: ${flight.icao24} | Aircraft: ${flight.aircraftType ?: "N/A"} (${flight.registration ?: "N/A"})",
                40f, y, maxLineWidth, 16f, maxBottomY, bodyPaint
            ) + 4f
            val latStr = String.format(Locale.US, "%.4f", flight.latitude)
            val lonStr = String.format(Locale.US, "%.4f", flight.longitude)
            y = drawWrappedLine(
                canvas,
                "Position: $latStr, $lonStr | Alt: ${flight.altitudeFeet} ft | GS: ${flight.groundSpeedKnots} kt | HDG: ${flight.headingDeg.toInt()}°",
                40f, y, maxLineWidth, 16f, maxBottomY, bodyPaint
            ) + 4f
            state.facilityContext?.let { fac ->
                y = drawWrappedLine(
                    canvas,
                    "ATC Sector: ${fac.facilityName} (${fac.frequencyMhz} MHz) — Nearest Hub: ${fac.airport.icao}",
                    40f, y, maxLineWidth, 16f, maxBottomY, bodyPaint
                ) + 8f
            }
            for (tx in state.atcTransmissions) {
                if (y > maxBottomY) break
                y = drawWrappedLine(
                    canvas,
                    "[${tx.speakerRole.name}] ${tx.stationOrCallsign}: ${tx.englishText}",
                    40f, y, maxLineWidth, 15f, maxBottomY, bodyPaint
                )
                if (state.uiLanguage == UiLanguage.JA && y <= maxBottomY) {
                    y = drawWrappedLine(
                        canvas,
                        "   ${tx.japaneseTranslation}",
                        40f, y, maxLineWidth, 15f, maxBottomY, bodyPaint
                    ) + 6f
                } else {
                    y += 6f
                }
            }
        } else {
            canvas.drawText("Active Global Aircraft Tracked: ${state.allFlights.size}", 40f, y, bodyPaint)
            y += 24f
        }

        if (state.liveAtcTranscripts.isNotEmpty() && y <= maxBottomY - 24f) {
            y += 8f
            y = drawWrappedLine(
                canvas,
                "LiveATC Real-Time AI Transcripts:",
                40f, y, maxLineWidth, 16f, maxBottomY, bodyPaint
            ) + 4f
            for (entry in state.liveAtcTranscripts.take(10)) {
                if (y > maxBottomY) break
                val badge = entry.matchedCallsign?.let { " [$it]" }.orEmpty()
                y = drawWrappedLine(
                    canvas,
                    "${entry.timestampLabel} [${entry.speakerRole.name}]$badge: ${entry.englishText}",
                    40f, y, maxLineWidth, 15f, maxBottomY, bodyPaint
                )
                if (entry.translatedText != entry.englishText && y <= maxBottomY) {
                    y = drawWrappedLine(
                        canvas,
                        "   ${entry.translatedText}",
                        40f, y, maxLineWidth, 15f, maxBottomY, bodyPaint
                    ) + 4f
                }
            }
        }
    }
}
