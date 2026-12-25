package app.sliver.launcher.ui.drawer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sliver.core.apps.AppFolder
import app.sliver.core.config.LauncherConfig
import app.sliver.core.model.AppCategory
import app.sliver.launcher.R
import app.sliver.launcher.ui.common.PressGuard
import app.sliver.launcher.ui.common.appPress
import app.sliver.launcher.ui.theme.textStyle

@Composable
fun categoryLabel(category: AppCategory): String = stringResource(
    when (category) {
        AppCategory.GAMES -> R.string.category_games
        AppCategory.AUDIO -> R.string.category_audio
        AppCategory.VIDEO -> R.string.category_video
        AppCategory.IMAGES -> R.string.category_images
        AppCategory.SOCIAL -> R.string.category_social
        AppCategory.NEWS -> R.string.category_news
        AppCategory.MAPS -> R.string.category_maps
        AppCategory.PRODUCTIVITY -> R.string.category_productivity
        AppCategory.ACCESSIBILITY -> R.string.category_accessibility
        AppCategory.OTHER -> R.string.category_other
    },
)

@Composable
fun FolderRow(folder: AppFolder, config: LauncherConfig, guard: PressGuard, onOpen: () -> Unit) {
    val label = categoryLabel(folder.category)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .appPress(guard, label, onOpen)
            .padding(horizontal = 28.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            style = config.style.list.textStyle(MaterialTheme.colorScheme.onSurface),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
