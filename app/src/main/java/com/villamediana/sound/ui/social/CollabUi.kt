package com.villamediana.sound.ui.social

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.villamediana.sound.R
import com.villamediana.sound.SoundApplication
import com.villamediana.sound.data.db.CollabLink
import com.villamediana.sound.ui.components.PillButton
import com.villamediana.sound.ui.sheets.SoundSheet
import com.villamediana.sound.ui.theme.SoundColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Friends to call into a playlist (shared now if it wasn't): only its owner invites. Friends
 * already in it don't show.
 */
@Composable
fun CollabInviteSheet(playlistId: Long, link: CollabLink?, onDismiss: () -> Unit) {
    val graph = SoundApplication.graph
    val context = LocalContext.current
    val friends by graph.social.friends.collectAsStateWithLifecycle()
    val inside = link?.let { graph.social.collabs.people(it).map { p -> p.id }.toSet() }.orEmpty()
    FriendPickerSheet(
        title = stringResource(R.string.collab_invite),
        confirm = stringResource(R.string.collab_invite),
        exclude = inside,
        onPick = { ids ->
            val chosen = friends.friends.filter { it.id in ids }
            graph.scope.launch {
                val ok = graph.social.collabs.invite(playlistId, chosen).isSuccess
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, context.getString(if (ok) R.string.collab_invited else R.string.collab_failed), Toast.LENGTH_SHORT).show()
                }
            }
        },
        onDismiss = onDismiss,
    )
}

/**
 * Who is in a shared playlist (who created it first). Its owner calls more friends or takes
 * someone out; anyone else may leave (the playlist stays with them, as theirs).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CollabPeopleSheet(playlistId: Long, link: CollabLink, onDismiss: () -> Unit) {
    val graph = SoundApplication.graph
    val collabs = graph.social.collabs
    val context = LocalContext.current
    val me by graph.social.account.me.collectAsStateWithLifecycle()
    val owner = link.ownerId == me?.id
    val people = remember(link.membersJson) { collabs.people(link) }
    var inviting by remember { mutableStateOf(false) }
    if (inviting) {
        CollabInviteSheet(playlistId, link, onDismiss = { inviting = false })
        return
    }
    fun done(ok: Boolean, okText: Int) {
        Toast.makeText(context, context.getString(if (ok) okText else R.string.collab_failed), Toast.LENGTH_SHORT).show()
    }
    SoundSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.collab_title),
            style = MaterialTheme.typography.headlineSmall,
            color = SoundColors.Text,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Text(
            stringResource(if (owner) R.string.collab_sub_owner else R.string.collab_sub_member),
            style = MaterialTheme.typography.bodyMedium,
            color = SoundColors.TextMuted,
            modifier = Modifier.padding(horizontal = 24.dp).padding(top = 4.dp, bottom = 10.dp),
        )
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            people.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProfileAvatar(p, 44.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleSmall, color = SoundColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val tag = listOfNotNull(
                            stringResource(R.string.collab_owner).takeIf { p.id == link.ownerId },
                            stringResource(R.string.collab_you).takeIf { p.id == me?.id },
                        ).joinToString(" · ").ifEmpty { "@${p.username}" }
                        Text(tag, style = MaterialTheme.typography.bodySmall, color = SoundColors.TextFaint, maxLines = 1)
                    }
                    if (owner && p.id != link.ownerId) {
                        TextButton(onClick = {
                            graph.scope.launch {
                                val ok = collabs.remove(playlistId, p.id).isSuccess
                                withContext(Dispatchers.Main) { if (!ok) done(false, R.string.collab_failed) }
                            }
                        }) {
                            Text(stringResource(R.string.collab_remove), color = SoundColors.Danger)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (owner) {
            PillButton(
                stringResource(R.string.collab_invite),
                onClick = { inviting = true },
                icon = Icons.Rounded.PersonAdd,
                filled = true,
                big = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            )
        } else {
            PillButton(
                stringResource(R.string.collab_leave),
                onClick = {
                    graph.scope.launch {
                        val ok = collabs.leave(playlistId).isSuccess
                        withContext(Dispatchers.Main) { done(ok, R.string.collab_left) }
                    }
                    onDismiss()
                },
                icon = Icons.AutoMirrored.Rounded.Logout,
                big = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            )
        }
    }
}
