package app.podcastplayer.books.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.books.Buy
import app.podcastplayer.core.books.Buying
import java.util.Locale

/** Where to buy a book: the shops without copy protection first, Amazon last. The PC looks up what they ask for it. */
@Composable
fun Shops(title: String, author: String, link: String?, b: Buying?) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        if (b != null) Text(Buy.word(b), style = MaterialTheme.typography.bodySmall, color = if (b.drmFree) goodTone.text else muted)
        for (l in Buy.links(title, author, link, b, Locale.getDefault().country.ifBlank { "US" })) Row(
            Modifier.fillMaxWidth().clickable { openLink(context, l.url) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(l.shop, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                if (l.say.isNotEmpty()) Text(l.say, style = MaterialTheme.typography.bodySmall, color = if (l.good) goodTone.text else muted)
            }
            l.price?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
        }
        if (b?.apple?.price != null) Text("The price is from Apple's shop in your country. Others are mostly the same or close.", style = MaterialTheme.typography.bodySmall, color = muted)
    }
}
