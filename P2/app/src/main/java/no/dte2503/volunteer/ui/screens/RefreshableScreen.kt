package no.dte2503.volunteer.ui.screens

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import no.dte2503.volunteer.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefreshableScreen(model: MainViewModel, tag: String, content: @Composable BoxScope.() -> Unit) {
    val state by model.uiState.collectAsStateWithLifecycle()
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = { if (!state.refreshing) model.refresh() },
        modifier = Modifier.fillMaxSize().testTag(tag),
        content = content,
    )
}
