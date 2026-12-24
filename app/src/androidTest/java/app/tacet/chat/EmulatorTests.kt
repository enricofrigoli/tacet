package app.tacet.chat

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import app.tacet.chat.document.DocumentReaderTest
import app.tacet.chat.history.ChatDatabaseTest
import app.tacet.chat.picture.PictureReaderTest
import app.tacet.chat.ui.PdfPrinterTest
import org.junit.runner.JUnitCore

/**
 * Runs the tests that need Android, without another library.
 *
 * Use an emulator and never the user's phone. The README has the commands.
 */
class EmulatorTests : Instrumentation() {

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        app = targetContext
        tests = this
        start()
    }

    override fun onStart() {
        val result = JUnitCore.runClasses(
            ChatDatabaseTest::class.java, PictureReaderTest::class.java, DocumentReaderTest::class.java, IncomingTest::class.java,
            MainActivityTest::class.java, PdfPrinterTest::class.java, TinfoilServerTest::class.java,
        )
        val report = buildString {
            append("\n${result.runCount} tests, ${result.failureCount} failed\n")
            result.failures.forEach { append("\nFAILED ${it.testHeader}\n${it.trace.take(2_000)}\n") }
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString(REPORT_KEY_STREAMRESULT, report) })
    }

    companion object {
        /** The app under test. */
        lateinit var app: Context
            private set

        lateinit var tests: Instrumentation
            private set
    }
}
