package app.podcastplayer.books.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.MobileFriendly
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.Catalogue
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.ReadStatus
import coil3.compose.AsyncImage
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val PAINTS = listOf(0xFF2B5D73, 0xFF7A2E3A, 0xFF3D6B4F, 0xFF8A6A3B, 0xFF4B4687, 0xFF35424E, 0xFF75507B, 0xFF2F6F73).map(::Color)

/** The cover from the PC, else from Open Library, else the title on a colour. */
@Composable
fun Cover(store: LibraryStore, title: String, author: String, picture: String?, number: Long?, width: Dp, modifier: Modifier = Modifier) {
    val sync by store.sync.collectAsState()
    val file = remember(picture, sync.covers) { picture?.let(store::picture) }
    val from: Any? = file ?: number?.let(Catalogue::cover)
    var shown by remember(from) { mutableStateOf(false) }
    Box(modifier.size(width, width * 1.5f).clip(RoundedCornerShape(4.dp)).background(PAINTS[(title.hashCode() and 0xffff) % PAINTS.size]).clearAndSetSemantics { }) {
        if (!shown) Column(Modifier.fillMaxSize().padding(width / 10), verticalArrangement = Arrangement.SpaceBetween) {
            val size = (width.value / 7.5f).coerceIn(6f, 14f).sp
            Text(title, color = Color.White, fontSize = size, lineHeight = size * 1.15f, fontWeight = FontWeight.SemiBold, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (width >= 60.dp) Text(author, color = Color.White.copy(alpha = .8f), fontSize = size * .8f, lineHeight = size, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (from != null) AsyncImage(from, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { shown = true })
    }
}

/** "EPUB and Kindle" */
fun forms(b: LibraryBook): String = b.forms.sorted().map { it.label }.let { l -> if (l.size > 1) l.dropLast(1).joinToString(", ") + " and " + l.last() else l.firstOrNull() ?: "No copy known" }

fun day(iso: String?): String? = iso?.let { runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("d MMM yyyy")) }.getOrNull() }

/** "Read, 4 May 2025" */
fun statusLine(b: LibraryBook): String = when (b.status) {
    ReadStatus.UNREAD -> "Not read yet"
    ReadStatus.READING -> "Reading" + (day(b.startedOn)?.let { " since $it" } ?: "")
    ReadStatus.READ -> day(b.finishedOn)?.let { "Read, $it" } ?: "Read"
}

@Composable
fun Tag(text: String, tone: Tone? = null) {
    Text(
        text, Modifier.clip(RoundedCornerShape(8.dp)).background(tone?.back ?: MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 7.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelMedium, color = tone?.text ?: MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** One book in a list. */
@Composable
fun BookLine(store: LibraryStore, b: LibraryBook, picture: String?, modifier: Modifier = Modifier, picked: Boolean = false, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(store, b.title, b.author, picture, b.cover, 46.dp)
        Column(Modifier.weight(1f)) {
            Text(b.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(b.author.ifBlank { "Unknown author" }, b.seriesLabel).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(forms(b), if (b.status == ReadStatus.UNREAD) null else statusLine(b), if (b.stars > 0) "★".repeat(b.stars) else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        PhoneMark(store, b)
    }
}

/** Beside a book that's on the phone, or on its way. */
@Composable
private fun RowScope.PhoneMark(store: LibraryStore, b: LibraryBook) {
    val have by store.books.have.collectAsState()
    val coming by store.books.coming.collectAsState()
    val c = b.ebooks.firstNotNullOfOrNull { coming[it.id] }
    val modifier = Modifier.align(Alignment.CenterVertically).size(20.dp)
    when {
        b.ebooks.any { it.id in have } -> Icon(Icons.Outlined.MobileFriendly, "On the phone", modifier, tint = MaterialTheme.colorScheme.primary)
        c == null -> {}
        c.waits != null -> Icon(Icons.Outlined.Schedule, "Waiting to come from the PC", modifier, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> CircularProgressIndicator({ c.fraction }, modifier, strokeWidth = 2.5.dp)
    }
}

@Composable
fun SearchField(text: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val keys = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        text, onChange, modifier.fillMaxWidth(), placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, shape = RoundedCornerShape(14.dp),
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = { if (text.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Outlined.Clear, "Clear") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keys?.hide() }),
    )
}

@Composable
fun MainButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) = Button(onClick, enabled = enabled, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { Inside(text, icon) }

@Composable
fun SoftButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    FilledTonalButton(onClick, enabled = enabled, contentPadding = ButtonDefaults.ButtonWithIconContentPadding, colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.primary)) { Inside(text, icon) }

@Composable
private fun RowScope.Inside(text: String, icon: ImageVector?) {
    if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp)) }
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** One of a few, side by side. */
@Composable
fun <T> Choice(options: List<Pair<T, String>>, picked: T?, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
        for ((value, label) in options) {
            val on = value == picked
            Box(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) { onPick(value) }, contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        }
    }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(top = 18.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

/** The forms you can say you have. The others follow from the files on the PC. */
val OWN_FORMS = listOf(BookForm.PAPER, BookForm.KINDLE)
