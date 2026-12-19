package nl.youp.radio

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Bundle
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Checks whether an ordinary radio client can connect without notification access.
 *  No commands, content requests, account identifiers or logged listening history. */
class SessionCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val context = targetContext
        val report = StringBuilder()
        val result = runCatching {
            val query = Intent("android.media.browse.MediaBrowserService").setPackage(SPOTIFY_PACKAGE)
            val services = context.packageManager.queryIntentServices(query, 0)
                .map { it.serviceInfo }.filter { it.packageName == SPOTIFY_PACKAGE && it.exported }
            report.appendLine("Services ${services.size}, access ${context.hasMusicAccess()}")
            services.forEach { service ->
                val ready = CompletableFuture<Boolean>()
                lateinit var browser: MediaBrowser
                runOnMainSync {
                    browser = MediaBrowser(context, ComponentName(service.packageName, service.name),
                        object : MediaBrowser.ConnectionCallback() {
                            override fun onConnected() { ready.complete(true) }
                            override fun onConnectionFailed() { ready.complete(false) }
                            override fun onConnectionSuspended() { ready.complete(false) }
                        }, null)
                    browser.connect()
                }
                try {
                    if (ready.get(12, TimeUnit.SECONDS)) {
                        runOnMainSync {
                            val controller = MediaController(context, browser.sessionToken)
                            check(controller.packageName == SPOTIFY_PACKAGE)
                            report.appendLine("Browser accepted, state ${controller.playbackState?.state}")
                        }
                    } else report.appendLine("Browser refused")
                } finally {
                    runOnMainSync { browser.disconnect() }
                }
            }
        }
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$report") })
    }
}
