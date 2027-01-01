@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.torrentviewer.mobile

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.toggleable
import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.keyframes
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.takeOrElse
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.Ink
import com.torrentviewer.core.accentGlow
import com.torrentviewer.core.glow
import com.torrentviewer.core.grain
import com.torrentviewer.core.posterGradient
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Motion
import com.torrentviewer.core.ImdbMark
import com.torrentviewer.core.ProgressLine
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import com.torrentviewer.core.Spinner
import com.torrentviewer.core.Title
import com.torrentviewer.core.Type
import com.composables.icons.lucide.R as L

// The TV's look (Ink, Type, artwork, title marks — all from :core) on touch: what the
// remote's focus ring did is a press that dips the control a little instead.

/** Whether the phone is held upright, where margins and padding are tighter. Kept by [App] (and MainActivity at start). */
object Room {
    var tight by mutableStateOf(false)
}

/** Side margin of every page: 6 dp on an upright phone, where width is scarce; 10 dp otherwise. */
val EDGE: Dp get() = if (Room.tight) 6.dp else 10.dp

/** Padding inside cards, panels and dialogs: 12 dp on an upright phone, 16 dp otherwise. */
val CARD: Dp get() = if (Room.tight) 12.dp else 16.dp

/** Landscape, or a tablet held either way: the TV's side-by-side layouts fit. */
@Composable
fun isWide(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

/**
 * Anything tappable: dips while pressed, no ripple. [propagateMinConstraints] so a
 * caller's fillMaxWidth reaches the content and a bare one wraps it.
 */
@Composable
fun Tap(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(5.dp),
    onLongClick: (() -> Unit)? = null,
    /** What a hold does, in words, for TalkBack ("Options"): read out with "double-tap and hold to…". */
    longClickLabel: String? = null,
    content: @Composable BoxScope.(pressed: Boolean) -> Unit,
) {
    val view = androidx.compose.ui.platform.LocalView.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.96f else 1f, tween(120), label = "press")
    Box(
        modifier
            .graphicsLayer {
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .combinedClickable(
                source,
                indication = null,
                onLongClickLabel = longClickLabel,
                // Compose's combinedClickable already fires the system LONG_PRESS haptic once.
                onLongClick = onLongClick,
                onClick = {
                    view.performHapticFeedback(
                        android.view.HapticFeedbackConstants.KEYBOARD_TAP,
                        android.view.HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                    )
                    onClick()
                },
            ),
        propagateMinConstraints = true,
    ) { content(pressed) }
}

/** The near-white of a frosted button that isn't the main one, its words black: the same on either theme, since it sits on artwork. */
private val GLASS_LIGHT = Color(0xFFF1F1F3)

/** The TV's buttons, on touch: red for the main action, translucent grey for the rest. */
@Composable
fun Button(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    primary: Boolean = false,
    /** A toggle (My List): switched on, the icon gets [Action]'s disc and pop. */
    on: Boolean? = null,
    onColor: Color = Ink.good,
    /** The word's colour, and the flat fill's tint: for a button on something other than the page. */
    tint: Color = Ink.text,
    /** Beside a line of text in a row, where the full height towers over it. */
    compact: Boolean = false,
    /** A solid fill with white words instead of [primary]'s red glow: the download buttons' green ([Ink.download]). */
    fill: Color? = null,
    /** The words in the very middle, the icon beside them: as much space after them as the icon takes before. */
    balanced: Boolean = false,
    /** Held instead of tapped: a second choice, such as "Send to 1DM" offering the phone's other apps. */
    onLongClick: (() -> Unit)? = null,
    /**
     * Frosted glass, for the buttons over artwork (the hero's Watch and My List): one flat, opaque colour under the
     * app's grain — red with white words when [primary], near-white with black words otherwise — no gradient glow, no rim.
     */
    glass: Boolean = false,
    /** A notch taller than the usual button, for a hero action like Play (the owner's choice). */
    tall: Boolean = false,
    /** Override the icon's size, for a glyph meant to read larger than the usual 18 dp (e.g. Resume's time-left play). */
    iconSize: Dp? = null,
    /** Barely there: a background that all but matches the page, for a quiet action like "Manage". */
    faint: Boolean = false,
    /** Override the label's size, for a word meant to read a touch larger than the usual. */
    textSize: androidx.compose.ui.unit.TextUnit? = null,
    /** A label that won't fit slides past rather than ending in dots: for buttons whose words are a title. */
    marquee: Boolean = false,
) {
    val filled = on == true
    val disc by animateFloatAsState(if (filled) 1f else 0f, if (filled) spring(dampingRatio = 0.55f, stiffness = 420f) else tween(180), label = "disc")
    val pop = remember { Animatable(1f) }
    var seen by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on == null || on == seen) return@LaunchedEffect
        seen = on
        pop.animateTo(1f, keyframes { durationMillis = 360; 0.72f at 100; 1.15f at 230; 1f at 360 })
    }
    // The download buttons (filled with the download green): dark grey like the rest, the green kept on the icon alone
    // (the owner's choice).
    val greyDownload = fill != null && fill == Ink.download
    val fill = fill.takeUnless { greyDownload }
    // The same corners as the chips and inputs ([PILL]): 5 dp read too square beside them (the owner's choice).
    Tap(onClick, modifier, PILL, onLongClick = onLongClick) { pressed ->
        // [compact] only where the button is short (beside a line of text). A button stretched across a row keeps a tall
        // height so wide, thin buttons don't look wrong; a lone full-row button is tallest, a shared one a notch less.
        androidx.compose.foundation.layout.BoxWithConstraints(propagateMinConstraints = true) {
            val thin = compact && minWidth < 140.dp
            // A button that shares a row — one of two or more stretched side by side (weight) — is a notch shorter than a
            // lone full-row button (the owner's choice). A shared slot is a fixed width under ~300 dp; a full-row button
            // fills the width (300 dp+), and a natural-width button has no min at all (0 dp) — both keep the full height.
            val shared = minWidth in 1.dp..299.dp
            val bg by animateColorAsState(
                when {
                    fill != null -> if (pressed) fill.copy(alpha = 0.8f) else fill
                    primary -> if (pressed) Ink.accent.copy(alpha = 0.8f) else Ink.accent
                    // A tint of the text colour: grey on either page; [faint] all but blends it into the page.
                    else -> tint.copy(alpha = if (faint) (if (pressed) 0.08f else 0.025f) else (if (pressed) 0.18f else 0.09f))
                },
                Motion.effects(), label = "bg",
            )
            // The second glass button (My Listing): near-white with black words on the dark theme, near-black with white
            // words on the light one (the owner's choice).
            val glassFill = if (Ink.isDark) GLASS_LIGHT else Color(0xFF161616)
            val fg = if (glass && !primary) (if (Ink.isDark) Color.Black else Color.White) else if (primary && fill == null) Ink.onAccent else if (fill != null) Color.White else tint
            Row(
                // The primary one — Play, Watch — a flat grainy red, a shade deeper while pressed; the rest a flat tint.
                (when {
                    // Opaque, one flat colour under the app's grain, no rim: red for the main one, near-white for the other.
                    // A notch quieter than full strength (the owner's choice): a little black in every fill.
                    // The second (My Listing) stays at full strength: toned down, the near-white read as a faint grey.
                    glass -> Modifier.background(lerp(if (primary) Ink.accent else glassFill, Color.Black, if (pressed) 0.28f else if (primary) 0.12f else 0f)).grain()
                    // No button carries a gradient (the owner's choice): the main action is one flat red under the grain.
                    primary && fill == null -> Modifier.background(lerp(Ink.accent, Color.Black, if (pressed) 0.28f else 0.12f)).grain()
                    // The download buttons' green as frosted glass: a deep, opaque green under the grain (the owner's choice).
                    fill != null -> Modifier.background(lerp(fill, Color.Black, if (pressed) 0.56f else 0.46f)).grain()
                    else -> Modifier.background(bg)
                })
                    .height(if (thin) 34.dp else if (tall) 50.dp else 42.dp).padding(horizontal = if (thin) 12.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (icon != null) {
                    // The hero's My Listing switched on: a smaller tick in the words' own colour — black on the dark theme's
                    // near-white button, white on the light theme's near-black one — not the green disc (the owner's choice).
                    val quietTick = glass && !primary && on != null
                    Box(Modifier.size(iconSize ?: 24.dp), contentAlignment = Alignment.Center) {
                        if (on != null) Box(
                            Modifier.size(if (quietTick) 18.dp else 24.dp).graphicsLayer {
                                scaleX = disc
                                scaleY = disc
                                alpha = disc.coerceIn(0f, 1f)
                            }.clip(CircleShape).background(if (quietTick) fg else onColor),
                        )
                        Lc(icon, Modifier.graphicsLayer {
                            scaleX = pop.value
                            scaleY = pop.value
                        }, tint = lerp(if (greyDownload) Ink.download else fg, if (quietTick) glassFill else Color.White, disc.coerceIn(0f, 1f)),
                            // The hero's plus a notch bigger (the owner's choice); its tick, once added, stays small.
                            size = iconSize ?: (if (quietTick) (if (on == true) 12.dp else 20.dp) else if (on != null) 16.dp else 18.dp))
                    }
                    // The hero's pair keep their icon close to the word.
                    Spacer(Modifier.width(if (glass) 2.dp else 4.dp))
                }
                Text(
                    label,
                    // [marquee]: a label too long for the button slides past instead of ending in dots — for a button
                    // whose words are a title, where the dots cut off the part that says which one it is ("Next up:
                    // The Lord of the Rings: The F…", the owner's ask). weight(fill = false) so it still takes only
                    // the room it needs when it fits: a short label stays centred, as every other button's is.
                    if (marquee) Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 2000, spacing = MarqueeSpacing(28.dp), velocity = 40.dp) else Modifier,
                    style = Type.label.copy(fontWeight = FontWeight.SemiBold, color = fg, fontSize = textSize ?: Type.label.fontSize),
                    maxLines = 1, overflow = if (marquee) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
                if (balanced && icon != null) Spacer(Modifier.width(if (glass) 26.dp else 32.dp))
            }
        }
    }
}

/**
 * A pill's shape: a rounded rectangle, not a full half-circle at each end (the owner's choice: everything squared off a
 * notch, then a notch more — 8 dp). Shared by buttons, chips, inputs, the update strip's button, the player's notes.
 */
/** Driven by Settings → Appearance → Button shape (Boxy vs Pills). */
var pillButtons by mutableStateOf(false)
val PILL: RoundedCornerShape
    get() = if (pillButtons) RoundedCornerShape(50) else RoundedCornerShape(8.dp)

/** A pill of choices — seasons, qualities, genres, sorts. */
@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, @DrawableRes trailing: Int? = null, compact: Boolean = false, trailingTint: Color? = null,
    /** A pill standing alone as a button ([Solo]: "Ask Every Source Again"), with room above and below its words. */
    tall: Boolean = false,
    /**
     * The pill fills whatever width it is given, instead of being as wide as its own words. For a pair that must
     * match whichever is active (the Library's My Listing / Favourites): the active one is bolder, and bolder words
     * are wider, so left to themselves the two pills are never the same size (the owner caught it). Give each a
     * weight in the row and this makes the fill follow it.
     */
    wide: Boolean = false,
    /** Its own height, where the usual one is a touch short for the job (the Library's two section pills). */
    height: Dp? = null,
) {
    Tap(onClick, modifier, PILL) { pressed ->
        val bg = when {
            on -> Ink.pick
            pressed -> Ink.text.copy(alpha = 0.18f)
            else -> QUIET_FILL
        }
        val fg = if (on) Ink.onPick else Ink.muted
        Row(
            // With an icon (Pause All…), a notch more room after the words and less between icon and words (the owner's choice).
            // Frosted like the app's other filled surfaces: a flat white or black pill reads as a hole in the page
            // (the owner's ask). Settings → Plain surfaces takes the grain off here with everything else.
            Modifier.background(bg).grain().then(if (wide) Modifier.fillMaxWidth() else Modifier).height(height ?: if (tall) 50.dp else if (compact) 32.dp else 34.dp).padding(
                start = if (tall) 20.dp else if (compact) 11.dp else 16.dp,
                end = (if (tall) 20.dp else if (compact) 11.dp else 16.dp) + if (icon != null) 3.dp else 0.dp,
            ),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Lc(icon, tint = fg, size = 16.dp)
                Spacer(Modifier.width(if (compact) 3.dp else 6.dp))
            }
            // One weight whether it is on or off (the owner's rule: an active button changes colour, not size) —
            // bolder words are wider words, which made the active pill of a pair look like the bigger button.
            Text(label, style = Type.label.copy(fontSize = if (compact) 13.sp else 14.sp, color = fg, fontWeight = FontWeight.Medium),
                maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (trailing != null) {
                Spacer(Modifier.width(if (compact) 3.dp else 6.dp))
                Lc(trailing, tint = trailingTint ?: fg, size = if (compact) 14.dp else 16.dp)
            }
        }
    }
}

/** A pill naming the current choice; a tap drops the [options] under it. */
@Composable
fun Dropdown(label: String, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Chip(label, false, { open = true }, trailing = L.drawable.lucide_ic_chevron_down, compact = true)
        // Capped: the genre list is long, and an uncapped menu ran off the bottom of the screen.
        androidx.compose.material3.DropdownMenu(open, { open = false }, Modifier.heightIn(max = 320.dp), containerColor = Ink.surface) {
            options.forEach { option ->
                val here = option == label
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(option, style = Type.label.copy(fontSize = 14.sp, color = if (here) Ink.accent else Ink.text, fontWeight = if (here) FontWeight.SemiBold else FontWeight.Medium)) },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

/** The app's one filled green: the downloads' green a long way toward black, under the grain (the owner's choice). */
val FROSTED_GREEN: Color
    get() = lerp(Ink.download, Color.Black, 0.46f)

/** Netflix's phone actions under the Play button: an icon over a word. */
@Composable
fun Action(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    tint: Color = Ink.text,
    modifier: Modifier = Modifier.width(84.dp),
    /** A toggle (My List, Like): switched on it fills with [onColor] — see below. */
    on: Boolean? = null,
    // The app's frosted dark green (the owner's choice): the download buttons' deep green, not a bright one.
    onColor: Color = FROSTED_GREEN,
    /** Optional small horizontal indicator dash inside the bottom of the circle (e.g. orange for Awards won). */
    badgeDash: Color? = null,
) {
    // Switched on: a disc of onColor springs in behind the icon, which dips and pops back
    // white. Switched off, the disc shrinks away. Every value starts where the last frame
    // left it — nothing snaps, so the first frame after a tap matches the one before.
    val filled = on == true
    val disc by animateFloatAsState(if (filled) 1f else 0f, if (filled) spring(dampingRatio = 0.55f, stiffness = 420f) else tween(180), label = "disc")
    val pop = remember { Animatable(1f) }
    var seen by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        // A title loading in sets the state too; only the viewer's own tap pops.
        if (on == null || on == seen) return@LaunchedEffect
        seen = on
        pop.animateTo(1f, keyframes { durationMillis = 360; 0.72f at 100; 1.15f at 230; 1f at 360 })
    }
    Tap(onClick, modifier) {
        Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(if (Ink.isDark) Color(0xFF232323) else Ink.surface2),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(46.dp).graphicsLayer {
                        scaleX = disc
                        scaleY = disc
                        alpha = disc.coerceIn(0f, 1f)
                    }.clip(CircleShape).background(onColor),
                )
                Lc(icon, Modifier.graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                }, tint = lerp(tint, Color.White, disc.coerceIn(0f, 1f)), size = 22.dp)
                if (badgeDash != null) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 7.dp)
                            .width(14.dp)
                            .height(1.8.dp)
                            .clip(CircleShape)
                            .background(badgeDash),
                    )
                }
            }
            Text(label, Modifier.padding(top = 4.dp), style = Type.meta.copy(fontSize = 12.sp, color = if (filled) (if (onColor == FROSTED_GREEN) Ink.download else onColor) else Ink.muted, fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
        }
    }
}

/** A round icon button floating over artwork — back, close. */
@Composable
fun RoundIcon(@DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val isBack = icon == L.drawable.lucide_ic_chevron_left
    val btnSize = if (isBack) 46.dp else size
    Tap(onClick, modifier.size(btnSize), CircleShape) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
            Lc(
                icon,
                modifier = if (isBack) Modifier.offset(x = (-1.5).dp) else Modifier,
                tint = Color.White,
                size = if (isBack) 32.dp else size * 0.5f,
            )
        }
    }
}

/** Back, top-left under the status bar. */
@Composable
fun BoxScope.BackButton(onBack: () -> Unit) {
    RoundIcon(L.drawable.lucide_ic_chevron_left, onBack, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 12.dp, top = 18.dp))
}

/** A text box; the ring shows where the keyboard is typing. */
@Composable
fun Field(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    digits: Boolean = false,
    onSubmit: () -> Unit = {},
    leading: Int? = null,
    trailing: @Composable () -> Unit = {},
    /** To put the keyboard on it as it opens (a name to type in a sheet). */
    focus: androidx.compose.ui.focus.FocusRequester? = null,
    /** No box behind it, and the masked digits spread wider: the lock's pad on the page itself. */
    bare: Boolean = false,
    /** The box's height. 50 dp by default; drop to a button's 44 dp where the two sit side by side and must line up. */
    height: Dp = 50.dp,
) {
    var focused by remember { mutableStateOf(false) }
    // Very faint (the owner's choice): enough to show where the typing goes, not a frame.
    val ring by animateColorAsState(if (focused) Ink.text.copy(alpha = 0.16f) else Color.Transparent, Motion.effects(), label = "ring")
    val fieldBg = when {
        !Ink.isDark -> if (focused) Ink.text.copy(alpha = 0.08f) else QUIET_FILL
        Ink.isAmoled -> Ink.text.copy(alpha = if (focused) 0.05f else 0.03f)
        else -> Ink.text.copy(alpha = if (focused) 0.08f else 0.05f)
    }
    val isSearch = leading == L.drawable.lucide_ic_search
    val boxH = if (isSearch && height < 58.dp) 58.dp else height
    val boxShape = if (isSearch) RoundedCornerShape(50) else RoundedCornerShape(8.dp)
    val hPad = if (isSearch) 18.dp else 14.dp
    Row(
        (if (bare) modifier.height(boxH) else modifier.height(boxH).clip(boxShape).background(fieldBg)).padding(horizontal = hPad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let {
            Lc(it, tint = if (focused) Ink.text else Ink.faint, size = if (isSearch) 22.dp else 20.dp)
            Spacer(Modifier.width(12.dp))
        }
        // A PIN sits in the middle of its box, placeholder and dots alike.
        val align = if (digits) TextAlign.Center else TextAlign.Start
        Box(Modifier.weight(1f), contentAlignment = if (digits) Alignment.Center else Alignment.CenterStart) {
            // An asterisk sits up at the letters' top, so "* * * *" is nudged down to the box's middle (the owner caught it).
            val stars = placeholder.isNotBlank() && placeholder.all { it == '*' || it == ' ' }
            if (value.isEmpty()) Text(
                placeholder, if (stars) Modifier.offset(y = if (bare) 9.dp else 4.dp) else Modifier,
                style = Type.label.copy(color = Ink.faint, fontSize = if (bare && stars) 36.sp else if (stars) 18.sp else 16.sp, letterSpacing = if (bare && stars) 14.sp else 0.sp, textAlign = align), maxLines = 1,
            )
            BasicTextField(
                value = value,
                onValueChange = onValue,
                singleLine = true,
                textStyle = Type.label.copy(fontSize = if (bare) 34.sp else 16.sp, letterSpacing = if (secret) (if (bare) 24.sp else 8.sp) else 0.sp, textAlign = align),
                // Green and blinking, as the other boxes (the owner's choice).
                cursorBrush = SolidColor(Ink.download),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (digits) KeyboardType.NumberPassword else KeyboardType.Text, imeAction = if (digits) ImeAction.Done else ImeAction.Search),
                keyboardActions = KeyboardActions(onAny = { onSubmit() }),
                // The lock's bare field wraps its content so its Box centres it — an empty centred field otherwise parks
                // the caret at the left on some builds, and the green cursor must sit in the middle of the stars.
                modifier = (if (bare) Modifier else Modifier.fillMaxWidth()).then(if (focus != null) Modifier.focusRequester(focus) else Modifier).onFocusChanged { focused = it.isFocused },
            )
        }
        trailing()
    }
}

/**
 * [image]: a picture to lead the row with — a site's logo — in place of the tick column. [tag]: a badge before the label, "4K".
 * [icon]: an icon there instead, in [iconTint] (the label's colour when null) — a trash can, a download arrow.
 */
data class Option<T>(
    val value: T, val label: String, val hint: String? = null, val image: String? = null, val tag: String? = null,
    @androidx.annotation.DrawableRes val icon: Int? = null, val iconTint: Color? = null,
)

/** A choice, up from the bottom edge over a dimmed page; a tap outside or Back closes it. */
@Composable
fun <T> Sheet(
    title: String,
    options: List<Option<T>>,
    selected: T?,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
    empty: String? = null,
    busy: Boolean = false,
    /** A row (a toggle, a note) pinned above the options, inside the sheet — stays put as the options scroll. */
    header: (@Composable () -> Unit)? = null,
) {
    BottomSheet(title, onDismiss, tight = true) {
        header?.invoke()
        when {
            busy && options.isEmpty() -> Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) { Spinner(size = 40.dp) }
            options.isEmpty() -> EmptyNote(empty ?: "Nothing to choose from.", Modifier.padding(horizontal = 11.dp, vertical = 12.dp))
            else -> LazyColumn {
                itemsIndexed(options) { _, option ->
                    val on = option.value == selected
                    Tap({ onPick(option.value) }, Modifier.fillMaxWidth(), RoundedCornerShape(0.dp)) { pressed ->
                        Row(
                            Modifier.background(if (pressed) Ink.text.copy(alpha = 0.08f) else Color.Transparent).padding(horizontal = 11.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (option.image != null) {
                                coil3.compose.AsyncImage(option.image, option.label, Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)))
                            } else if (option.icon != null) {
                                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { Lc(option.icon, tint = option.iconTint ?: Ink.muted, size = 20.dp) }
                            } else {
                                // The chosen row: a small accent dot, not a tick (the owner's choice).
                                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { if (on) Box(Modifier.size(8.dp).clip(CircleShape).background(Ink.accent)) }
                            }
                            Spacer(Modifier.width(8.dp))
                            option.tag?.let {
                                Text(
                                    it,
                                    Modifier.background(Ink.text.copy(alpha = 0.1f), RoundedCornerShape(3.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
                                    style = Type.overline.copy(color = Ink.text, letterSpacing = 0.5.sp),
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(option.label, style = Type.label.copy(color = if (on) Ink.text else Ink.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                option.hint?.let { Text(it, style = Type.meta.copy(color = Ink.faint), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }
                }
                if (busy) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { Spinner(size = 28.dp) } }
            }
        }
    }
}

/**
 * One tappable action row inside a sheet — an icon, a label and an optional line under it — in the same look as a
 * [Sheet] option (the owner's choice: sheets list their actions as rows, not buttons). [tint] colours the icon and
 * label (a green download, a red delete); [trailing] puts something at the end (a chevron, a count).
 */
@Composable
fun SheetAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @androidx.annotation.DrawableRes icon: Int? = null,
    hint: String? = null,
    tint: Color? = null,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    Tap(onClick, modifier.fillMaxWidth(), RoundedCornerShape(0.dp)) { pressed ->
        Row(
            Modifier.background(if (pressed) Ink.text.copy(alpha = 0.08f) else Color.Transparent).padding(horizontal = 20.dp, vertical = 13.dp).then(if (enabled) Modifier else Modifier.graphicsLayer { alpha = 0.4f }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { if (icon != null) Lc(icon, tint = tint ?: Ink.muted, size = 20.dp) }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = Type.label.copy(color = tint ?: Ink.text, fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                hint?.let { Text(it, style = Type.meta.copy(color = Ink.faint), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            trailing?.let { Spacer(Modifier.width(10.dp)); it() }
        }
    }
}

/**
 * A sheet/settings row whose action is on/off: an icon, a label (and an optional line under it) on the left, a [Toggle]
 * on the right, the whole row tappable (the owner's choice: an on/off choice is a toggle, not a button). Same look as
 * [SheetAction].
 */
@Composable
fun SheetToggle(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    @androidx.annotation.DrawableRes icon: Int? = null,
    hint: String? = null,
) {
    Row(
        modifier.fillMaxWidth().toggleable(checked, remember { MutableInteractionSource() }, indication = null, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { if (icon != null) Lc(icon, tint = Ink.muted, size = 20.dp) }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
            hint?.let { Text(it, style = Type.meta.copy(color = Ink.faint), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.width(10.dp))
        Toggle(checked, onChange)
    }
}

/** The frame every sheet shares: scrim, rounded top, a grab handle and a heading. */
@Composable
fun BottomSheet(
    title: String, onDismiss: () -> Unit, trailing: (@Composable () -> Unit)? = null,
    /** An icon (or anything) heading the sheet in place of the title's words, when [title] is empty. */
    leading: (@Composable () -> Unit)? = null,
    /** A tighter side gutter for the title, to match a list that uses one (the [Sheet] of options). */
    tight: Boolean = false,
    /** A short coloured bar at the far left of the title row, its full height (the owner's choice, for the sources sheets). */
    rail: Color? = null,
    content: @Composable () -> Unit,
) {
    BackHandler(LocalShown.current, onDismiss)
    // Counted only while this sheet's own page is the one on screen. Pages here stay composed when they're left (hidden,
    // not thrown away), so a sheet still open on a page you've tabbed away from used to keep counting — the nav then
    // stayed hidden on every other page, with the sheet out of reach to close, and there was no way left to navigate
    // (the owner was stranded by this). Off-screen it counts for nothing, and counts again if its page comes back.
    val onScreen = LocalShown.current
    androidx.compose.runtime.DisposableEffect(onScreen) {
        if (onScreen) OpenSheets.count++
        onDispose { if (onScreen) OpenSheets.count = (OpenSheets.count - 1).coerceAtLeast(0) }
    }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.8f).dp

    // Pulled down — by the handle, or by a list already at its top — it follows the finger,
    // and let go far enough down it closes; short of that it springs back.
    val scope = rememberCoroutineScope()
    var offset by remember { mutableFloatStateOf(0f) }
    val closeAt = with(LocalDensity.current) { 110.dp.toPx() }
    fun settle() {
        if (offset > closeAt) onDismiss() else scope.launch { animate(offset, 0f) { v, _ -> offset = v } }
    }
    val pull = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0 || offset <= 0f) return Offset.Zero
                val used = maxOf(available.y, -offset)
                offset += used
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
                offset += available.y
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (offset <= 0f) return Velocity.Zero
                settle()
                return available
            }
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(shown, enter = slideInVertically(Motion.spatial()) { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(max = maxHeight)
                    .graphicsLayer { translationY = offset }
                    .nestedScroll(pull)
                    // Frosted, as the tab bar: its colour with the app's grain (the owner's choice).
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)).background(SHEET_FACE).then(if (LocalSheetGradient.current) Modifier.posterGradient() else Modifier).grain()
                    // Taps on the sheet stay on the sheet.
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    .then(if (NavBar.docked) Modifier else Modifier.navigationBarsPadding()).padding(bottom = if (NavBar.docked) 0.dp else 10.dp),
            ) {
                Column(
                    Modifier.fillMaxWidth().draggable(
                        rememberDraggableState { d -> offset = (offset + d).coerceAtLeast(0f) },
                        Orientation.Vertical,
                        onDragStopped = { settle() },
                    ),
                ) {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).size(36.dp, 4.dp).clip(CircleShape).background(Ink.stroke))
                    // The title, and beside it at the far right whatever the sheet puts there (a Reload…).
                    // No title (a menu that heads itself, as Tube's): just room under the handle.
                    if (title.isEmpty() && trailing == null && leading == null && rail == null) Spacer(Modifier.height(14.dp))
                    else Row(
                        Modifier.fillMaxWidth().then(if (rail != null) Modifier.height(IntrinsicSize.Min) else Modifier)
                            .padding(start = if (tight) 11.dp else 20.dp, end = if (tight) 11.dp else 14.dp, top = 14.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // A big accent asterisk before the title (the owner's choice for the sources sheets), as the
                        // mirrors list marks its links — in place of the old vertical bar.
                        if (rail != null) {
                            Lc(L.drawable.lucide_ic_asterisk, Modifier.offset(x = (-6.8).dp), tint = rail, size = 28.dp)
                        }
                        leading?.invoke()
                        // One line, never wrapped: a long title scrolls slowly across (the owner's choice). Alone in its row on
                        // an upright phone, in the middle. Beside a Reload (or a rail), from the start, cut short with "…" and a
                        // clear gap before it (the owner's choice: scrolling, it ran right up to the button).
                        val tamed = trailing != null || rail != null
                        val alone = trailing == null && leading == null && rail == null && isPortraitPhone()
                        Text(
                            title, Modifier.weight(1f).then(if (rail != null) Modifier.offset(x = (-6.8).dp) else Modifier).then(if (tamed) Modifier.padding(end = 16.dp) else Modifier.basicMarquee()),
                            style = Type.title.copy(fontWeight = FontWeight.Bold), maxLines = 1,
                            overflow = if (tamed) TextOverflow.Ellipsis else TextOverflow.Clip,
                            textAlign = if (alone) TextAlign.Center else TextAlign.Start,
                        )
                        trailing?.invoke()
                    }
                }
                content()
            }
        }
    }
}

/**
 * A black shadow rising from the foot of artwork (and, with [topFade], under the status bar) so white text reads over
 * it in every theme — the cinematic hero backing, like Netflix's. Unlike [bottomScrim] it never fades the art to the
 * page colour, which came out as a washed-out pale band in light mode (the owner's note) and swallowed white facts. The
 * art stays visible through the shadow; [from] is where the bottom shadow begins as a fraction of the height. Use this
 * for a hero whose title and facts are white and sit wholly over the picture; [bottomScrim] still suits a header whose
 * text straddles the art-and-page edge (a watch order's), where fading into the page keeps that text legible.
 */
fun Modifier.heroShade(from: Float = 0.45f, topFade: Boolean = true): Modifier = drawWithContent {
    drawContent()
    if (topFade) {
        val top = size.height * 0.28f
        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.5f to Color.Black.copy(alpha = 0.3f), 1f to Color.Transparent, endY = top), size = Size(size.width, top))
    }
    val start = size.height * from
    drawRect(
        Brush.verticalGradient(
            0f to Color.Transparent, 0.35f to Color.Black.copy(alpha = 0.45f),
            0.7f to Color.Black.copy(alpha = 0.78f), 1f to Color.Black.copy(alpha = 0.95f),
            startY = start, endY = size.height,
        ),
        topLeft = Offset(0f, start),
        size = Size(size.width, size.height - start),
    )
}

/**
 * A black shade down the left and up from the foot of full-bleed hero artwork, so a title and facts laid over the left
 * read in white in every theme — the wide (landscape / tablet) hero's backing, where the picture fills the whole width
 * rather than sitting to one side. Like [heroShade] it never fades the art to the page colour (no washed-out band); it
 * suits a hero that stands alone, not one with page content scrolling over it (a title page's backdrop), where fading
 * into the page is what keeps that content legible.
 */
fun Modifier.heroShadeSide(): Modifier = drawWithContent {
    drawContent()
    val left = size.width * 0.6f
    drawRect(
        Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.85f), 0.3f to Color.Black.copy(alpha = 0.55f), 1f to Color.Transparent, endX = left),
        size = Size(left, size.height),
    )
    val top = size.height * 0.55f
    drawRect(
        // Eased, as [scrimDown] is — a straight ramp's onset reads as a line across the picture.
        Brush.verticalGradient(
            0f to Color.Transparent, 0.35f to Color.Black.copy(alpha = 0.06f),
            0.62f to Color.Black.copy(alpha = 0.26f), 0.82f to Color.Black.copy(alpha = 0.57f),
            1f to Color.Black.copy(alpha = 0.85f),
            startY = top, endY = size.height,
        ),
        topLeft = Offset(0f, top),
        size = Size(size.width, size.height - top),
    )
}

/**
 * A black fade that has no visible start: clear at [from], [alpha] at the foot, with the darkening held back until the
 * lower half. A plain two-stop gradient climbs quickest where it begins, and that onset draws a line across the picture
 * — invisible over near-black art, plain over a bright frame or a light page (the owner caught it under the tab bar and
 * on the hero). The eased stops put the climb where the art is already dark, so there's no edge to see.
 */
fun scrimDown(alpha: Float, from: Float = 0f): Brush {
    val span = 1f - from
    return Brush.verticalGradient(
        from to Color.Transparent,
        from + span * 0.35f to Color.Black.copy(alpha = alpha * 0.07f),
        from + span * 0.62f to Color.Black.copy(alpha = alpha * 0.30f),
        from + span * 0.82f to Color.Black.copy(alpha = alpha * 0.67f),
        1f to Color.Black.copy(alpha = alpha),
    )
}

/** [scrimDown] the other way up: [alpha] at the top, clear by [to]. For the shade a player's controls sit on. */
fun scrimUp(alpha: Float, to: Float = 1f): Brush = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = alpha),
    to * 0.18f to Color.Black.copy(alpha = alpha * 0.67f),
    to * 0.38f to Color.Black.copy(alpha = alpha * 0.30f),
    to * 0.65f to Color.Black.copy(alpha = alpha * 0.07f),
    to to Color.Transparent,
)

/**
 * Fades artwork into the page at the bottom, and darkens the top for the status bar.
 * The art itself fades out, eased, rather than a flat page colour being painted over it:
 * that colour has none of the page's grain, and showed as a band where the hero ended.
 */
fun Modifier.bottomScrim(from: Float = 0.45f, topFade: Boolean = true): Modifier = if (!Ink.isDark) this else graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    if (topFade) {
        val top = size.height * 0.28f
        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.5f to Color.Black.copy(alpha = 0.3f), 1f to Color.Transparent, endY = top), size = Size(size.width, top))
    }
    val start = size.height * from
    drawRect(
        Brush.verticalGradient(
            0f to Color.Black, 0.3f to Color.Black.copy(alpha = 0.85f), 0.55f to Color.Black.copy(alpha = 0.5f),
            0.8f to Color.Black.copy(alpha = 0.15f), 1f to Color.Transparent,
            startY = start, endY = size.height,
        ),
        topLeft = Offset(0f, start),
        size = Size(size.width, size.height - start),
        blendMode = BlendMode.DstIn,
    )
}

/**
 * Status bar icons light while dark artwork sits under them — the light page's dark icons
 * were lost on the hero, and some phones washed a pale scrim over it for contrast — and the
 * page's own again once the art has scrolled away or the screen goes.
 */
@Composable
fun StatusIconsOverArt(overArt: Boolean, navigationToo: Boolean = false) {
    val view = LocalView.current
    val dark = Ink.isDark
    LaunchedEffect(overArt, dark) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isStatusBarContrastEnforced = false
        val bars = WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = !dark && !overArt
        if (navigationToo) bars.isAppearanceLightNavigationBars = !dark && !overArt
    }
    DisposableEffect(view) {
        onDispose {
            val window = (view.context as? Activity)?.window ?: return@onDispose
            val bars = WindowCompat.getInsetsController(window, view)
            bars.isAppearanceLightStatusBars = !Ink.isDark
            if (navigationToo) bars.isAppearanceLightNavigationBars = !Ink.isDark
        }
    }
}

private val POSTER_SHAPE = RoundedCornerShape(6.dp)

/**
 * A poster with its name and a line of facts under it, as the streaming apps set them:
 * a hairline so a pale poster keeps its edge on the light page, a [badge] in the corner,
 * and how far it was watched along the foot.
 */
private val POSTER_YEAR_RE = Regex("\\b(19|20)\\d{2}\\b")

@Composable
fun TitleCard(
    art: String?, name: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    info: String? = null, badge: String? = null, progress: Float? = null, onLongClick: (() -> Unit)? = null, rating: String? = null,
    downloaded: Boolean = false,
    watched: Boolean = false,
    year: String? = null,
) {
    val posterYear = remember(year, info) {
        year?.trim()?.take(4)?.takeIf { POSTER_YEAR_RE.matches(it) }
            ?: info?.let { POSTER_YEAR_RE.find(it)?.value }
    }
    val subLine = remember(info, posterYear) {
        val raw = info.orEmpty().trim()
        if (posterYear == null || raw.isEmpty()) raw
        else raw.replace(posterYear, "").replace(Regex("\\s*·\\s*·\\s*"), " · ").trim(' ', '·', '-', '–', ',')
    }
    Column(modifier) {
        Tap(onClick, Modifier.fillMaxWidth().aspectRatio(2f / 3f), POSTER_SHAPE, onLongClick) {
            // No outline round the art (the owner's choice): the poster's own edge is the card's.
            Artwork(art, name, Modifier.fillMaxSize())
            rating?.takeIf { it.isNotBlank() }?.let { ImdbMark(it, Modifier.align(Alignment.BottomStart).padding(6.dp)) }
            posterYear?.let { yr ->
                Text(
                    yr,
                    Modifier.align(Alignment.BottomEnd)
                        .padding(horizontal = 6.dp, vertical = 7.dp)
                        .wrapContentSize(Alignment.BottomEnd),
                    style = Type.meta.copy(fontSize = 11.sp, color = Color.White.copy(alpha = 0.82f), fontWeight = FontWeight.Medium),
                    maxLines = 1,
                )
            }
            // The drive mark when the title is already saved offline: centred along the card's foot and big enough to
            // read at a glance (the owner's ask — tucked small in the top corner it was easy to miss). It sits over its
            // own dark disc so it carries on any poster, clear of the [badge] (top-left), the rating (bottom-left) and
            // the progress line along the very bottom.
            if (downloaded) Box(
                // wrapContentSize first, as the [badge] below does: [Tap] hands its children the card's own minimum
                // size, which stretched this disc to the full poster and drew the circle across the whole card (the
                // owner caught it). Wrapped, the 26dp is the disc's real size and the circle closes round the glyph.
                Modifier.align(Alignment.BottomCenter).padding(bottom = 9.dp).wrapContentSize().size(78.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Icon(
                    androidx.compose.ui.res.painterResource(L.drawable.lucide_ic_hard_drive), null,
                    Modifier.size(18.dp), tint = Ink.download,
                )
            }
            badge?.let {
                Text(
                    it, Modifier.align(Alignment.TopStart).padding(6.dp).wrapContentSize(Alignment.TopStart).background(Ink.accent, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    style = Type.meta.copy(fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold), maxLines = 1,
                )
            }
            if (watched) Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp).wrapContentSize().size(26.dp)
                    .background(Color.Black.copy(alpha = 0.65f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Icon(
                    androidx.compose.ui.res.painterResource(L.drawable.lucide_ic_eye), "Watched",
                    Modifier.size(15.dp), tint = Ink.good,
                )
            }
            progress?.let { ProgressLine(it, Modifier.align(Alignment.BottomStart)) }
        }
        Text(name, Modifier.padding(top = 7.dp), style = Type.label.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subLine.isNotEmpty()) {
            Text(subLine, Modifier.padding(top = 1.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Posters, for search results, lists and whole shelves. */
@Composable
fun PosterCard(title: Title, onClick: () -> Unit, modifier: Modifier = Modifier, sub: String? = null, onLongClick: (() -> Unit)? = null) {
    // A poster shows the offline mark when we hold a finished file for its title, and a "NEW" tag when a followed
    // show has episodes out since it was last opened ([NewEpisodes]).
    val saved by Downloads.savedImdbs.collectAsState()
    val fresh by com.torrentviewer.core.NewEpisodes.freshShows.collectAsState()
    val downloaded = title.imdb?.let { it.isNotBlank() && it in saved } == true
    val isNew = title.imdb.isNotBlank() && title.imdb in fresh
    val lib by com.torrentviewer.core.WatchedEverywhere.collectAsState(com.torrentviewer.core.Stremio.library.value)
    val watched = remember(title.imdb, title.kind, lib) {
        if (title.kind != "movie" || title.imdb.isBlank()) false
        else (title.imdb in lib.films) || (lib.pausedAt(title.imdb, null)?.let { com.torrentviewer.core.isWatched(it) } == true)
    }
    TitleCard(title.poster ?: title.wide, title.title, onClick, modifier, info = sub, badge = if (isNew) "NEW" else null, onLongClick = onLongClick, rating = title.rating, downloaded = downloaded, watched = watched, year = title.year)
}

/** Cards still on their way: the same shape, gently pulsing. */
@Composable
fun CardPlaceholder(modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(0.45f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha")
    Column(modifier.graphicsLayer { alpha = pulse }) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Ink.surface, POSTER_SHAPE))
        Box(Modifier.padding(top = 9.dp).fillMaxWidth(0.8f).height(11.dp).background(Ink.surface, RoundedCornerShape(3.dp)))
        Box(Modifier.padding(top = 6.dp).fillMaxWidth(0.5f).height(9.dp).background(Ink.surface, RoundedCornerShape(3.dp)))
    }
}

/** Continue watching's art: the time left and how far over a fade at its foot, no outline (as [TitleCard]); the name sits under the card. */
@Composable
fun LandscapeCard(art: String?, name: String, stamp: String? = null, progress: Float? = null) {
    Box(Modifier.fillMaxSize()) {
        Artwork(art, name, Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.6f).background(scrimDown(0.8f)))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = if (progress != null) 6.dp else 7.dp)) {
            // Over the artwork's dark fade: white on either page.
            stamp?.let { Text(it, style = Type.meta.copy(fontSize = 11.sp, color = Color.White.copy(alpha = 0.75f)), maxLines = 1) }
            if (progress != null) {
                Spacer(Modifier.height(5.dp))
                ProgressLine(progress)
            }
        }
    }
}

/** A page heading under the status bar. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier, centred: Boolean = false, trailing: @Composable () -> Unit = {}) {
    // Clear of the screen's top and sides, as Home's wordmark is: a little down and in.
    Row(modifier.statusBarsPadding().padding(start = 10.dp, end = 10.dp, top = 24.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        // [centred]: a page with a back button, on an upright phone, has its title in the middle (the owner's choice).
        if (centred) {
            // One line on an upright phone (the owner's choice): a long title steps its size down until it fits.
            var size by remember(text) { mutableStateOf(Type.display.fontSize) }
            Text(
                text, Modifier.weight(1f), style = Type.display.copy(fontSize = size, lineHeight = size * 1.15f), textAlign = TextAlign.Center,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (it.hasVisualOverflow && size.value > 16f) size = (size.value * 0.92f).sp },
            )
        } else Text(text, Modifier.weight(1f), style = Type.display, maxLines = 2, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

/**
 * Poster grids: always three across a phone held upright, however large its display size is set; turned
 * sideways (or on a tablet), as many as fit at about 120 dp each, never fewer than four.
 */
val PosterGrid = object : androidx.compose.foundation.lazy.grid.GridCells {
    override fun androidx.compose.ui.unit.Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val count = if (availableSize < 600.dp.roundToPx()) 3
        else maxOf(4, (availableSize + spacing) / (120.dp.roundToPx() + spacing))
        val cells = availableSize - spacing * (count - 1)
        return List(count) { cells / count + if (it < cells % count) 1 else 0 }
    }
}

/**
 * An on/off setting: a flat pill with a round thumb and no outline — red with a dark thumb on the right
 * when on, a quiet grey with a grey thumb on the left when off. A little smaller than Material's switch.
 */
@Composable
fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    // Smaller again, as the Immersive app's (the owner's choice): 34 × 20, a 14 dp thumb.
    val travel by androidx.compose.animation.core.animateDpAsState(if (checked) 14.dp else 0.dp, tween(160), label = "toggle")
    // When the chosen accent/button colour is white (or very bright), use a black track with a white knob and subtle outline so it stays clearly distinct.
    val accentLuma = 0.299f * Ink.accent.red + 0.587f * Ink.accent.green + 0.114f * Ink.accent.blue
    val whiteAccent = checked && accentLuma > 0.7f
    val track by animateColorAsState(
        when {
            whiteAccent -> Color.Black
            checked -> Ink.accent
            else -> if (Ink.isDark) Ink.text.copy(alpha = 0.18f) else Color.Black
        },
        tween(160),
        label = "track",
    )
    val thumb by animateColorAsState(Color.White, tween(160), label = "thumb")
    Box(
        modifier.size(width = 34.dp, height = 20.dp).clip(RoundedCornerShape(50)).background(track)
            .then(if (whiteAccent) Modifier.border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(50)) else Modifier)
            .toggleable(checked, remember { MutableInteractionSource() }, indication = null, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .padding(3.dp),
    ) {
        Box(Modifier.offset(x = travel).size(14.dp).clip(CircleShape).background(thumb))
    }
}

/**
 * Space-between with a floor: items spread across the row, first and last at its ends, until there are
 * too many to fit — then [min] apart, and the row (scrolling, or lazy) runs past the screen.
 */
fun spreadOut(min: Dp = 8.dp): Arrangement.Horizontal = object : Arrangement.Horizontal {
    override val spacing = min

    override fun androidx.compose.ui.unit.Density.arrange(totalSize: Int, sizes: IntArray, layoutDirection: androidx.compose.ui.unit.LayoutDirection, outPositions: IntArray) {
        val floor = spacing.roundToPx()
        // Two (or one) aren't spread: they sit from the start, [spacing] apart. Three or more share the width.
        val gap = if (sizes.size > 2) maxOf(floor, (totalSize - sizes.sum()) / (sizes.size - 1)) else floor
        var x = 0
        sizes.forEachIndexed { i, w ->
            outPositions[i] = x
            x += w + gap
        }
    }
}

/** The pill rows' arrangement: [spreadOut] with an 8 dp floor. */
val SpreadOut: Arrangement.Horizontal = spreadOut()

/** A phone held upright: where rows of buttons spread end to end and a lone one is centred. Not sideways, not a tablet. */
@Composable
fun isPortraitPhone(): Boolean {
    val c = androidx.compose.ui.platform.LocalConfiguration.current
    return c.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT && c.smallestScreenWidthDp < 600
}

/** [spreadOut] on an upright phone; elsewhere plain [min] gaps from the start. For lazy rows. */
@Composable
fun spreadArrangement(min: Dp = 8.dp): Arrangement.Horizontal = if (isPortraitPhone()) spreadOut(min) else Arrangement.spacedBy(min)

/**
 * A row of buttons or pills: on an upright phone spread end to end, gaps closing to [min] and then
 * scrolling sideways; elsewhere [min] apart from the start, scrolling if they don't fit.
 */
@Composable
fun SpreadRow(modifier: Modifier = Modifier, min: Dp = 8.dp, spread: Boolean = true, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    if (isPortraitPhone() && spread) {
        androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
            val room = maxWidth
            Row(
                Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).widthIn(min = room),
                horizontalArrangement = spreadOut(min), verticalAlignment = Alignment.CenterVertically, content = content,
            )
        }
    } else {
        Row(
            modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(min), verticalAlignment = Alignment.CenterVertically, content = content,
        )
    }
}

/**
 * A button on its own: on an upright phone centred and at least 70% of the screen wide (the button takes
 * the modifier it's handed); elsewhere where it stands.
 */
@Composable
fun Solo(modifier: Modifier = Modifier, button: @Composable (Modifier) -> Unit) {
    if (isPortraitPhone()) {
        val min = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.7f).dp
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { button(Modifier.widthIn(min = min)) }
    } else {
        Box(modifier) { button(Modifier) }
    }
}

/** The reload mark: three centered horizontal dots; while [busy] (links still coming in), the app's green spinner in its place. */
@Composable
fun ReloadArrow(busy: Boolean, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    if (busy) Spinner(modifier, size = size.coerceAtLeast(28.dp))
    else {
        val dotSize = (size * 0.25f).coerceAtLeast(3.5.dp)
        val dotGap = (size * 0.14f).coerceAtLeast(2.dp)
        Box(modifier.height(size), contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(dotGap),
            ) {
                repeat(3) {
                    Box(Modifier.size(dotSize).clip(CircleShape).background(Color.White))
                }
            }
        }
    }
}

/**
 * A card's face, frosted as Grabber's are (the owner's choice, for every card of a list — downloads, addons, settings,
 * plugins): the surface with the app's grain over it. [shape] is kept for the caller's clip.
 */
fun Modifier.frosted(shape: androidx.compose.ui.graphics.Shape, color: Color = SECTION_FACE): Modifier =
    // Bare: no rim round it (the owner's choice). Clipped to its shape, so the grain keeps the rounded corners too.
    clip(shape).background(color).grain()

/**
 * Choices as words in a row, Grabber's way: no pills, a short coloured bar between each, the chosen one in the accent
 * colour with a dot before it. [leading] goes first, as it is (a reload button).
 */
@Composable
fun BarChoices(labels: List<String>, chosen: Int?, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, alwaysSpread: Boolean = false, onPick: (Int) -> Unit) {
    val bars = listOf(Ink.accent, Ink.download, Ink.muted, Ink.good)
    // Three or more that fit are spread end to end, so nothing is left over on the right; one or two sit from the
    // start, and a row longer than the screen scrolls sideways rather than being cut off (the owner's rule for every
    // row of choices parted by bars) — all of which is what [SpreadRow] does.
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        leading?.invoke()
        labels.forEachIndexed { i, label ->
            if (i > 0) Box(Modifier.size(width = 2.dp, height = 18.dp).clip(RoundedCornerShape(1.dp)).background(bars[(i - 1) % bars.size].copy(alpha = 0.8f)))
            val on = i == chosen
            Row(
                Modifier.clip(RoundedCornerShape(4.dp)).clickable { onPick(i) }.padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The chosen one in the accent — or, with mono pills on, in the page's own words colour ([Ink.pick]),
                // which is the strongest a plain word can be against the page either way.
                if (on) Box(Modifier.padding(end = 6.dp).size(6.dp).clip(CircleShape).background(Ink.pick))
                Text(label, style = Type.label.copy(color = if (on) Ink.pick else Ink.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium))
            }
        }
    }
    SpreadRow(modifier, spread = alwaysSpread || labels.size > 2, content = content)
}

/** A list card's colour (downloads, sources): nearly the page's own, a breath lighter, grain over it (the owner's choice). */
val CARD_FACE: Color
    // The settings sections' own colour (the owner's choice): one card colour across the app.
    get() = SECTION_FACE

/** Settings' sections, addon and plugin cards: the surface toned down a notch toward the page (the owner's choice). */
/**
 * A quiet fill for pills and fields: in the dark theme a shade (white, faint), in the light theme a tint (white,
 * stronger) — lighter than the paper page rather than greyer, as the owner asked.
 */
val QUIET_FILL: Color
    get() = if (Ink.isDark) Ink.text.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.72f)

/** Sheets' face: the tab bar's colour — a shade lighter than the page in the dark theme, a near-white tint in the light. */
val LocalSheetGradient = androidx.compose.runtime.compositionLocalOf { true }

val SHEET_FACE: Color
    // A shade apart from the tab bar's (the owner's choice: the two must read apart), still frosted.
    get() = if (Ink.isDark) Ink.surface else androidx.compose.ui.graphics.lerp(Ink.bg, Color.White, 0.9f)

/** How many sheets are up: the floating tab bar steps aside while any is, so it never sits on one. */
object OpenSheets {
    var count by androidx.compose.runtime.mutableIntStateOf(0)
}

val SECTION_FACE: Color
    get() = androidx.compose.ui.graphics.lerp(Ink.bg, Ink.surface, 0.75f)

/**
 * How the big pictures at the top of Home and of a title's page end (Settings → Appearance → Header edge): fading
 * into the page, or a clean straight line. App-wide; a clean line unless the viewer picks the fade.
 */
/**
 * The bottom nav's chosen tab: its capsule's colour (Settings → Appearance). Frosted grey by default (the owner's
 * choice), the accent, or a faint tint; each drawn from the palette, so it suits light and dark alike.
 */
object NavActive {
    private const val KEY = "navActiveStyle"
    val CHOICES = listOf("Frosted Grey", "Subtle", "Accent", "Mono")
    var style by androidx.compose.runtime.mutableStateOf(com.torrentviewer.core.Kv.global(KEY)?.takeIf { it in CHOICES } ?: "Frosted Grey")
        private set

    fun choose(s: String) {
        style = s
        com.torrentviewer.core.Kv.setGlobal(KEY, s)
    }

    /** The capsule's colour. */
    val fill: Color
        get() = when (style) {
            "Accent" -> Ink.accent
            "Mono" -> if (Ink.isDark) Color.White else Color.Black
            // Dark: toned down with the near-black bar, a soft lift rather than a bright patch.
            "Subtle" -> Ink.text.copy(alpha = if (Ink.isDark) 0.05f else 0.07f)
            else -> Ink.text.copy(alpha = if (Ink.isDark) 0.09f else 0.11f)
        }

    private const val ICON_KEY = "navActiveIcon"
    val ICONS = listOf("Accent", "White")

    /** The chosen tab's icon strokes: the accent (default) or plain white (black in the light theme). */
    var icon by androidx.compose.runtime.mutableStateOf(com.torrentviewer.core.Kv.global(ICON_KEY)?.takeIf { it in ICONS } ?: "Accent")
        private set

    fun chooseIcon(s: String) {
        icon = s
        com.torrentviewer.core.Kv.setGlobal(ICON_KEY, s)
    }

    /** The icon on it: on the accent's own capsule always white; otherwise as chosen in [icon]. */
    val tint: Color get() = when {
        style == "Accent" -> Ink.onAccent
        style == "Mono" -> if (Ink.isDark) Color.Black else Color.White
        icon == "Accent" -> Ink.accent
        else -> Ink.text
    }
}

/**
 * The floating tab bar's surface (Settings → Appearance): "Frosted" (the app's grained colour, as it was), "Glass"
 * — what scrolls behind it blurred live and tinted, as Nuvio's bar — or "Gradient", the bar's face washed with the
 * accent, brightest along its top edge and fading down, as Discover's. The bar's shape stays the same either way.
 */
object NavGlass {
    private const val KEY = "navGlass"
    val CHOICES = listOf("Frosted", "Glass", "Gradient")
    var style by androidx.compose.runtime.mutableStateOf(com.torrentviewer.core.Kv.global(KEY)?.takeIf { it in CHOICES } ?: "Frosted")
        private set

    fun choose(s: String) {
        style = s
        com.torrentviewer.core.Kv.setGlobal(KEY, s)
    }

    val glass get() = style == "Glass"
    val gradient get() = style == "Gradient"
}

/**
 * The shared YouTube/Browser slot. When "Combine YouTube & Browser" is on (Settings → Appearance) the bar shows one
 * slot for the two; [slot] is the one it currently stands for. A long-press on it flips to [other]; moving to either
 * web tab by any route keeps [slot] in step through [show], so the icon always matches where you are. Remembered.
 */
object NavWebSlot {
    private const val KEY = "navWebSlot"
    var slot by androidx.compose.runtime.mutableStateOf(if (com.torrentviewer.core.Kv.global(KEY) == "BROWSER") Tab.BROWSER else Tab.YOUTUBE)
        private set

    /** The web tab the slot is not currently showing — what a long-press would switch to. */
    val other get() = if (slot == Tab.BROWSER) Tab.YOUTUBE else Tab.BROWSER

    /** Point the slot at a web tab (ignores any other tab), and remember it. */
    fun show(t: Tab) {
        if (t != Tab.YOUTUBE && t != Tab.BROWSER) return
        slot = t
        com.torrentviewer.core.Kv.setGlobal(KEY, t.name)
    }

    fun swap() = show(other)
}

object HeaderEdge {
    private const val KEY = "headerEdgeFade"
    var fade by androidx.compose.runtime.mutableStateOf(com.torrentviewer.core.Kv.global(KEY) == "1")
        private set

    fun choose(fade: Boolean) {
        this.fade = fade
        com.torrentviewer.core.Kv.setGlobal(KEY, if (fade) "1" else null)
    }
}


/**
 * A bare text input for a bar that is all one container (Tube's and the Browser's headers): no box of its own; where
 * it starts is shown by a blinking green cursor, before the placeholder until it's tapped, then the field's own.
 */
@Composable
fun BareInput(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Search,
    onFocus: (Boolean) -> Unit = {},
    onSubmit: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val blink = androidx.compose.animation.core.rememberInfiniteTransition(label = "cursor")
    val on by blink.animateFloat(
        1f, 0f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(530, easing = { if (it < 0.5f) 0f else 1f }), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "cursorAlpha",
    )
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            // A taller cursor (the owner's choice, as Grabber's), so it reads clearly in the address bar.
            if (!focused) Box(Modifier.width(2.dp).height(26.dp).graphicsLayer { alpha = on }.background(Ink.download))
            Text(placeholder, Modifier.padding(start = if (focused) 2.dp else 6.dp), style = Type.label.copy(color = Ink.faint, fontSize = 16.sp), maxLines = 1)
        }
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            // The live cursor follows the line height: a taller line makes a taller cursor (the owner's choice), centred.
            textStyle = Type.label.copy(fontSize = 16.sp, lineHeight = 28.sp, lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.None)),
            cursorBrush = SolidColor(Ink.download),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(onAny = { onSubmit() }),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) },
        )
    }
}

/**
 * A switch with its word before it ("Installed", "Subscribed"): the owner's choice over Remove / Uninstall / Subscribe
 * buttons — on is having it, off takes it away.
 */
@Composable
fun LabeledToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(15.dp)).toggleable(checked, remember { MutableInteractionSource() }, indication = null, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.padding(end = 10.dp), style = Type.label.copy(fontWeight = FontWeight.SemiBold, color = if (checked) Ink.text else Ink.muted))
        Toggle(checked, onChange)
    }
}


/**
 * A page's "nothing here" line: centred on an upright phone (the owner's choice), as [Note] elsewhere.
 */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    val centred = isPortraitPhone()
    Text(
        text, (if (centred) modifier.fillMaxWidth() else modifier),
        style = Type.body.copy(color = Ink.faint), textAlign = if (centred) TextAlign.Center else TextAlign.Start,
    )
}

/**
 * A spinner and what is being waited on, on one line: in the middle on an upright phone (the owner's rule for such
 * lines), from the start elsewhere. The season sheet's "Checking episodes", the packs' "Asking your addons…".
 */
@Composable
fun LoadingLine(text: String, modifier: Modifier = Modifier, spinner: Dp = 20.dp, style: androidx.compose.ui.text.TextStyle = Type.meta.copy(color = Ink.muted)) {
    Row(
        modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (isPortraitPhone()) Arrangement.Center else Arrangement.Start,
    ) {
        com.torrentviewer.core.Spinner(size = spinner)
        Text(text, Modifier.padding(start = 10.dp), style = style)
    }
}

/**
 * The line a long scan runs on, and the shape every such line in the app takes (the owner's rule): what is happening
 * hard against the left edge, its controls hard against the right, nothing in between. The spinner becomes a pause
 * mark while [paused] so the row still says what state it is in without words moving about.
 *
 * [onPause] is left out where a job can only be abandoned, not held; the ✕ is deliberately the larger of the two
 * because it is the one that ends everything, and it is the one a thumb reaches for in a hurry.
 */
@Composable
fun ScanLine(
    text: String,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    onPause: (() -> Unit)? = null,
    onStop: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            if (paused) Lc(R.drawable.ic_pause_bars, tint = Ink.faint, size = 20.dp) else Spinner(size = 28.dp)
            Text(text, Modifier.padding(start = 10.dp), style = Type.meta.copy(color = Ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            onPause?.let { hold ->
                Tap(hold, shape = RoundedCornerShape(6.dp)) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(if (paused) L.drawable.lucide_ic_play else R.drawable.ic_pause_bars, tint = Ink.text, size = 18.dp)
                        Text(if (paused) "  Resume" else "  Pause", style = Type.meta.copy(color = Ink.text))
                    }
                }
            }
            Tap(onStop, shape = CircleShape) { Lc(L.drawable.lucide_ic_x, Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), tint = Ink.muted, size = 28.dp) }
        }
    }
}

/**
 * A show's seasons as a row of choices: each one a rounded pill, the shape the sheet's reload wears — a faint wash of
 * the text colour, and the one you're on filled with [tint] under white words (the owner's ask). The pills part the
 * row themselves, so there are no dots between them. The row is a [SpreadRow], as every row of choices is: three or
 * more that fit are spread from edge to edge, so nothing is left over on the right (the owner's rule); one or two sit
 * from the left, where spreading a pair to the two edges reads as a mistake rather than a row; more than the width
 * holds and the row scrolls sideways at an even gap, since squeezing them would only cut the last ones off.
 */
/** 3 small mono dots starting at center; outer two stretch across 100% of the text width above and glide back. */
@Composable
private fun SeasonExpandDots(modifier: Modifier = Modifier, done: Boolean = false) {
    val dotSize = 5.dp
    val spread: Float
    val alphaOuter: Float
    val alphaMid: Float
    if (done) {
        spread = 1f
        alphaOuter = 0.85f
        alphaMid = 0.85f
    } else {
        val inf = rememberInfiniteTransition(label = "seasonPreload")
        spread = inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 720, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "seasonSpread",
        ).value
        val pulse = inf.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 720, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "seasonPulse",
        ).value
        alphaOuter = pulse
        alphaMid = (1.35f - pulse).coerceIn(0.35f, 1f)
    }
    val dotColor = Ink.text
    androidx.compose.foundation.Canvas(modifier.height(dotSize)) {
        val r = dotSize.toPx() / 2f
        val cy = size.height / 2f
        val cx = size.width / 2f
        val maxOff = (cx - r).coerceAtLeast(0f) * spread
        drawCircle(color = dotColor.copy(alpha = alphaOuter), radius = r, center = androidx.compose.ui.geometry.Offset(cx - maxOff, cy))
        drawCircle(color = dotColor.copy(alpha = alphaMid), radius = r, center = androidx.compose.ui.geometry.Offset(cx, cy))
        drawCircle(color = dotColor.copy(alpha = alphaOuter), radius = r, center = androidx.compose.ui.geometry.Offset(cx + maxOff, cy))
    }
}

/** Active-season indicator dot state: white (not loaded), green (fresh <5m), orange (stale 5–15m), red (expired or dead). */
enum class SeasonDotState { IDLE, FRESH, STALE, NEEDS_RELOAD }

@Composable
fun SeasonTabs(
    seasons: List<Int>, at: Int?, modifier: Modifier = Modifier,
    /** What fills the one you're on: the accent, or black/white with mono pills on. */
    tint: Color = Ink.pick,
    /** Season currently preloading all episode streams in the background (shows expanding mono dots under its text). */
    preloadingSeason: Int? = null,
    /** Cache freshness state per season for the active indicator dot. */
    seasonDotStates: Map<Int, SeasonDotState> = emptyMap(),
    /** Kept for compatibility with callers; dots now hide as soon as preload finishes. */
    preloadedSeasons: Set<Int> = emptySet(),
    /** Optional long-press callback (e.g. preload all episode links for that season). */
    onLongPick: ((Int) -> Unit)? = null,
    onPick: (Int) -> Unit,
) {
    val textMode = com.torrentviewer.core.SettingsStore.value.collectAsState().value.seasonTextTabs
    val words = Type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        seasons.forEach { s ->
            val on = s == at
            val isPreloading = preloadingSeason == s
            val dotColor = when (seasonDotStates[s] ?: SeasonDotState.IDLE) {
                SeasonDotState.IDLE -> Ink.text
                SeasonDotState.FRESH -> Color(0xFF22C55E)
                SeasonDotState.STALE -> Ink.accent
                SeasonDotState.NEEDS_RELOAD -> Color(0xFFEF4444)
            }
            if (textMode) {
                Tap(
                    { onPick(s) },
                    shape = RoundedCornerShape(4.dp),
                    onLongClick = onLongPick?.let { cb -> { cb(s) } },
                    longClickLabel = if (onLongPick != null) "Preload season $s streams" else null,
                ) {
                    Row(
                        Modifier.padding(end = 6.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (on) {
                            Box(
                                Modifier
                                    .padding(end = 6.dp, top = 7.dp)
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                        }
                        // Fixed-height slot below the text keeps the label on its exact baseline when dots appear.
                        Column(Modifier.width(IntrinsicSize.Max), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "Season $s",
                                style = Type.label.copy(
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 20.sp,
                                    color = if (on) Ink.text else Ink.text.copy(alpha = 0.55f),
                                ),
                                maxLines = 1,
                            )
                            Box(Modifier.fillMaxWidth().height(7.dp), contentAlignment = Alignment.BottomCenter) {
                                if (isPreloading) {
                                    SeasonExpandDots(Modifier.fillMaxWidth(), done = false)
                                }
                            }
                        }
                    }
                }
            } else {
                Tap(
                    { onPick(s) },
                    shape = PILL,
                    onLongClick = onLongPick?.let { cb -> { cb(s) } },
                    longClickLabel = if (onLongPick != null) "Preload season $s streams" else null,
                ) { pressed ->
                    Box(
                        // Frosted, as the app's other filled surfaces are: a flat white or black pill reads as a hole in
                        // the page (the owner's ask). Settings → Plain surfaces takes the grain off here too.
                        Modifier.background(if (on) tint else Ink.text.copy(alpha = if (pressed) 0.18f else 0.08f)).grain()
                            .height(32.dp).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.width(IntrinsicSize.Max).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            // Two digits, as an episode tag has them (S01E01): one shape for a season wherever it is named.
                            // One weight whether it is on or off (the owner's rule: an active button changes colour, not size).
                            Text("S%02d".format(s), style = words.copy(color = if (on) Ink.onPick else Ink.muted), maxLines = 1)
                            if (isPreloading) {
                                SeasonExpandDots(
                                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 2.dp),
                                    done = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    SpreadRow(modifier, min = if (textMode) 14.dp else 10.dp, content = content)
}

/**
 * A line that folds the thing under it away: its mark and words hard against the left, a chevron hard against the
 * right, and nothing behind them. It was a filled button across the width (the owner's ask to change it) — a button
 * that size reads as the thing to press, and what it does is only show or hide what is already there. This is the
 * shape every show-and-hide line in the app takes.
 */
@Composable
fun RevealLine(text: String, @DrawableRes icon: Int, open: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    Tap(onToggle, modifier.fillMaxWidth(), RoundedCornerShape(6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
                Lc(icon, tint = Ink.muted, size = 20.dp)
                Text(text, Modifier.padding(start = 10.dp), style = Type.label.copy(color = Ink.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Lc(if (open) L.drawable.lucide_ic_chevron_up else L.drawable.lucide_ic_chevron_down, tint = Ink.muted, size = 22.dp)
        }
    }
}

/**
 * [ScanLine]'s twin before anything has been asked for: what a tap would go and look for on the left, the button that
 * starts it on the right. No batch sheet searches on its own any more (the owner's rule) — a list of shows is hundreds
 * of searches, and a sheet opened while still making up your mind should cost nothing.
 */
@Composable
fun StartScanLine(text: String, modifier: Modifier = Modifier, onStart: () -> Unit) {
    Row(
        modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            Lc(L.drawable.lucide_ic_search, tint = Ink.download, size = 20.dp)
            Text(text, Modifier.padding(start = 10.dp), style = Type.meta.copy(color = Ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Tap(onStart, shape = RoundedCornerShape(6.dp)) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Lc(L.drawable.lucide_ic_play, tint = Ink.download, size = 20.dp)
                Text("  Start", style = Type.meta.copy(color = Ink.download, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

/**
 * A page's top with a back button: the button on the left, the [title] (and a [subtitle] under it) beside it — in the
 * middle of the screen on an upright phone (the owner's rule for every titled page), from the left elsewhere. Space
 * the button's width is kept on the right so "the middle" is the screen's, unless [trailing] fills it.
 */
@Composable
fun BackTitle(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val centred = isPortraitPhone()
    val align = if (centred) TextAlign.Center else TextAlign.Start
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(L.drawable.lucide_ic_chevron_left, onBack)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
            Text(title, style = Type.title.copy(fontWeight = FontWeight.Bold), textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = Type.meta.copy(color = Ink.faint), textAlign = align, maxLines = 2) }
        }
        if (trailing != null) trailing() else if (centred) Spacer(Modifier.width(40.dp))
    }
}


/**
 * Room under the last thing on a page, before the tab bar. The floating pill overlays the page, so its content has to
 * scroll up clear of it; the flat bar sits in its own row below the content, so there it needs only a little breathing
 * room. One value, read by every page, so the gap stays consistent and halves in flat-bar mode (the owner's ask).
 *
 * Gradient counts as an overlay whichever way the floating toggle is set: it has no bar of its own, so even "fixed" it's
 * drawn over the page rather than in a row under it. On 36dp the last rows of a list sat under the icons with no way to
 * reach them (the owner couldn't tap the foot of the downloads list), so it takes the overlay's full clearance.
 */
val NAV_CLEARANCE: androidx.compose.ui.unit.Dp
    @Composable get() { val s = com.torrentviewer.core.SettingsStore.value.collectAsState().value; return if (s.navStyle == "pill" || s.navStyle == "capsule" || s.navStyle == "split" || s.navStyle == "split_sources" || NavGlass.gradient) 136.dp else 36.dp }

/**
 * How tall the tab bar actually is, system bars included, reported by whichever bar is drawing ([measuredBy]).
 * Anything floating over a page — the sources filter pill — sits on this rather than on a guess per nav mode: the
 * flat bar, the flat bar with labels, the two-row panel, the floating pill and Gradient are all different heights,
 * and a number worked out for one of them lands inside another (the owner caught the pill sitting in the nav pill).
 *
 * It keeps the last height while the bar is hidden by a scroll, so nothing floating over the page jumps as the bar
 * slides away. The 64 dp it starts at is the plain flat bar's, for the frame before the first bar has measured.
 */
object NavBar {
    var height by mutableStateOf(64.dp)
        private set

    /**
     * Whether the tab bar is on screen this moment. The floating pill slides away down the page and back on the way
     * up; the flat bar never leaves. Anything resting on the bar reads this so it travels with it instead of being
     * left hovering over the page when the bar has gone.
     */
    var shown by mutableStateOf(true)
    var docked by mutableStateOf(false)

    /** A layout with no bar along the foot at all — the wide screens' side rail — so nothing has its height to clear. */
    fun noBottomBar() {
        height = 0.dp
    }

    /**
     * Put on a tab bar's outermost modifier, so its real height is what everything else lines up against.
     * [less] takes off a part of the node that isn't bar to look at: Gradient's run-up of fade above its icons is
     * transparent, and counting it would push anything floating over the page far higher than the icons it clears.
     */
    @Composable
    fun Modifier.measuredBy(less: Dp = 0.dp): Modifier {
        val density = LocalDensity.current
        return onSizeChanged { with(density) { height = (it.height.toDp() - less).coerceAtLeast(0.dp) } }
    }
}

/**
 * Text whose "→" — a way through the app, "Settings → Leave out" — is drawn as Lucide's chevron at the words' size and
 * colour, in place of the font's arrow (the owner's choice: the arrow looked gimmicky). Plain [Text] otherwise.
 */
@Composable
fun PathText(
    text: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = Type.body,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    if ('→' !in text) return Text(text, modifier, style = style, textAlign = textAlign, maxLines = maxLines, overflow = overflow)
    val parts = text.split('→')
    val built = androidx.compose.ui.text.buildAnnotatedString {
        parts.forEachIndexed { i, part ->
            val piece = (if (i > 0) part.trimStart() else part).let { if (i < parts.lastIndex) it.trimEnd() else it }
            if (i > 0) appendInlineContent(CHEVRON, "›")
            append(piece)
        }
    }
    val size = style.fontSize.takeIf { it.isSp } ?: 14.sp
    val tint = style.color.takeOrElse { Ink.text }
    val inline = mapOf(
        CHEVRON to androidx.compose.foundation.text.InlineTextContent(
            androidx.compose.ui.text.Placeholder(size * 1.5f, size * 1.2f, androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter),
        ) {
            androidx.compose.material3.Icon(
                androidx.compose.ui.res.painterResource(L.drawable.lucide_ic_chevron_right), null,
                Modifier.fillMaxSize().padding(horizontal = 1.dp), tint = tint,
            )
        },
    )
    Text(built, modifier, style = style, textAlign = textAlign, maxLines = maxLines, overflow = overflow, inlineContent = inline)
}

private const val CHEVRON = "chevron"
