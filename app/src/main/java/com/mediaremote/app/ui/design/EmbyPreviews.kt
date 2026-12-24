package com.mediaremote.app.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import com.mediaremote.app.ui.theme.GlassLevel

private fun previewNavItems(selectedId: String, includeBack: Boolean = false) = listOf(
    EmbyNavItem(
        id = if (includeBack) "back" else "home",
        label = if (includeBack) "Back" else "Home",
        icon = if (includeBack) Icons.Rounded.ArrowBack else Icons.Rounded.Home,
        route = if (includeBack) "" else "home",
        selected = false,
        isBack = includeBack
    ),
    EmbyNavItem("libraries", "Libraries", Icons.Rounded.VideoLibrary, "libraries", selectedId == "libraries"),
    EmbyNavItem("shorts", "Shorts", Icons.Rounded.SmartDisplay, "shorts", selectedId == "shorts"),
    EmbyNavItem("horizontal", "Horizontal", Icons.Rounded.Movie, "horizontal", selectedId == "horizontal"),
    EmbyNavItem("settings", "Settings", Icons.Rounded.Settings, "settings", selectedId == "settings")
)

/** Design-system components on the production dark Emby theme. */
@Preview(name = "Design system - phone", widthDp = 360, heightDp = 780, showBackground = true, backgroundColor = 0xFF090C0F)
@Preview(name = "Design system - landscape", widthDp = 800, heightDp = 420, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun EmbyDesignSystemPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
        ) {
            EmbyTopBar(
                title = "Settings",
                onMenu = {},
                userInitial = "A",
                actions = {
                    EmbyIconButton(
                        icon = Icons.Rounded.Search,
                        contentDescription = "Search library",
                        onClick = {}
                    )
                }
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    level = GlassLevel.PANEL,
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EmbyOverline("Account")
                        Text(
                            text = "Emby Sandbox",
                            style = MaterialTheme.typography.titleMedium,
                            color = EmbyDesign.colors.textPrimary
                        )
                        Text(
                            text = "Signed in and ready to stream.",
                            style = MaterialTheme.typography.bodySmall,
                            color = EmbyDesign.colors.textSecondary
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmbyPrimaryButton(text = "Play", onClick = {}, modifier = Modifier.weight(1f))
                    EmbySecondaryButton(text = "Details", onClick = {}, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmbyChip(label = "All", selected = true, onClick = {})
                    EmbyChip(label = "Movies", selected = false, onClick = {})
                    EmbyChip(label = "Shows", selected = false, onClick = {})
                }
            }
            EmbyFloatingNavBar(
                items = previewNavItems(selectedId = "settings"),
                onSelect = {},
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 10.dp)
            )
        }
    }
}

/** Bottom navigation bar selected state. */
@Preview(name = "Nav bar - Home selected", widthDp = 360, heightDp = 180, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun EmbyFloatingNavBarHomePreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
                .padding(12.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            EmbyFloatingNavBar(
                items = previewNavItems(selectedId = "home"),
                onSelect = {}
            )
        }
    }
}

/** Bottom navigation bar back-slot state. */
@Preview(name = "Nav bar - Back slot", widthDp = 360, heightDp = 180, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun EmbyFloatingNavBarBackPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
                .padding(12.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            EmbyFloatingNavBar(
                items = previewNavItems(selectedId = "home", includeBack = true),
                onSelect = {}
            )
        }
    }
}

/** Sidebar account card used by the hamburger drawer. */
@Preview(name = "Sidebar - drawer", widthDp = 360, heightDp = 720, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun EmbySidebarPreview() {
    EmbyLauncherTheme {
        Box(modifier = Modifier.fillMaxSize().background(EmbyDesign.colors.background)) {
            EmbySidebarContent(
                userName = "Alex Morgan",
                serverName = "Home Emby Server",
                serverUrl = "http://192.168.0.20:8096",
                onOpenProfile = {},
                onOpenRemote = {}
            )
        }
    }
}

/** Lightweight component swatch for review of buttons, chips and glass depth. */
@Preview(name = "Component swatch", widthDp = 360, heightDp = 360, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun EmbyComponentSwatchPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BrandMark(size = 32.dp)
                Text(
                    text = "EMBY",
                    style = MaterialTheme.typography.titleMedium,
                    color = EmbyDesign.colors.textPrimary
                )
            }
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                level = GlassLevel.CONTROL,
                contentPadding = PaddingValues(12.dp)
            ) {
                Text(
                    text = "Glass-matte surface",
                    style = MaterialTheme.typography.bodyMedium,
                    color = EmbyDesign.colors.textPrimary
                )
            }
            EmbyGlassPillButton(text = "Connect as Remote", onClick = {}, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmbyChip(label = "Selected", selected = true, onClick = {})
                EmbyChip(label = "Default", selected = false, onClick = {})
                EmbyChip(label = "Disabled", selected = false, enabled = false)
            }
            Box(contentAlignment = Alignment.CenterStart) {
                MediaPill(text = "4K HDR", background = Color(0x99000000))
            }
        }
    }
}
