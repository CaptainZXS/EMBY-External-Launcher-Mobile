package com.mediaremote.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediaremote.app.EmbyLauncherApp

/**
 * Creates a ViewModel scoped to the current navigation entry, wired from the
 * manual [com.mediaremote.app.AppContainer] dependency graph.
 */
@Composable
inline fun <reified T : ViewModel> appViewModel(key: String? = null, noinline create: (com.mediaremote.app.AppContainer) -> T): T {
    val app = LocalContext.current.applicationContext as EmbyLauncherApp
    val container = app.container
    return viewModel<T>(
        key = key,
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = create(container) as VM
        }
    )
}
