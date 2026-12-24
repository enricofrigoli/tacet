package app.tacet.chat

import android.content.Intent
import android.view.autofill.AutofillManager
import android.view.contentcapture.ContentCaptureManager
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class MainActivityTest {

    @Test
    fun keepsPasswordManagersAndTextAnalysisAway() {
        val activity = EmulatorTests.tests.startActivitySync(
            Intent(EmulatorTests.app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            // Off for the text boxes of this app, although the phone has a password manager.
            assertFalse(activity.getSystemService(AutofillManager::class.java).isEnabled)
            assertSame(
                TextClassifier.NO_OP,
                activity.getSystemService(TextClassificationManager::class.java).textClassifier,
            )
            // A phone without this service has nothing to switch off.
            assertFalse(activity.getSystemService(ContentCaptureManager::class.java)?.isContentCaptureEnabled ?: false)
        } finally {
            activity.finish()
        }
    }
}
