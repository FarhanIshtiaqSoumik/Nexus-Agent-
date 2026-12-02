package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.db.ConversationEntity
import com.example.ui.navigation.CairnRoute

@Composable
fun AppDrawerContent(
    conversations: List<ConversationEntity>,
    archivedConversations: List<ConversationEntity>,
    activeConversationId: String?,
    searchQuery: String,
    hasPendingApproval: Boolean,
    runningTaskCount: Int,
    onSearchQueryChange: (String) -> Unit,
    onNewChat: (temporary: Boolean) -> Unit,
    onSelectConversation: (String) -> Unit,
    onNavigate: (CairnRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showArchived by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_agenty_logo),
                    contentDescription = "Agenty logo",
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Text("Agenty", style = MaterialTheme.typography.headlineSmall)
            }
            if (hasPendingApproval || runningTaskCount > 0) {
                SemanticBadge(
                    label = if (hasPendingApproval) "Approval needed" else "$runningTaskCount running",
                    tone = SemanticTone.CAUTION
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onNewChat(false) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("drawer_new_chat_button")
            ) {
                Icon(Icons.Outlined.AddComment, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("New chat")
            }
            OutlinedButton(
                onClick = { onNewChat(true) },
                modifier = Modifier.testTag("drawer_temp_chat_button")
            ) {
                Icon(Icons.Outlined.Shield, contentDescription = "Temporary chat (no memory)", modifier = Modifier.size(18.dp))
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = { Text("Search local chats...") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("drawer_search_input")
        )

        val visibleList = if (showArchived) archivedConversations else conversations
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (showArchived) "Archived (${archivedConversations.size})" else "Conversations (${conversations.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (showArchived) "Show active" else "Archive (${archivedConversations.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable { showArchived = !showArchived }
                    .padding(6.dp)
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (visibleList.isEmpty()) {
                item {
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "No local chats match \"$searchQuery\". Search runs strictly on-device."
                            showArchived -> "No archived conversations."
                            else -> "No conversations yet. Start a new chat above."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                items(visibleList, key = { it.id }) { convo ->
                    NavigationDrawerItem(
                        selected = convo.id == activeConversationId,
                        onClick = { onSelectConversation(convo.id) },
                        icon = {
                            when {
                                convo.isPinned -> Icon(Icons.Outlined.PushPin, contentDescription = "Pinned", modifier = Modifier.size(18.dp))
                                convo.isTemporary -> Icon(Icons.Outlined.Shield, contentDescription = "Temporary", modifier = Modifier.size(18.dp))
                                convo.isArchived -> Icon(Icons.Outlined.Archive, contentDescription = "Archived", modifier = Modifier.size(18.dp))
                            }
                        },
                        label = {
                            Text(
                                text = convo.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }

        HorizontalDivider()

        NavigationDrawerItem(
            selected = false,
            onClick = { onNavigate(CairnRoute.Providers) },
            icon = { Icon(Icons.Outlined.Key, contentDescription = null) },
            label = { Text("Providers & Keys") }
        )
        NavigationDrawerItem(
            selected = false,
            onClick = { onNavigate(CairnRoute.Connectors) },
            icon = { Icon(Icons.Outlined.Extension, contentDescription = null) },
            label = { Text("Connectors") }
        )
        NavigationDrawerItem(
            selected = false,
            onClick = { onNavigate(CairnRoute.Tasks) },
            icon = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
            label = { Text("Scheduled Tasks") }
        )
        NavigationDrawerItem(
            selected = false,
            onClick = { onNavigate(CairnRoute.Memory) },
            icon = { Icon(Icons.Outlined.Memory, contentDescription = null) },
            label = { Text("Memory") }
        )
        NavigationDrawerItem(
            selected = false,
            onClick = { onNavigate(CairnRoute.Usage) },
            icon = { Icon(Icons.Outlined.Assessment, contentDescription = null) },
            label = { Text("Usage & Limits") }
        )
        NavigationDrawerItem(
            selected = false,
            onClick = { onNavigate(CairnRoute.Activity) },
            icon = { Icon(Icons.Outlined.History, contentDescription = null) },
            label = { Text("Activity & Approvals") }
        )
        NavigationDrawerItem(
            selected = false,
            onClick = { onNavigate(CairnRoute.Settings) },
            icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
            label = { Text("Settings") }
        )
    }
}
