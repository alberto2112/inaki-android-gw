package dev.inaki.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.rememberWindowState
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.core.servers.ServerRepository
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.material.MaterialDecoratedWindow
import dev.nucleusframework.window.material.MaterialTitleBar

private const val APP_NAME = "Iñaki"

fun main(args: Array<String>) {
    val database = DesktopDatabase.open(dataDirectory().resolve("inaki.db"))
    val servers = RoomServerRepository(database)
    nucleusApplication(args = args) {
        InakiTheme {
            MaterialDecoratedWindow(
                onCloseRequest = ::exitApplication,
                title = APP_NAME,
                state = rememberWindowState(width = 1100.dp, height = 760.dp),
            ) {
                MaterialTitleBar { Text(APP_NAME) }
                Surface(Modifier.fillMaxSize()) { Home(servers) }
            }
        }
    }
    database.close()
}

/** Nothing to do yet but say what the local database holds. */
@Composable
private fun Home(repository: ServerRepository) {
    val servers by remember(repository) { repository.observe() }.collectAsState(null)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        servers?.let { list ->
            Text(
                if (list.isEmpty()) "No servers yet" else list.joinToString("\n") { it.alias },
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}
