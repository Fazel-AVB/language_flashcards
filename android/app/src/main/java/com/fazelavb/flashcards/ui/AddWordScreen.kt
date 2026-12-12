package com.fazelavb.flashcards.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fazelavb.flashcards.core.WordFields
import com.fazelavb.flashcards.core.isRtl

/*
 * Add a word: look it up on kaikki.org (AppViewModel.lookupWord), check the fields,
 * pick a topic, add it as a new row of the workbook. The phone's counterpart of the
 * web page's Add words tab (app.js renderAdd). "Open in dictionary app" hands the
 * word to a dictionary installed on the phone, to read there; Android gives apps no
 * way to read another app's dictionary data, so nothing comes back from it.
 */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddWordScreen(
    state: UiState,
    onEdit: ((AddState) -> AddState) -> Unit,
    onLookup: () -> Unit,
    onPick: (Int) -> Unit,
    onAdd: () -> Unit,
    onNoDictionaryApp: () -> Unit,
    onOnline: (allowed: Boolean, thenLookUp: Boolean) -> Unit,
    onDismissOnline: () -> Unit,
) {
    val a = state.add
    val pair = state.overview?.languages
    val context = LocalContext.current
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section {
            OutlinedTextField(
                value = a.query, onValueChange = { q -> onEdit { it.copy(query = q) } }, singleLine = true,
                label = { Text(if (pair != null) "A ${pair.term} word or phrase" else "Word") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onLookup() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Gap, verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onLookup, enabled = a.query.isNotBlank() && !a.looking) { Text("Look up") }
                OutlinedButton(onClick = { if (!openInDictionaryApp(context, a.query.trim())) onNoDictionaryApp() },
                    enabled = a.query.isNotBlank()) { Text("Open in dictionary app") }
                if (a.looking) CircularProgressIndicator(Modifier.padding(start = 4.dp).padding(2.dp))
            }
            if (a.online != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Look up online")
                    Muted("Sends only the typed word to kaikki.org (Wiktionary).")
                }
                Switch(checked = a.online, onCheckedChange = { onOnline(it, false) })
            }
        }

        if (a.looked) {
            if (a.existsIn.isNotEmpty()) Message(MsgKind.WARN) { Text("Already in ${a.existsIn.joinToString(", ")}.") }
            a.note?.let { Message(MsgKind.INFO) { Text(it) } }
            if (a.suggestions.size > 1) {
                Label("Entries")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    a.suggestions.forEachIndexed { i, s ->
                        val article = if (s.wordType == "Noun" && s.article.isNotEmpty() && s.article != "—") "${s.article} " else ""
                        FilterChip(selected = i == a.picked, onClick = { onPick(i) },
                            label = { Text("$article${s.term} · ${s.wordType}", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
            val meanings = a.suggestions.getOrNull(a.picked)?.meanings.orEmpty()
            if (meanings.size > 1) {
                Label("Other meanings (tap to use)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meanings.forEach { m ->
                        FilterChip(selected = m == a.fields.meaning, onClick = { onEdit { it.copy(fields = it.fields.copy(meaning = m)) } },
                            label = { Text(m, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
            Section { WordForm(a, state, onEdit, onAdd) }
        }
    }

    if (a.askOnline) AlertDialog(
        onDismissRequest = onDismissOnline,
        title = { Text("Look up words online?") },
        text = {
            Text("To fill in the fields, the app sends the word you typed to kaikki.org, a free dictionary " +
                "built from Wiktionary. Nothing else is sent: not your workbook, not your progress. " +
                "You can change this later with the switch on this screen.")
        },
        confirmButton = { TextButton(onClick = { onOnline(true, true) }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { onOnline(false, true) }) { Text("Don't allow") } },
    )
}

@Composable
private fun WordForm(a: AddState, state: UiState, onEdit: ((AddState) -> AddState) -> Unit, onAdd: () -> Unit) {
    val pair = state.overview?.languages
    val nativeRtl = isRtl(pair?.native)
    fun set(change: (WordFields) -> WordFields) = onEdit { it.copy(fields = change(it.fields)) }
    val f = a.fields
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Word", f.term) { v -> set { it.copy(term = v) } }
        Field("Meaning", f.meaning, rtl = nativeRtl) { v -> set { it.copy(meaning = v) } }
        Field("Word type", f.wordType) { v -> set { it.copy(wordType = v) } }
        Field("Article / auxiliary", f.article) { v -> set { it.copy(article = v) } }
        Field("Forms", f.forms) { v -> set { it.copy(forms = v) } }
        Field("Pronunciation", f.pronunciation) { v -> set { it.copy(pronunciation = v) } }
        Field("Example", f.example) { v -> set { it.copy(example = v) } }
        Field("Example translation", f.exampleNative, rtl = nativeRtl) { v -> set { it.copy(exampleNative = v) } }
        Field("Synonyms", f.synonyms) { v -> set { it.copy(synonyms = v) } }
        Field("Notes", f.notes) { v -> set { it.copy(notes = v) } }
        val topics = state.overview?.topics?.map { it.topic }.orEmpty()
        Dropdown("Topic", topics, a.topic ?: "", onPick = { t -> onEdit { it.copy(topic = t) } },
            label = { it.ifEmpty { "Pick a topic…" } })
        Muted("Only the word and its meaning are required; a word with gaps gets “to complete” in Notes.")
        // Close the keyboard first: the "Added …" snackbar appears at the bottom, behind an open keyboard.
        val keyboard = LocalSoftwareKeyboardController.current
        Button(onClick = { keyboard?.hide(); onAdd() }, enabled = !a.saving, modifier = Modifier.padding(top = 6.dp)) {
            Text(if (a.saving) "Adding…" else "Add to workbook")
        }
    }
}

@Composable
private fun Field(label: String, value: String, rtl: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) },
        textStyle = MaterialTheme.typography.bodyLarge.dir(rtl),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Show [word] in a dictionary app. "Process text" is what dictionary apps register for
 * text selected in other apps (GoldenDict, Google Translate, ...); a chooser lets you
 * pick one each time. Returns false if no app on the phone takes it.
 */
private fun openInDictionaryApp(context: Context, word: String): Boolean {
    val intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
        .putExtra(Intent.EXTRA_PROCESS_TEXT, word)
        .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
    return runCatching {
        context.startActivity(Intent.createChooser(intent, "Look up “$word” in").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
