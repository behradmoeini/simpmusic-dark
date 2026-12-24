package com.maxrave.simpmusic.ui.screen.player.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.maxrave.domain.data.entities.SongInfoEntity
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.credits
import simpmusic.composeapp.generated.resources.credits_performed_by
import simpmusic.composeapp.generated.resources.credits_released
import simpmusic.composeapp.generated.resources.credits_source
import simpmusic.composeapp.generated.resources.view_credits

/** Who made the song and who released it. A tap opens the full page: album, plays, description. */
@Composable
internal fun CreditsCard(
    title: String,
    artist: String,
    info: SongInfoEntity?,
    color: Color,
    onShowAll: () -> Unit,
) {
    if (title.isBlank()) return
    ElevatedCard(
        onClick = onShowAll,
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.elevatedCardColors().copy(containerColor = color),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text = stringResource(Res.string.credits), style = typo().labelMedium, color = Color.White)
            Credit(stringResource(Res.string.credits_performed_by), artist)
            Credit(stringResource(Res.string.credits_source), releaseLabel(info?.description) ?: info?.author.orEmpty())
            Credit(stringResource(Res.string.credits_released), info?.uploadDate.orEmpty())
            Text(text = stringResource(Res.string.view_credits), style = typo().labelSmall, color = Color.White)
        }
    }
}

@Composable
private fun Credit(
    role: String,
    name: String,
) {
    if (name.isBlank()) return
    Column {
        Text(text = name, style = typo().titleSmall, color = Color.White)
        Text(text = role, style = typo().bodySmall, color = Color.White.copy(alpha = 0.7f))
    }
}

/** The label in the text YouTube writes for an official release: "Provided to YouTube by X". */
internal fun releaseLabel(description: String?): String? =
    description
        ?.lineSequence()
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("Provided to YouTube by ") }
        ?.removePrefix("Provided to YouTube by ")
        ?.takeIf { it.isNotBlank() }
