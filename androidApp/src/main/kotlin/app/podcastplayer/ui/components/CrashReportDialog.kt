package app.podcastplayer.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.diagnostics.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks once after the app stopped unexpectedly whether to look at (and share) what happened. */
@Composable
fun CrashPrompt(onOpen: () -> Unit) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        show = withContext(Dispatchers.IO) { runCatching { CrashLog.hasNew(context) }.getOrDefault(false) }
    }
    if (!show) return
    fun dismiss() {
        show = false
        CrashLog.markSeen(context)
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text("PodcastPlayer closed unexpectedly") },
        text = { Text("A report of what happened was saved on this phone. You can look at it and share it to help fix the problem.") },
        confirmButton = { TextButton(onClick = { dismiss(); onOpen() }) { Text("See report") } },
        dismissButton = { TextButton(onClick = ::dismiss) { Text("Not now") } },
    )
}

/** The crash report, with Share and Clear. Also opened from Settings. */
@Composable
fun CrashReportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        text = withContext(Dispatchers.IO) { runCatching { CrashLog.report(context) }.getOrElse { "Couldn't read the report: $it" } }
        withContext(Dispatchers.IO) { runCatching { CrashLog.markSeen(context) } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Crash report") },
        text = {
            SelectionContainer(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())
            ) {
                Text(
                    text ?: "Loading…",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { runCatching { context.startActivity(CrashLog.shareIntent(context)) } }) { Text("Share") }
        },
        dismissButton = {
            TextButton(onClick = { CrashLog.clear(context); reload++ }) { Text("Clear") }
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
