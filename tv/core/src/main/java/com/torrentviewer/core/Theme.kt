package com.torrentviewer.core

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.zIndex
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.composables.icons.lucide.R as L

/**
 * Near-black page, one red, white focus. The artwork carries the colour. The phone may
 * switch to a light page ([use]); the colours are snapshot state, so what reads them
 * redraws with the switch. The TV never leaves dark.
 */
object Ink {
    private class Palette(
        val bg: Color, val surface: Color, val surface2: Color, val stroke: Color,
        val text: Color, val muted: Color, val faint: Color, val good: Color, val warn: Color, val danger: Color,
    )

    private val DARK = Palette(
        Color(0xFF0A0A0A), Color(0xFF181818), Color(0xFF262626), Color(0xFF333333),
        // Errors in the same deep red as the buttons (the owner's choice).
        // One green throughout the app (the owner's choice): the downloads' dark green, not a bright one beside it.
        Color(0xFFFFFFFF), Color(0xFFB3B3B3), Color(0xFF7A7A7A), Color(0xFF1E9E52), Color(0xFFFFB340), Color(0xFF781317),
    )
    private val AMOLED = Palette(
        Color(0xFF000000), Color(0xFF080808), Color(0xFF121212), Color(0xFF1E1E1E),
        Color(0xFFFFFFFF), Color(0xFFCCCCCC), Color(0xFF888888), Color(0xFF1E9E52), Color(0xFFFFB340), Color(0xFF781317),
    )
    private val LIGHT = Palette(
        // A warm paper page, as the Grabber app's light theme (the owner's choice: less white); cards and sheets white on it.
        Color(0xFFEAE5DF), Color(0xFFFFFFFF), Color(0xFFE0D9D2), Color(0xFFDDD5CE),
        Color(0xFF141414), Color(0xFF575757), Color(0xFF8A8A8A), Color(0xFF13703A), Color(0xFFB26A00), Color(0xFF781317),
    )
    private var p by mutableStateOf(DARK)

    val isDark get() = p === DARK || p === AMOLED
    val isAmoled get() = p === AMOLED
    fun use(dark: Boolean, amoled: Boolean = false) {
        p = if (!dark) LIGHT else if (amoled) AMOLED else DARK
    }

    val bg get() = p.bg
    val surface get() = p.surface
    val surface2 get() = p.surface2
    val stroke get() = p.stroke
    val text get() = p.text
    val muted get() = p.muted
    val faint get() = p.faint
    val good get() = p.good
    val warn get() = p.warn
    val danger get() = p.danger
    /** Netflix's red, lit for a TV across the room; an app may set its own before it composes (the phone's is deeper). */
    var accent by mutableStateOf(Color(0xFFE50914))
    /** Words and icons on [accent]: white, or near-black on a light shade (White, Sand). */
    val onAccent get() = if (readsDark(accent.toArgb().toLong() and 0xFFFFFFFFL)) Color(0xFF141414) else Color.White
    val imdb = Color(0xFFF5C518)
    /** The phone's spinners are the downloads' green (an app may switch it on before it composes); the TV's stay red. */
    var greenSpinner by mutableStateOf(false)
    /** Plain surfaces (Settings → Appearance, the owner's choice): the same colours, without the frosted grain over them. */
    var plain by mutableStateOf(false)
    /** Active Spotify-style multi-color background gradient preset ("" = off). */
    var bgGradient by mutableStateOf("")
    /**
     * Mono pills (Settings → Appearance, the owner's choice): the small chosen things — pills, tabs, resolution rows —
     * drop the accent for plain black and white. The phone sets it; the TV leaves it off and is unchanged.
     */
    var mono by mutableStateOf(false)
    /**
     * What fills the chosen one of a row of small choices: the accent, or, with [mono] on, the opposite of the page —
     * near-white on the dark page, near-black on the light one ([monoPick]), so it reads either way. Big buttons
     * (Play, Watch) keep [accent] whatever this says: the owner wants Play red even in mono.
     */
    val pick get() = if (mono) Color(monoPick(isDark)) else accent
    /** Words and icons on [pick], the way [onAccent] does it for the accent. */
    val onPick get() = if (readsDark(pick.toArgb().toLong() and 0xFFFFFFFFL)) Color(0xFF141414) else Color.White
    /** Every download button's colour: a dark green, deep enough to read on either page. */
    val download get() = if (isDark) Color(0xFF1E9E52) else Color(0xFF13703A)
    val focus = Color.White
}

/**
 * The shades the phone's main buttons (Play, Watch…) and highlights may take, chosen in Settings → Appearance, by
 * name: mostly muted, deep enough for white words; the light ones (Sand, White) take dark words ([Ink.onAccent]).
 * The first is the default red.
 */
val ACCENT_SHADES: List<Pair<String, Long>> = listOf(
    // The update card's deep red (the owner's choice): the old red darkened by a third.
    "Red" to 0xFF781317,
    "Deep Orange" to 0xFFD84315,
    "Amber" to 0xFFC77700,
    "Teal" to 0xFF00897B,
    "Rust" to 0xFF9A4A2E,
    "Dusty Rose" to 0xFF9A6B72,
    "Olive" to 0xFF6B6E3A,
    "Sage" to 0xFF6E8B74,
    "Slate" to 0xFF4A5D6E,
    "Grey" to 0xFF5F6368,
    "Sand" to 0xFFC8B89A,
    "White" to 0xFFECECEC,
)

/**
 * Whether words on [argb] should be dark rather than white: a light shade (White, Sand) would swallow white words.
 * By the colour's relative luminance, as WCAG counts it.
 */
fun readsDark(argb: Long): Boolean {
    fun lin(c: Long): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
    val l = 0.2126 * lin(argb shr 16 and 0xFF) + 0.7152 * lin(argb shr 8 and 0xFF) + 0.0722 * lin(argb and 0xFF)
    return l > 0.4
}

/**
 * [Ink.pick]'s colour with mono pills on: the opposite of the page the viewer is reading — the near-white of the
 * "White" shade on a dark page, the near-black of the light page's words on a light one. Not pure #FFFFFF or
 * #000000: those glare against a near-black page and a warm paper one, where these sit with the rest of the app.
 */
fun monoPick(dark: Boolean): Long = if (dark) 0xFFECECEC else 0xFF141414

/** [ACCENT_SHADES]' colour for [name], the red for anything unknown (a setting from a later build). */
fun accentShade(name: String): Long = ACCENT_SHADES.firstOrNull { it.first == name }?.second ?: ACCENT_SHADES.first().second

@OptIn(ExperimentalTextApi::class)
private fun flex(weight: Int) = Font(
    R.font.google_sans_flex,
    FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Sans = FontFamily(flex(400), flex(500), flex(600), flex(700), flex(800))

/**
 * Sized for the 960×540dp canvas a television reports, nudged up for ten feet. Getters,
 * not values, so each style picks up the palette in use when it is read.
 */
object Type {
    val hero get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-1).sp, color = Ink.text)
    val display get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.5).sp, color = Ink.text)
    val title get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp, color = Ink.text)
    val body get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp, color = Ink.muted)
    val label get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp, color = Ink.text)
    val meta get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, color = Ink.muted)
    val overline get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.4.sp, color = Ink.faint)
}

object Motion {
    fun <T> spatial(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.85f, stiffness = 600f)
    fun <T> effects(): FiniteAnimationSpec<T> = tween(180)
}

@Composable
fun Lc(@DrawableRes icon: Int, modifier: Modifier = Modifier, tint: Color = Ink.text, size: Dp = 20.dp) =
    Icon(painterResource(icon), null, modifier.size(size).offset(y = 0.5.dp), tint = tint)

private val ART_HEADERS = NetworkHeaders.Builder().set("User-Agent", "WatchlyTV/2").build()

/** How long a picture fades in. The TV sets 0: each fading card is a redraw per frame, a row at a time. */
var ArtFadeMs = 300

/** A network image over a placeholder tinted from the name. */
@Composable
/** [fill]: a placeholder under the picture — skipped where the picture covers it anyway and the fill is pure GPU cost. */
fun Artwork(url: String?, name: String, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, fill: Boolean = true, fallback: String? = null, colorFilter: androidx.compose.ui.graphics.ColorFilter? = null) {
    val hue = remember(name) { hueOf(name).toFloat() }
    // The placeholder is a painter Coil draws only until the picture lands, not a fill
    // that stays painted underneath it forever after.
    Box(modifier.then(if (url == null) Modifier.background(Color.hsv(hue, 0.45f, 0.28f)) else Modifier)) {
        if (url != null) {
            val context = LocalContext.current
            // Episode stills 404 for much of anime: then the title's own art.
            var src by remember(url) { mutableStateOf(url) }
            AsyncImage(
                // Wikimedia answers OkHttp's own User-Agent with 403: without this, no cast photo loads.
                model = remember(src) { ImageRequest.Builder(context).data(src).httpHeaders(ART_HEADERS).crossfade(ArtFadeMs).build() },
                onError = { if (fallback != null && src != fallback) src = fallback },
                placeholder = if (fill) remember { ColorPainter(Ink.surface) } else null,
                contentDescription = name,
                contentScale = scale,
                colorFilter = colorFilter,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                name,
                Modifier.align(Alignment.BottomStart).padding(10.dp),
                // On the dark tint, whatever the page's palette.
                style = Type.label.copy(fontWeight = FontWeight.Bold, color = Color.White),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The IMDb rating on a poster: on art, so white on a dark plate in either theme. */
@Composable
fun ImdbMark(rating: String, modifier: Modifier = Modifier) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(50)
    // Wrapped: some parents hand their children their own size as a minimum, and the plate would cover the poster.
    Row(modifier.wrapContentSize(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.72f), shape).padding(end = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "IMDb",
            Modifier.background(Ink.imdb, shape).padding(horizontal = 6.dp, vertical = 1.dp),
            style = Type.meta.copy(color = Color.Black, fontSize = 9.sp, fontWeight = FontWeight.Black),
        )
        Text(rating, Modifier.padding(start = 4.dp), style = Type.meta.copy(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold))
    }
}

/** The film's age rating, as a small outlined mark. */
@Composable
fun CertificateBadge(certificate: String, modifier: Modifier = Modifier) {
    Text(
        certificate,
        modifier.border(1.dp, Ink.muted, androidx.compose.foundation.shape.RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp),
        style = Type.meta.copy(color = Ink.muted, fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
    )
}

/** A film seen through: here, on [at], or on an account, where the day isn't known. */
@Composable
fun WatchedBadge(at: Long?, modifier: Modifier = Modifier) {
    val date = at?.let { java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(it)) }
    Row(
        // Squared off a notch, as the phone's pills are (the owner's choice), not a full half-circle at each end.
        modifier.clip(RoundedCornerShape(10.dp)).background(Ink.good.copy(alpha = 0.14f)).padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The page's colour on the green: white was lost on the bright green of the dark theme.
        Box(Modifier.size(20.dp).clip(CircleShape).background(Ink.good), contentAlignment = Alignment.Center) {
            Lc(L.drawable.lucide_ic_check, tint = Ink.bg, size = 13.dp)
        }
        Text("Watched", Modifier.padding(start = 7.dp), style = Type.meta.copy(color = Ink.good, fontWeight = FontWeight.SemiBold))
        date?.let { Text("  ·  $it", style = Type.meta.copy(color = Ink.text.copy(alpha = 0.7f))) }
    }
}

/** The film's title logo when Cinemeta has one — the premium look — else the name set large. */
@Composable
fun TitleMark(title: Title, modifier: Modifier = Modifier, maxHeight: Dp = 110.dp, style: TextStyle = Type.hero, centred: Boolean = false) {
    var failed by remember(title.logo) { mutableStateOf(title.logo == null) }
    if (!failed) {
        val context = LocalContext.current
        AsyncImage(
            model = remember(title.logo) { ImageRequest.Builder(context).data(title.logo).crossfade(250).build() },
            contentDescription = title.title,
            contentScale = ContentScale.Fit,
            // The TV's hero lines it up on the left; the phone's centres it under the art.
            alignment = if (centred) Alignment.Center else Alignment.CenterStart,
            onError = { failed = true },
            modifier = modifier.height(maxHeight).fillMaxWidth(),
        )
    } else {
        Text(
            title.title, modifier, style = if (centred) style.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center) else style,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ImdbBadge(rating: String, onDark: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "IMDb",
            Modifier.clip(RoundedCornerShape(50)).background(Ink.imdb).padding(horizontal = 8.dp, vertical = 2.dp),
            style = Type.overline.copy(color = Color.Black, fontWeight = FontWeight.Black, letterSpacing = 0.sp, fontSize = 11.sp),
        )
        Spacer(Modifier.width(6.dp))
        // [onDark]: the rating sits over a dark hero shade, so it's white rather than the page's ink.
        Text(rating, style = Type.meta.copy(color = if (onDark) Color.White else Ink.text, fontWeight = FontWeight.SemiBold))
    }
}

/**
 * Year · runtime · genres, dot-separated, with the rating badge first. Too long for the
 * width, it carries whole facts onto the next line — never half a word.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Facts(title: Title, modifier: Modifier = Modifier, centred: Boolean = false, release: String? = null, onDark: Boolean = false) {
    // [onDark]: the facts sit over a dark hero shade (a black-gradient hero), so they're white in every theme rather
    // than the page's ink, which would vanish on the shade in light mode. Default off keeps the on-page look elsewhere.
    val factColor = if (onDark) Color.White.copy(alpha = 0.9f) else Ink.text.copy(alpha = 0.85f)
    // [release]: whether a film is out at home or still in cinemas, on a line of its own under the facts.
    Column(modifier, horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
        // [centred]: each line in the middle when it wraps (the phone's centred headers), rather than from the left.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = if (centred) Arrangement.Center else Arrangement.Start, verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            title.rating?.let {
                Row(Modifier.align(Alignment.CenterVertically).padding(end = 14.dp)) { ImdbBadge(it, onDark = onDark) }
            }
            title.facts().forEachIndexed { i, fact ->
                Text(
                    (if (i > 0) "  •  " else "") + fact,
                    Modifier.align(Alignment.CenterVertically),
                    style = Type.meta.copy(color = factColor),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        release?.let {
            Text(
                it,
                Modifier.padding(top = 6.dp),
                style = Type.meta.copy(color = factColor),
                textAlign = if (centred) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
            )
        }
    }
}

/** A thin bar for how far through something is. */
@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier, height: Dp = 3.dp, color: Color = Ink.accent, track: Color = Color.White.copy(alpha = 0.25f)) {
    Box(modifier.fillMaxWidth().height(height).background(track)) {
        // NaN (nothing known yet: 0 of 0 bytes) gets past coerceIn and crashes the layout: an empty line instead.
        Box(Modifier.fillMaxWidth(if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)).height(height).background(color))
    }
}

/**
 * Fades artwork into the page, bottom and left, the way a hero sits — drawn over the
 * picture only, and each fade only across the part where it is not yet transparent.
 * Full-screen scrim layers cost this TV's GPU more than the picture itself.
 */
fun Modifier.heroScrims(): Modifier = drawWithContent {
    drawContent()
    val left = size.width * 0.55f
    drawRect(
        Brush.horizontalGradient(0f to Ink.bg, 0.25f to Ink.bg.copy(alpha = 0.85f), 1f to Color.Transparent, endX = left),
        size = Size(left, size.height),
    )
    val top = size.height * 0.45f
    drawRect(
        Brush.verticalGradient(0f to Color.Transparent, 1f to Ink.bg, startY = top, endY = size.height),
        topLeft = androidx.compose.ui.geometry.Offset(0f, top),
        size = Size(size.width, size.height - top),
    )
}

/**
 * A grainy gradient — a loud surface: [colors] (base, middle, glow) as a radial glow from
 * ([cx], [cy]), fractions of the size, with film grain in it. Warmer and quieter than a
 * glossy linear gradient. From the PDF app's Kit.kt, with the grain under the content
 * here, so text stays crisp and artwork clean.
 */
fun Modifier.glow(colors: List<Color>, cx: Float, cy: Float) = drawBehind {
    drawRect(colors[0])
    drawRect(Brush.radialGradient(listOf(colors[2], colors[1], colors[0]), androidx.compose.ui.geometry.Offset(size.width * cx, size.height * cy), size.maxDimension * 0.95f))
    drawRect(grainBrush)
}

/** Film grain on a surface, under its content: after `.background(…)`. */
val BG_GRADIENTS = listOf("Sunset", "Ocean", "Aurora", "Berry", "Tropical", "Neon", "Solar")

/** Returns the full-opacity 3-colour swatch for a gradient preset (used in settings circles). */
fun bgGradientSwatch(name: String): List<Color>? = when (name) {
    "Sunset" -> listOf(Color(0xFFFF5E3A), Color(0xFFE040FB), Color(0xFFFFB800))
    "Ocean" -> listOf(Color(0xFF00B4FF), Color(0xFF5B5CE6), Color(0xFF00E5B8))
    "Aurora" -> listOf(Color(0xFF00E676), Color(0xFF2979FF), Color(0xFFB388FF))
    "Berry" -> listOf(Color(0xFFFF2D87), Color(0xFF7C4DFF), Color(0xFFFF5252))
    "Tropical" -> listOf(Color(0xFF00F5D4), Color(0xFFFF6D00), Color(0xFFFEE440))
    "Neon" -> listOf(Color(0xFFFF00A8), Color(0xFF00E5FF), Color(0xFF7B2FF7))
    "Solar" -> listOf(Color(0xFFFF3D00), Color(0xFFFFEA00), Color(0xFFFF1744))
    else -> null
}

/** Returns the 3 vibrant ambient gradient colors (top-left, mid, lower wash) for a preset and theme. */
fun bgGradientColors(name: String, dark: Boolean): List<Color>? {
    val cols = bgGradientSwatch(name) ?: return null
    val a1 = if (dark) 0.07f else 0.06f
    val a2 = if (dark) 0.04f else 0.03f
    val a3 = if (dark) 0.02f else 0.02f
    return listOf(cols[0].copy(alpha = a1), cols[1].copy(alpha = a2), cols[2].copy(alpha = a3))
}

/** Film grain on a surface, under its content: after `.background(…)`. */
fun Modifier.grain() = if (Ink.plain) this else drawBehind { drawRect(grainBrush) }

/** Spotify-style multi-colour ambient gradient for poster-holding pages only (never Settings or sheets). */
fun Modifier.posterGradient() = if (Ink.bgGradient.isEmpty()) this else drawBehind {
    bgGradientColors(Ink.bgGradient, Ink.isDark)?.let { cols ->
        drawRect(Brush.verticalGradient(listOf(cols[0], cols[1], Color.Transparent), startY = 0f, endY = size.height * 0.72f))
        drawRect(
            Brush.radialGradient(
                listOf(cols[0].copy(alpha = cols[0].alpha * 0.45f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.12f, size.height * 0.08f),
                radius = size.maxDimension * 0.65f,
            ),
        )
        drawRect(
            Brush.radialGradient(
                listOf(cols[2], Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.92f, size.height * 0.34f),
                radius = size.maxDimension * 0.58f,
            ),
        )
    }
}

/** [glow]'s colours for the accent: a deep base, the red itself, and a warm light rising in it. */
fun accentGlow() = listOf(
    androidx.compose.ui.graphics.lerp(Ink.accent, Color.Black, 0.45f),
    Ink.accent,
    androidx.compose.ui.graphics.lerp(Ink.accent, Color(0xFFFF8A4C), 0.6f),
)

/** Fine black-and-white noise, at most 22/255 opaque, tiled. */
private val grainBrush: androidx.compose.ui.graphics.ShaderBrush by lazy {
    val n = 192
    val r = kotlin.random.Random(42)
    val px = IntArray(n * n) {
        val v = if (r.nextBoolean()) 255 else 0
        android.graphics.Color.argb(r.nextInt(0, 22), v, v, v)
    }
    androidx.compose.ui.graphics.ShaderBrush(
        androidx.compose.ui.graphics.ImageShader(
            android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap(),
            androidx.compose.ui.graphics.TileMode.Repeated,
            androidx.compose.ui.graphics.TileMode.Repeated,
        ),
    )
}

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 56.dp, color: Color = if (Ink.isDark) Color.White else Ink.text) {
    val dot = (size * 0.16f).coerceIn(3.dp, 9.dp)
    val gap = (dot * 0.95f).coerceIn(2.dp, 9.dp)
    val bounce = dot * 0.85f
    val glide = rememberInfiniteTransition(label = "spinnerDots")
    val phase by glide.animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "phase",
    )
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { i ->
                val t = ((phase - i / 3f) % 1f + 1f) % 1f
                val lift = kotlin.math.sin((t * 2 * Math.PI).toFloat()).coerceAtLeast(0f)
                Box(
                    Modifier
                        .size(dot)
                        .graphicsLayer { translationY = -lift * bounce.toPx() }
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.35f + 0.65f * lift)),
                )
            }
        }
    }
}

/** Quiet text that says why a section is empty. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = Type.body.copy(color = Ink.faint))

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(bottom = 12.dp), style = Type.title.copy(fontWeight = FontWeight.Bold))

fun colorOf(hex: String): Color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Ink.surface2)

/**
 * The panel's highest mode up to 120Hz at the current resolution. Without it Android keeps an
 * app at 60Hz on most phones and TVs, whatever the screen can do. Call again on resume.
 */
fun android.app.Activity.preferHighRefreshRate() {
    runCatching {
        @Suppress("DEPRECATION")
        val display = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) display ?: return else windowManager.defaultDisplay
        val current = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight && it.refreshRate <= 120.5f }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }
}
