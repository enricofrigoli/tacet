package app.tacet.chat.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.provider.listIn
import app.tacet.chat.provider.text
import app.tacet.chat.provider.texts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The parts of the app that share one licence text. `tools/licences.py` collects them. */
private class Licence(val name: String, val parts: List<String>, val text: String)

private fun Context.readLicences(): List<Licence> {
    val file = assets.open("licences.json").use { it.readBytes().decodeToString() }
    return listIn(file).orEmpty().map { Licence(it.text("name").orEmpty(), it.texts("parts"), it.text("text").orEmpty()) }
}

@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val licences by produceState(emptyList<Licence>()) { value = withContext(Dispatchers.IO) { context.readLicences() } }
    var open by remember { mutableStateOf<Licence?>(null) }
    PageFrame(stringResource(R.string.licences_title), onBack) {
        SmallNote(stringResource(R.string.licences_app))
        val row = @Composable { licence: Licence ->
            Column(Modifier.fillMaxWidth().clickable { open = licence }.padding(16.dp), Arrangement.spacedBy(2.dp)) {
                Text(
                    licence.parts.joinToString(),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
                SmallNote(licence.name)
            }
        }
        Group(title = null, Modifier.padding(top = 16.dp)) { for (licence in licences.take(1)) row { row(licence) } }
        Group(stringResource(R.string.licences_others)) { for (licence in licences.drop(1)) row { row(licence) } }
    }
    open?.let { LicenceSheet(it, onDismiss = { open = null }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LicenceSheet(licence: Licence, onDismiss: () -> Unit) {
    // A licence can be long, so only the paragraphs on the screen are laid out.
    val paragraphs = remember(licence) { licence.text.split("\n\n") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.forChat().background) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { SheetTitle(licence.name, licence.parts.joinToString()) }
            items(paragraphs) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
