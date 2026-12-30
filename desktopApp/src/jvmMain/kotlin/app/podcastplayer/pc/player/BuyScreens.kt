package app.podcastplayer.pc.player

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.Buy
import app.podcastplayer.core.books.Buying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Green = Color(0xFF1A6B45)
private val GreenSoft = Color(0xFFE3F4EC)

/** Looking for a book in the shops, for a right click: Amazon last. */
fun buyItems(title: String, author: String, link: String?, b: Buying?): List<ContextMenuItem> =
    Buy.links(title, author, link, b, ShopPrices.COUNTRY).filter { it.shop != "The link you saved" }.map { l -> ContextMenuItem(if (l.shop.startsWith("Author")) "Look for the author's own shop" else "Look for it on ${l.shop}") { browse(l.url) } }

/** "DRM-free" and the price, under a book you don't have. */
@Composable
fun BuyWord(b: Buying?) {
    if (b == null || !b.drmFree && b.price == null) return
    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (b.drmFree) Text("DRM-free", color = Green, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.background(GreenSoft, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
        b.price?.let { Text((if (b.apple?.price != null && it != "Free") "about $it" else it) + if (b.apple == null && b.smashwords != null) " at Smashwords" else "", color = Quiet, fontSize = 12.sp) }
    }
}

/** Where to buy a book: the shops without copy protection first, Amazon last. A click opens the shop. */
@Composable
fun WhereToBuy(shelves: Shelves, title: String, author: String, link: String?, b: Buying?, modifier: Modifier = Modifier) {
    LaunchedEffect(title, author) { withContext(Dispatchers.IO) { shelves.askShops(title, author) } }
    Column(modifier.fillMaxWidth()) {
        Text(Buy.word(b), color = if (b?.drmFree == true) Green else Quiet, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 4.dp))
        Buy.links(title, author, link, b, ShopPrices.COUNTRY).forEach { l ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { browse(l.url) }.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(l.shop, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (l.say.isNotEmpty()) Text(l.say, color = if (l.good) Green else Quiet, fontSize = 12.sp, lineHeight = 16.sp)
                }
                l.price?.let { Text(it, color = Indigo, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
            }
        }
        if (b?.apple?.price != null) Text("The price is from Apple's shop in your country. Others are mostly the same or close.", color = Quiet, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 4.dp))
    }
}
