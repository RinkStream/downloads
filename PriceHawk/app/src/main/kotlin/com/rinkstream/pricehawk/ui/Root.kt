package com.rinkstream.pricehawk.ui

import android.net.Uri
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.rinkstream.pricehawk.LaunchRequest
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun PriceHawkRoot(launch: MutableStateFlow<LaunchRequest?>) {
    PriceHawkTheme {
        val vm: AppViewModel = viewModel()
        val nav = rememberNavController()
        val request by launch.collectAsStateWithLifecycle()

        LaunchedEffect(request) {
            when (val r = request) {
                is LaunchRequest.OpenItem -> nav.navigate("item/${r.id}") { launchSingleTop = true }
                is LaunchRequest.SharedUrl -> nav.navigate("add?url=${Uri.encode(r.url)}")
                null -> {}
            }
            launch.value = null
        }

        val dur = 260
        NavHost(
            nav, startDestination = "home",
            modifier = Modifier.fillMaxSize().background(P.c.paper),
            enterTransition = { slideInHorizontally(tween(dur)) { it / 5 } + fadeIn(tween(dur)) },
            exitTransition = { fadeOut(tween(dur / 2)) },
            popEnterTransition = { fadeIn(tween(dur)) },
            popExitTransition = { slideOutHorizontally(tween(dur)) { it / 5 } + fadeOut(tween(dur / 2)) },
        ) {
            composable("home") {
                HomeScreen(
                    vm,
                    onOpen = { nav.navigate("item/$it") },
                    onAdd = { nav.navigate("add") },
                    onSettings = { nav.navigate("settings") },
                )
            }
            composable("item/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                ItemScreen(vm, id, onBack = { nav.popBackStack() }, onEdit = { nav.navigate("edit/$id") })
            }
            composable(
                "add?url={url}",
                arguments = listOf(navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { slideInVertically(tween(dur)) { it / 6 } + fadeIn(tween(dur)) },
                popExitTransition = { slideOutVertically(tween(dur)) { it / 6 } + fadeOut(tween(dur / 2)) },
            ) { entry ->
                AddScreen(
                    vm, entry.arguments?.getString("url"),
                    onClose = { nav.popBackStack() },
                    onSaved = { id ->
                        nav.popBackStack()
                        nav.navigate("item/$id")
                    },
                )
            }
            composable("edit/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                EditItemScreen(
                    vm, entry.arguments?.getString("id").orEmpty(),
                    onDone = { nav.popBackStack() },
                    onDeleted = { nav.popBackStack("home", inclusive = false) },
                )
            }
            composable("settings") { SettingsScreen(vm, onBack = { nav.popBackStack() }, onSources = { nav.navigate("sources") }) }
            composable("sources") { SourcesScreen(vm, onBack = { nav.popBackStack() }) }
        }
    }
}
