package com.zarf.mail.ui.screens.connect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.zarf.mail.R
import com.zarf.mail.data.config.FeatureFlags
import com.zarf.mail.ui.theme.GoogleRed
import com.zarf.mail.ui.theme.MicrosoftBlue

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectAccountScreen(
    onBack: () -> Unit,
    onConnected: () -> Unit,
    onOpenImapSetup: () -> Unit,
    viewModel: ConnectAccountViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    val oauthCallback by com.zarf.mail.MainActivity.oauthCallback.collectAsState()
    LaunchedEffect(oauthCallback) {
        val callback = oauthCallback ?: return@LaunchedEffect
        if (callback.code.isBlank()) return@LaunchedEffect
        com.zarf.mail.MainActivity.consumeCallback()
        when (callback.provider) {
            "google" -> viewModel.handleGoogleAuthCode(callback.code)
            "microsoft" -> viewModel.handleMicrosoftAuthCode(callback.code)
        }
    }

    LaunchedEffect(state.isConnected) {
        if (state.isConnected) onConnected()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.connect_account)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        },
        snackbarHost = {
            state.error?.let { error ->
                Snackbar(
                    action = {
                        TextButton(onClick = { viewModel.clearError() }) {
                            Text(stringResource(R.string.common_ok))
                        }
                    }
                ) {
                    Text(error)
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.connect_api_based_title),
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = stringResource(R.string.connect_api_based_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    val intent = viewModel.googleAuthManager.createAuthIntent()
                    context.startActivity(intent)
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = GoogleRed),
                enabled = !state.isConnecting
            ) {
                Text(stringResource(R.string.sign_in_google), color = androidx.compose.ui.graphics.Color.White)
            }

            Button(
                onClick = {
                    val intent = viewModel.microsoftAuthManager.createAuthIntent()
                    context.startActivity(intent)
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MicrosoftBlue),
                enabled = !state.isConnecting
            ) {
                Text(stringResource(R.string.sign_in_microsoft), color = androidx.compose.ui.graphics.Color.White)
            }

            if (FeatureFlags.isImapUiEnabled) {
                OutlinedButton(
                    onClick = onOpenImapSetup,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.isConnecting
                ) {
                    Text(stringResource(R.string.connect_imap_button))
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium
            ) {
                Text(
                    text = if (FeatureFlags.isImapUiEnabled) {
                        stringResource(R.string.connect_imap_preview_note)
                    } else {
                        stringResource(R.string.connect_manual_setup_disabled_note)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}
