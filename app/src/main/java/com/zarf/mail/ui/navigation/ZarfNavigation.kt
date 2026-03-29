package com.zarf.mail.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import com.zarf.mail.data.config.FeatureFlags
import com.zarf.mail.ui.screens.compose.ComposeScreen
import com.zarf.mail.ui.screens.connect.ConnectAccountScreen
import com.zarf.mail.ui.screens.connect.ImapSetupScreen
import com.zarf.mail.ui.screens.emaildetail.EmailDetailScreen
import com.zarf.mail.ui.screens.emaillist.EmailListScreen
import com.zarf.mail.ui.screens.settings.SettingsScreen

object Routes {
    const val EMAIL_LIST = "email_list"
    const val EMAIL_DETAIL = "email_detail/{emailId}"
    const val COMPOSE = "compose"
    const val COMPOSE_REPLY = "compose?replyTo={replyTo}"
    const val COMPOSE_FORWARD = "compose?forwardId={forwardId}"
    const val CONNECT_ACCOUNT = "connect_account"
    const val CONNECT_IMAP_SETUP = "connect_imap_setup"
    const val SETTINGS = "settings"

    fun emailDetail(emailId: String) = "email_detail/$emailId"
    fun composeReply(replyTo: String) = "compose?replyTo=$replyTo"
    fun composeForward(forwardId: String) = "compose?forwardId=$forwardId"
}

@Composable
fun ZarfNavigation() {
    val navController = rememberNavController()

    fun androidx.navigation.NavController.safePopBackStack() {
        if (currentBackStackEntry?.lifecycle?.currentState == androidx.lifecycle.Lifecycle.State.RESUMED &&
            previousBackStackEntry != null
        ) {
            popBackStack()
        }
    }

    NavHost(
        navController = navController,
        startDestination = Routes.EMAIL_LIST
    ) {
        composable(
            route = Routes.EMAIL_LIST + "?emailId={emailId}",
            arguments = listOf(navArgument("emailId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            deepLinks = listOf(navDeepLink { uriPattern = "zarf://email_detail/{emailId}" })
        ) { backStackEntry ->
            val emailId = backStackEntry.arguments?.getString("emailId")

            // Auto-sync when returning from compose after sending
            val emailSent = backStackEntry.savedStateHandle
                .getStateFlow("emailSent", false)
                .collectAsState()

            EmailListScreen(
                onComposeClick = {
                    navController.navigate(Routes.COMPOSE)
                },
                onSettingsClick = {
                    navController.navigate(Routes.SETTINGS)
                },
                onConnectAccountClick = {
                    navController.navigate(Routes.CONNECT_ACCOUNT)
                },
                onReplyClick = { replyTo ->
                    navController.navigate(Routes.composeReply(replyTo))
                },
                onForwardClick = { forwardId ->
                    navController.navigate(Routes.composeForward(forwardId))
                },
                initialEmailId = emailId,
                shouldSync = emailSent.value,
                onSyncHandled = {
                    backStackEntry.savedStateHandle["emailSent"] = false
                }
            )
        }

        composable(
            route = Routes.EMAIL_DETAIL,
            arguments = listOf(navArgument("emailId") { type = NavType.StringType })
        ) { backStackEntry ->
            val emailId = backStackEntry.arguments?.getString("emailId") ?: return@composable
            EmailDetailScreen(
                emailId = emailId,
                onBack = { navController.safePopBackStack() },
                onReply = { replyTo ->
                    navController.navigate(Routes.composeReply(replyTo))
                },
                onForward = { forwardId ->
                    navController.navigate(Routes.composeForward(forwardId))
                }
            )
        }

        composable(
            route = "compose?replyTo={replyTo}&forwardId={forwardId}",
            arguments = listOf(
                navArgument("replyTo") { type = NavType.StringType; defaultValue = "" },
                navArgument("forwardId") { type = NavType.StringType; defaultValue = "" }
            )
        ) { backStackEntry ->
            val replyTo = backStackEntry.arguments?.getString("replyTo") ?: ""
            val forwardId = backStackEntry.arguments?.getString("forwardId") ?: ""
            ComposeScreen(
                replyTo = replyTo.ifEmpty { null },
                forwardEmailId = forwardId.ifEmpty { null },
                onBack = { navController.safePopBackStack() },
                onSent = {
                    navController.previousBackStackEntry
                        ?.savedStateHandle?.set("emailSent", true)
                    navController.safePopBackStack()
                }
            )
        }

        composable(Routes.COMPOSE) {
            ComposeScreen(
                onBack = { navController.safePopBackStack() },
                onSent = {
                    navController.previousBackStackEntry
                        ?.savedStateHandle?.set("emailSent", true)
                    navController.safePopBackStack()
                }
            )
        }

        composable(Routes.CONNECT_ACCOUNT) {
            ConnectAccountScreen(
                onBack = { navController.safePopBackStack() },
                onConnected = { navController.safePopBackStack() },
                onOpenImapSetup = {
                    if (FeatureFlags.isImapUiEnabled) {
                        navController.navigate(Routes.CONNECT_IMAP_SETUP)
                    }
                }
            )
        }

        composable(Routes.CONNECT_IMAP_SETUP) {
            if (!FeatureFlags.isImapUiEnabled) {
                LaunchedEffect(Unit) { navController.safePopBackStack() }
                return@composable
            }
            ImapSetupScreen(
                onBack = { navController.safePopBackStack() },
                onConnected = { navController.safePopBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.safePopBackStack() }
            )
        }
    }
}
