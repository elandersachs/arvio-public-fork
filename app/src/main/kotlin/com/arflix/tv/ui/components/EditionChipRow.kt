package com.arflix.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.arflix.tv.R
import com.arflix.tv.data.edition.Edition
import com.arflix.tv.data.edition.EditionVersion
import com.arflix.tv.ui.skin.resolveAccentColor
import com.arflix.tv.ui.theme.ArflixTypography
import com.arflix.tv.ui.theme.TextSecondary

/**
 * The film's versions as a row of chips under the details page's action buttons: "Theatrical
 * 2h 58m", "Extended 3h 48m". Drawn like the page's metadata pills, with the action buttons'
 * focus (accent fill, slight grow); the chosen version keeps a white outline. Focus is the
 * page's own (DetailsScreen moves it with the D-pad), so the row only draws it.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun EditionChipRow(
    versions: List<EditionVersion>,
    selectedIndex: Int,
    focusedIndex: Int,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        versions.forEachIndexed { index, version ->
            EditionChip(
                label = editionLabel(version),
                runtime = version.runtimeMinutes?.let { editionRuntime(it) },
                isSelected = index == selectedIndex,
                isFocused = index == focusedIndex,
                onClick = { onClick(index) },
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EditionChip(
    label: String,
    runtime: String?,
    isSelected: Boolean,
    isFocused: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val accent = resolveAccentColor(fallback = Color.White)
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
        label = "edition_chip_scale",
    )
    val background by animateColorAsState(
        targetValue = when {
            isFocused -> accent
            isSelected -> Color.White.copy(alpha = 0.14f)
            else -> Color.White.copy(alpha = 0.05f)
        },
        animationSpec = tween(150),
        label = "edition_chip_bg",
    )
    // Dark text on a light accent (White, Yellow), as the action buttons do.
    val focusedContent = if (0.299f * accent.red + 0.587f * accent.green + 0.114f * accent.blue > 0.5f) Color.Black else Color.White
    val content = when {
        isFocused -> focusedContent
        isSelected -> Color.White
        else -> TextSecondary
    }
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(background, shape)
            .border(
                width = 1.dp,
                color = when {
                    isFocused -> Color.Transparent
                    isSelected -> Color.White.copy(alpha = 0.7f)
                    else -> Color.White.copy(alpha = 0.1f)
                },
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = ArflixTypography.label.copy(fontSize = 12.sp, fontWeight = if (isSelected || isFocused) FontWeight.SemiBold else FontWeight.Medium),
                color = content,
                maxLines = 1,
            )
            if (runtime != null) {
                Text(
                    text = runtime,
                    style = ArflixTypography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                    color = content.copy(alpha = 0.7f),
                    maxLines = 1,
                )
            }
        }
    }
}

/** "Extended", "IMAX", "Extended IMAX": the cut, then the look; Theatrical is left out next to a look. */
@Composable
fun editionLabel(version: EditionVersion): String = editionLabelText(LocalContext.current, version)

fun editionLabelText(context: Context, version: EditionVersion): String {
    val cut = context.getString(editionNameRes(version.cut))
    val look = version.look ?: return cut
    val lookName = context.getString(editionNameRes(look))
    return if (version.cut == Edition.THEATRICAL) lookName else context.getString(R.string.edition_cut_with_look, cut, lookName)
}

@Composable
fun editionRuntime(minutes: Int): String =
    if (minutes >= 60) stringResource(R.string.edition_runtime_hours, minutes / 60, minutes % 60)
    else stringResource(R.string.edition_runtime_minutes, minutes)

fun editionNameRes(edition: Edition): Int = when (edition) {
    Edition.THEATRICAL -> R.string.edition_theatrical
    Edition.EXTENDED -> R.string.edition_extended
    Edition.DIRECTORS_CUT -> R.string.edition_directors_cut
    Edition.FINAL_CUT -> R.string.edition_final_cut
    Edition.ULTIMATE -> R.string.edition_ultimate
    Edition.SPECIAL_EDITION -> R.string.edition_special_edition
    Edition.UNRATED -> R.string.edition_unrated
    Edition.REDUX -> R.string.edition_redux
    Edition.INTERNATIONAL -> R.string.edition_international
    Edition.ALTERNATE -> R.string.edition_alternate
    Edition.ROADSHOW -> R.string.edition_roadshow
    Edition.DONNER_CUT -> R.string.edition_donner_cut
    Edition.OTHER -> R.string.edition_other
    Edition.IMAX -> R.string.edition_imax
    Edition.BLACK_AND_CHROME -> R.string.edition_black_and_chrome
    Edition.NOIR -> R.string.edition_noir
    Edition.OPEN_MATTE -> R.string.edition_open_matte
    Edition.DESPECIALIZED -> R.string.edition_despecialized
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 720)
@Composable
private fun EditionChipRowPreview() {
    EditionChipRow(
        versions = listOf(
            EditionVersion(Edition.THEATRICAL, null, 178, listOf(0)),
            EditionVersion(Edition.EXTENDED, null, 228, listOf(1)),
            EditionVersion(Edition.EXTENDED, Edition.IMAX, 228, listOf(2)),
        ),
        selectedIndex = 1,
        focusedIndex = 0,
        onClick = {},
        modifier = Modifier.padding(16.dp),
    )
}
