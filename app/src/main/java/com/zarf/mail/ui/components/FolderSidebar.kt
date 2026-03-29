package com.zarf.mail.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zarf.mail.R
import com.zarf.mail.domain.model.EmailAccount

data class FolderItem(
    val id: String,
    @StringRes val labelRes: Int,
    val icon: @Composable () -> Unit,
    val badge: Int = 0
)

@Composable
fun FolderSidebar(
    currentFolder: String,
    currentAccount: EmailAccount?,
    accounts: List<EmailAccount>,
    unreadCount: Int,
    onFolderClick: (String) -> Unit,
    onAccountClick: (String) -> Unit,
    onAddAccountClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val folders = listOf(
        FolderItem("inbox", R.string.inbox, { Icon(Icons.Filled.Inbox, null) }, unreadCount),
        FolderItem("sent", R.string.sent, { Icon(Icons.Filled.Send, null) }),
        FolderItem("drafts", R.string.drafts, { Icon(Icons.Filled.Drafts, null) }),
        FolderItem("starred", R.string.starred, { Icon(Icons.Filled.Star, null) }),
        FolderItem("spam", R.string.spam, { Icon(Icons.Filled.Report, null) }),
        FolderItem("trash", R.string.trash, { Icon(Icons.Filled.Delete, null) }),
        FolderItem("archive", R.string.archive, { Icon(Icons.Filled.Archive, null) }),
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(280.dp)
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 8.dp)
    ) {
        // Account header
        if (currentAccount != null) {
            AccountSwitcher(
                currentAccount = currentAccount,
                accounts = accounts,
                onAccountClick = onAccountClick,
                onAddAccountClick = onAddAccountClick,
                modifier = Modifier.padding(16.dp)
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        } else {
            NavigationDrawerItem(
                icon = { Icon(Icons.Filled.PersonAdd, null) },
                label = { Text(stringResource(R.string.add_account), fontWeight = FontWeight.Bold) },
                selected = false,
                onClick = onAddAccountClick,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        }

        // Folder list
        folders.forEach { folder ->
            NavigationDrawerItem(
                icon = folder.icon,
                label = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(folder.labelRes))
                        if (folder.badge > 0) {
                            Badge {
                                Text(folder.badge.toString())
                            }
                        }
                    }
                },
                selected = currentFolder == folder.id,
                onClick = { onFolderClick(folder.id) },
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        // Settings
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        NavigationDrawerItem(
            icon = { Icon(Icons.Filled.Settings, null) },
            label = { Text(stringResource(R.string.settings)) },
            selected = false,
            onClick = onSettingsClick,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
    }
}
