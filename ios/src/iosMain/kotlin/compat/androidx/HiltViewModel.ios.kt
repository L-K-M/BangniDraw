package androidx.hilt.lifecycle.viewmodel.compose

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.lkmc.bangnidraw.IosAppGraph

/** The nearest store's [VM], built by [IosAppGraph] rather than Hilt. */
@Composable
internal inline fun <reified VM : ViewModel> hiltViewModel(): VM =
    viewModel(factory = IosAppGraph.viewModelFactory)
