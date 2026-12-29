package app.podcastplayer.pc.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The top of a page, the same on all of them: its name, the search box next to it, and what the
 * page can do at the right. The box takes what's left when there's little room.
 */
@Composable
internal fun PageTop(
    title: String, query: String, onQuery: (String) -> Unit, hint: String, widest: Dp = 420.dp, onSearch: (() -> Unit)? = null, search: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.padding(end = 8.dp))
    Box(Modifier.weight(1f)) {
        if (search) OutlinedTextField(
            query, onQuery, singleLine = true, modifier = Modifier.widthIn(max = widest).fillMaxWidth().typing(),
            placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = if (query.isEmpty()) null else { { Text("✕", color = Quiet, modifier = Modifier.clickable { onQuery("") }.padding(8.dp)) } },
            keyboardOptions = if (onSearch == null) KeyboardOptions.Default else KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
        )
    }
    actions()
}
