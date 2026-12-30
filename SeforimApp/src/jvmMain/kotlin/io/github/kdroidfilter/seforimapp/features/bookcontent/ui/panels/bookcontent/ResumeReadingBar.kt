package io.github.kdroidfilter.seforimapp.features.bookcontent.ui.panels.bookcontent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kdroidfilter.seforimapp.core.history.ReadingPlace
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.IconButton
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import seforimapp.seforimapp.generated.resources.Res
import seforimapp.seforimapp.generated.resources.resume_reading
import seforimapp.seforimapp.generated.resources.resume_reading_dismiss

/** Above a book opened at its start: [places] last read in it, each a click away. */
@Composable
internal fun ResumeReadingBar(
    places: List<ReadingPlace>,
    onResume: (ReadingPlace) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(JewelTheme.globalColors.panelBackground)
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("resume-reading"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(Res.string.resume_reading), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        places.forEachIndexed { i, place ->
            Link(
                text = place.label,
                onClick = { onResume(place) },
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 240.dp).testTag("resume-reading-$i"),
            )
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onDismiss, modifier = Modifier.testTag("resume-reading-close")) {
            Icon(AllIconsKeys.Actions.Close, stringResource(Res.string.resume_reading_dismiss))
        }
    }
}
