package com.torrentviewer.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.torrentviewer.core.FusionBadge
import com.torrentviewer.core.FusionPack
import com.torrentviewer.core.FusionStore
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Type
import com.torrentviewer.core.Watch
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

/**
 * One Fusion badge's picture, drawn at a fixed [height] with its width following the image's own shape (the pre-styled
 * pill carries its own colours, so no tint or plate is added). A picture that fails to load simply shows nothing,
 * rather than a broken box — a source row is never worse off for a dead badge URL.
 */
@Composable
private fun FusionBadgeImage(badge: FusionBadge, height: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    AsyncImage(
        model = remember(badge.imageUrl) { ImageRequest.Builder(context).data(badge.imageUrl).crossfade(true).build() },
        contentDescription = badge.name,
        contentScale = ContentScale.Fit,
        modifier = modifier.height(height),
    )
}

/**
 * The matched Fusion badges on a source row, wrapping onto a second line when many — shown in place of the built-in
 * quality chips when a badge pack is active (Settings → Appearance → Fusion badge URLs).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FusionBadgeRow(badges: List<FusionBadge>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        badges.forEach { FusionBadgeImage(it, 18.dp) }
    }
}

/**
 * The tappable summary in Settings that opens the import sheet: an icon, how many URLs and active badges are set, and
 * a chevron. Sits under the "Community quality badges" toggle; the title above it is the settings section's.
 */
@Composable
fun FusionManageButton(onOpen: () -> Unit) {
    val packs by FusionStore.packs.collectAsState()
    val active = packs.filter { it.enabled }.sumOf { it.activeBadges }
    val summary = if (packs.isEmpty()) "No badge URLs yet — tap to import" else "${packs.size}/${FusionStore.MAX} URLs · $active active badges"
    Tap(onOpen, Modifier.fillMaxWidth(), shape = RoundedCornerShape(9.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).frosted(RoundedCornerShape(9.dp)).padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Lc(L.drawable.lucide_ic_image, tint = Ink.muted, size = 20.dp)
            Text(summary, Modifier.weight(1f).padding(start = 12.dp), style = Type.body.copy(fontWeight = FontWeight.SemiBold))
            Lc(L.drawable.lucide_ic_chevron_right, tint = Ink.faint, size = 22.dp)
        }
    }
}

/**
 * The import sheet (WatchHub-styled, the same frosted bottom sheet as everywhere): paste a badge pack's JSON URL and
 * import it, up to [FusionStore.MAX]; each imported pack shows its state, a Preview of its pictures, an on/off switch
 * and a remove. Replaces the built-in quality chips on source rows while at least one pack is on.
 */
@Composable
fun FusionBadgesSheet(watch: Watch, onDismiss: () -> Unit) {
    val packs by FusionStore.packs.collectAsState()
    var url by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<FusionPack?>(null) }
    val scope = rememberCoroutineScope()

    fun doImport() {
        if (busy) return
        if (url.isBlank()) return run { watch.notes.tryEmit("Paste a badge pack URL first") }
        busy = true
        scope.launch {
            runCatching { FusionStore.import(url) }
                .onSuccess { url = ""; watch.notes.tryEmit("Imported ${it.name ?: "badge pack"} — ${it.activeBadges} badges") }
                .onFailure { watch.notes.tryEmit(it.message ?: "Couldn't import that pack") }
            busy = false
        }
    }

    BottomSheet("Fusion badge URLs", onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = CARD).padding(bottom = 10.dp)) {
            Text(
                "Import up to ${FusionStore.MAX} Fusion-style badge packs (JSON). Their pictures replace the quality chips on " +
                    "source rows. A pack is pictures and rules from whoever made it; only import URLs you trust.",
                Modifier.padding(bottom = 14.dp), style = Type.meta.copy(color = Ink.faint),
            )
            Field(url, { url = it.trim() }, "https://…/badges.json", Modifier.fillMaxWidth(), onSubmit = ::doImport, leading = L.drawable.lucide_ic_link, height = 48.dp)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${packs.size}/${FusionStore.MAX} imported", style = Type.meta.copy(color = Ink.faint))
                Tap(::doImport, shape = RoundedCornerShape(6.dp)) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(L.drawable.lucide_ic_plus, tint = Ink.accent, size = 22.dp)
                        Spacer(Modifier.width(3.dp))
                        Text(if (busy) "Importing…" else "Import", style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
            if (packs.isEmpty()) EmptyNote("No badge packs yet. Paste a URL above to import one.", Modifier.padding(top = 18.dp))
            else packs.forEach { p -> FusionPackCard(p, onPreview = { preview = p }, watch = watch) }
        }
    }
    preview?.let { FusionPreviewSheet(it) { preview = null } }
}

/** One imported pack in the sheet: its URL, its "Active · N badges · M groups" line, and Preview / remove / on-off. */
@Composable
private fun FusionPackCard(pack: FusionPack, onPreview: () -> Unit, watch: Watch) {
    Column(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).frosted(RoundedCornerShape(9.dp)).padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Text(pack.name ?: "Badge pack", style = Type.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(pack.url, Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            "${if (pack.enabled) "Active" else "Off"}  ·  ${pack.activeBadges} badges  ·  ${pack.groupCount} groups",
            Modifier.padding(top = 4.dp), style = Type.meta.copy(color = Ink.muted, fontSize = 12.sp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tap(onPreview, shape = RoundedCornerShape(15.dp)) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(L.drawable.lucide_ic_eye, tint = Ink.text, size = 18.dp)
                        Text("  Preview", style = Type.label.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
                Spacer(Modifier.width(6.dp))
                Tap({ FusionStore.remove(pack.url); watch.notes.tryEmit("Removed badge pack") }, shape = CircleShape) {
                    Lc(L.drawable.lucide_ic_trash_2, Modifier.padding(6.dp), tint = Ink.danger, size = 18.dp)
                }
            }
            Toggle(pack.enabled, { on ->
                if (on) {
                    val cur = com.torrentviewer.core.SettingsStore.value.value
                    if (cur.badgesPlain) com.torrentviewer.core.SettingsStore.save(cur.copy(badgesPlain = false))
                }
                FusionStore.setEnabled(pack.url, on)
            })
        }
    }
}

/** A preview of a pack's pictures, grouped as the pack groups them, so you can see a style before leaving it on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FusionPreviewSheet(pack: FusionPack, onDismiss: () -> Unit) {
    BottomSheet(pack.name ?: "Badge preview", onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = CARD).padding(bottom = 14.dp)) {
            var shown = false
            pack.groups.forEach { g ->
                // Cap each group so a 260-badge pack doesn't compose hundreds of pictures at once and stutter.
                val badges = pack.badges.filter { it.groupId == g.id && it.enabled }.take(40)
                if (badges.isNotEmpty()) {
                    shown = true
                    Text(g.name, Modifier.padding(top = 14.dp, bottom = 8.dp), style = Type.overline.copy(color = Ink.faint))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        badges.forEach { FusionBadgeImage(it, 26.dp) }
                    }
                }
            }
            if (!shown) EmptyNote("This pack has no enabled badges to preview.", Modifier.padding(top = 16.dp))
        }
    }
}
