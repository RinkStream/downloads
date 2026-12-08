package com.rinkstream.pricehawk.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
                is LaunchRequest.SharedUrl -> nav.navigate("edit?url=${Uri.encode(r.url)}")
                null -> {}
            }
            launch.value = null
        }

        NavHost(nav, startDestination = "items") {
            composable("items") {
                ItemsScreen(
                    vm,
                    onOpen = { nav.navigate("item/$it") },
                    onAdd = { nav.navigate("edit") },
                    onSettings = { nav.navigate("settings") },
                )
            }
            composable("item/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                ItemDetailScreen(
                    vm, id,
                    onBack = { nav.popBackStack() },
                    onEdit = { nav.navigate("edit?id=$id") },
                )
            }
            composable(
                "edit?id={id}&url={url}",
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                val id = entry.arguments?.getString("id")
                EditItemScreen(
                    vm, id, entry.arguments?.getString("url"),
                    onDone = { savedId ->
                        nav.popBackStack()
                        if (id == null) nav.navigate("item/$savedId")
                    },
                    onCancel = { nav.popBackStack() },
                    onDeleted = { nav.popBackStack("items", inclusive = false) },
                )
            }
            composable("settings") { SettingsScreen(vm, onBack = { nav.popBackStack() }) }
        }
    }
}
