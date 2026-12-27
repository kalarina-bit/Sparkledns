package cc.skysparkle.sparkledns

import androidx.annotation.FontRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow

// Colors of the light and the dark theme: cold sea water, ink, and amber for everything the app
// has caught. Amber always means "blocked" or "protected"; buttons stay ink, so the two never mix.
@Immutable
internal class Tones(
    val dark: Boolean,
    val bg: Color,
    val card: Color,
    val cardHigh: Color,
    val line: Color,
    val track: Color,
    val bar: Color,
    val fg: Color,
    val fg2: Color,
    val fg3: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentInk: Color,
    val amber: Color,
    val amberSoft: Color,
    val amberInk: Color,
    val onAmber: Color,
    val good: Color,
    val warn: Color,
    val bad: Color,
    val nav: Color,
    val shares: List<Color>,
)

internal val DarkTones = Tones(
    dark = true,
    bg = Color(0xFF07161B),
    card = Color(0xFF0E242B),
    cardHigh = Color(0xFF16323A),
    line = Color(0xFF1B353D),
    track = Color(0xFF2B4B55),
    bar = Color(0xFF416370),
    fg = Color(0xFFEAF2F3),
    fg2 = Color(0xFFB4C5C9),
    fg3 = Color(0xFF8BA0A6),
    accent = Color(0xFFEAF2F3),
    accentSoft = Color(0x1FEAF2F3),
    accentInk = Color(0xFF07161B),
    amber = Color(0xFFFFB224),
    amberSoft = Color(0x26FFB224),
    amberInk = Color(0xFFFFC75C),
    onAmber = Color(0xFF2B1700),
    good = Color(0xFF69D0A4),
    warn = Color(0xFFF3A36B),
    bad = Color(0xFFF58D82),
    nav = Color(0xF2132D35),
    shares = listOf(Color(0xFFEAF2F3), Color(0xFF8FB3BC), Color(0xFF5A8591), Color(0xFF3A606B)),
)

internal val LightTones = Tones(
    dark = false,
    bg = Color(0xFFECF1F2),
    card = Color(0xFFFFFFFF),
    cardHigh = Color(0xFFF4F7F8),
    line = Color(0xFFDDE5E7),
    track = Color(0xFFC5D1D5),
    bar = Color(0xFFA5B7BC),
    fg = Color(0xFF0C2228),
    fg2 = Color(0xFF3A5159),
    fg3 = Color(0xFF546A72),
    accent = Color(0xFF0C2228),
    accentSoft = Color(0x140C2228),
    accentInk = Color(0xFFFFFFFF),
    amber = Color(0xFFF5A300),
    amberSoft = Color(0xFFFFEDC2),
    amberInk = Color(0xFF7A4A00),
    onAmber = Color(0xFF2B1700),
    good = Color(0xFF11704C),
    warn = Color(0xFF96480A),
    bad = Color(0xFFC03326),
    nav = Color(0xF7FFFFFF),
    shares = listOf(Color(0xFF0C2228), Color(0xFF3F6A77), Color(0xFF7FA3AE), Color(0xFFB3C9CF)),
)

// The colors in use. Reads are tracked by Compose, so switching the theme repaints every screen.
object Palette {
    internal var tones by mutableStateOf(DarkTones)

    val Bg get() = tones.bg
    val Card get() = tones.card
    val CardHigh get() = tones.cardHigh
    val Line get() = tones.line
    val Track get() = tones.track
    val Bar get() = tones.bar
    val Fg get() = tones.fg
    val Fg2 get() = tones.fg2
    val Fg3 get() = tones.fg3
    val Accent get() = tones.accent
    val AccentSoft get() = tones.accentSoft
    val AccentInk get() = tones.accentInk

    // Fill, soft background and text of what the app has caught
    val Amber get() = tones.amber
    val AmberSoft get() = tones.amberSoft
    val Blocked get() = tones.amberInk
    val OnAmber get() = tones.onAmber

    val Good get() = tones.good
    val Warn get() = tones.warn
    val Bad get() = tones.bad
    val Nav get() = tones.nav
    val NavIcon get() = tones.fg3
}

enum class AppTheme(@StringRes val label: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark);

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        // Read from the settings when the activity starts, changed on the Settings screen
        val current = MutableStateFlow(SYSTEM)
    }
}

private fun Tones.colorScheme(): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = accentInk,
        primaryContainer = cardHigh,
        onPrimaryContainer = accent,
        secondary = accent,
        onSecondary = accentInk,
        secondaryContainer = cardHigh,
        onSecondaryContainer = accent,
        background = bg,
        onBackground = fg,
        surface = bg,
        onSurface = fg,
        surfaceVariant = card,
        onSurfaceVariant = fg2,
        surfaceTint = accent,
        surfaceContainerLowest = bg,
        surfaceContainerLow = card,
        surfaceContainer = if (dark) cardHigh else card,
        surfaceContainerHigh = cardHigh,
        surfaceContainerHighest = card,
        outline = track,
        outlineVariant = track,
        error = bad,
        onError = accentInk,
        errorContainer = bad.copy(alpha = 0.14f).compositeOver(card),
        onErrorContainer = fg,
    )
}

// The fonts of skysparkle.cc: Geologica for headings and big numbers, Onest for the rest.
// Both have Latin and Cyrillic; Japanese and Chinese come from the system.
@OptIn(ExperimentalTextApi::class)
private fun family(@FontRes font: Int, vararg weights: Int) = FontFamily(
    weights.map { Font(font, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

val DisplayFont = family(R.font.geologica, 500, 600, 700)
private val BodyFont = family(R.font.onest, 400, 500, 600, 700)

private val AppTypography = Typography().run {
    fun TextStyle.body() = copy(fontFamily = BodyFont, letterSpacing = 0.sp)
    fun TextStyle.display() = copy(fontFamily = DisplayFont, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.02).em)
    Typography(
        displayLarge = displayLarge.display(),
        displayMedium = displayMedium.display(),
        displaySmall = displaySmall.display(),
        headlineLarge = headlineLarge.display(),
        headlineMedium = headlineMedium.display(),
        headlineSmall = headlineSmall.display(),
        titleLarge = titleLarge.display(),
        titleMedium = titleMedium.body(),
        titleSmall = titleSmall.body(),
        bodyLarge = bodyLarge.body(),
        bodyMedium = bodyMedium.body(),
        bodySmall = bodySmall.body(),
        labelLarge = labelLarge.body(),
        labelMedium = labelMedium.body(),
        labelSmall = labelSmall.body(),
    )
}

@Composable
fun SkysparkleTheme(dark: Boolean, content: @Composable () -> Unit) {
    val tones = if (dark) DarkTones else LightTones
    // Before anything below reads a color, so the first frame already has the right ones
    remember(tones) { tones.also { Palette.tones = it } }
    MaterialTheme(colorScheme = remember(tones) { tones.colorScheme() }, typography = AppTypography) {
        // There is no Surface at the root, so text and icons without an explicit color would fall
        // back to black and disappear on the dark background
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
    }
}

val CardShape = RoundedCornerShape(20.dp)

// On tablets content stays this wide and sits in the middle, so rows do not stretch across the screen
val MaxContentWidth = 560.dp

// From this width Home and Activity show two columns side by side
val WideLayoutWidth = 840.dp
val MaxWideContentWidth = 1040.dp

// Size of the app window in dp
@Composable
fun windowWidth(): Dp = LocalConfiguration.current.screenWidthDp.dp

@Composable
fun windowHeight(): Dp = LocalConfiguration.current.screenHeightDp.dp

// Side padding that keeps content at most [max] wide and at least [min] away from the edges
fun sidePadding(available: Dp, max: Dp = MaxContentWidth, min: Dp = 20.dp): Dp =
    maxOf(min, (available - max) / 2)

fun Modifier.appCard(): Modifier = clip(CardShape).background(Palette.Card)

@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = appSwitchColors(),
    )
}

@Composable
private fun appSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Palette.AccentInk,
    checkedTrackColor = Palette.Accent,
    checkedBorderColor = Palette.Accent,
    uncheckedThumbColor = Palette.Card,
    uncheckedTrackColor = Palette.Track,
    uncheckedBorderColor = Palette.Track,
)

// Big bold title of a main tab
@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        color = Palette.Fg,
        fontFamily = DisplayFont,
        fontSize = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.03).em,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
        color = Palette.Fg2,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

// Back arrow and title of a page opened from a tab
@Composable
fun PageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back), tint = Palette.Fg)
        }
        Text(
            title,
            modifier = Modifier.weight(1f),
            color = Palette.Fg,
            fontFamily = DisplayFont,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.02).em,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        action?.invoke()
    }
}

// A page with a back header around content that is not built for one
@Composable
fun SubPage(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .fillMaxHeight()
                .widthIn(max = MaxContentWidth + 32.dp)
                .fillMaxWidth()
        ) {
            PageHeader(title, onBack)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .navigationBarsPadding(),
                content = content,
            )
        }
    }
}

@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Card)
            .padding(start = 14.dp, end = if (trailing != null) 2.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_search),
            contentDescription = null,
            tint = Palette.Fg3,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, color = Palette.Fg3, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(color = Palette.Fg, fontSize = 14.sp),
                cursorBrush = SolidColor(Palette.Accent),
            )
        }
        trailing?.invoke()
    }
}

// Thin line between the rows of a card
@Composable
fun ListDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier.padding(horizontal = 16.dp), color = Palette.Line)
}

// The arrow at the end of a row that opens something
@Composable
fun Chevron(modifier: Modifier = Modifier) {
    Icon(
        painterResource(R.drawable.ic_chevron),
        contentDescription = null,
        tint = Palette.Fg3,
        modifier = modifier.size(20.dp),
    )
}
