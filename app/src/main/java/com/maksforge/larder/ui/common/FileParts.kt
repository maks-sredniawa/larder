package com.maksforge.larder.ui.common

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.maksforge.larder.R
import com.maksforge.larder.media.MediaKind
import com.maksforge.larder.media.mediaKind
import com.maksforge.larder.theme.Spacing

fun Context.sizeText(bytes: Long): String = Formatter.formatShortFileSize(this, bytes)

fun Context.dateText(millis: Long): String =
    if (DateUtils.isToday(millis)) {
        DateUtils
            .getRelativeDateTimeString(
                this,
                millis,
                DateUtils.DAY_IN_MILLIS,
                DateUtils.WEEK_IN_MILLIS,
                0,
            ).toString()
    } else {
        DateUtils.formatDateTime(this, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }

@DrawableRes
fun fileIcon(name: String): Int =
    when (mediaKind(name)) {
        MediaKind.Photo -> R.drawable.ic_image
        MediaKind.Video -> R.drawable.ic_video
        MediaKind.Audio -> R.drawable.ic_music
        null -> R.drawable.ic_file
    }

@Composable
fun Tile(
    @DrawableRes icon: Int,
    container: Color,
    content: Color,
    description: String? = null,
) {
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), description) }
    }
}

/**
 * For a text that stays on screen while what it says changes: TalkBack skips one that just appeared, and one
 * merged into the button or field around it.
 */
fun Modifier.announcedWhen(news: Boolean): Modifier =
    semantics(mergeDescendants = true) { if (news) liveRegion = LiveRegionMode.Polite }

/** For a text that comes and goes: TalkBack skips a live region without a size, and stops at an empty merged one. */
@Composable
fun NewsPlace(
    hasNews: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    Modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = hasNews) { liveRegion = LiveRegionMode.Polite }
        .heightIn(min = 1.dp),
) { if (hasNews) content() }

/** One thing is wrong with the whole screen: what, why, and what to do about it. */
@Composable
fun ProblemPane(
    @DrawableRes icon: Int,
    container: Color,
    content: Color,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    details: @Composable () -> Unit = {},
    actions: @Composable () -> Unit,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(Spacing.section),
        ) {
            Surface(color = container, contentColor = content, shape = CircleShape, modifier = Modifier.size(72.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(32.dp)) }
            }
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.section).semantics { heading() },
            )
            Text(
                body,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.tight),
            )
            details()
            Spacer(Modifier.height(Spacing.section))
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) { actions() }
        }
    }
}
