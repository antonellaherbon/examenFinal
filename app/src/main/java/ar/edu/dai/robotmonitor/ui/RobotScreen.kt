package ar.edu.dai.robotmonitor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun RobotRoute(viewModel: RobotViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    RobotScreen(
        state = state,
        onRefresh = viewModel::actualizar,
        onSearchChange = viewModel::onSearchChange,
        onFilterChange = viewModel::onFilterChange,
        onOperation = viewModel::solicitar,
        onConsultOperator = viewModel::consultarOperador
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RobotScreen(
    state: RobotUiState,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (RobotFilter) -> Unit,
    onOperation: (String) -> Unit,
    onConsultOperator: () -> Unit
) {
    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Robot Operations Monitor", style = MaterialTheme.typography.headlineSmall)
                Text("DAI · MVVM + Repository + Room", style = MaterialTheme.typography.labelMedium)
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Operador", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = onConsultOperator,
                            enabled = !state.operatorLoading) { Text("Consultar operador") }
                        if (state.operatorLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(state.operatorMessage, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                OutlinedTextField(value = state.search, onValueChange = onSearchChange,
                    label = { Text("Buscar por nombre o ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.filter == RobotFilter.ALL,
                        onClick = { onFilterChange(RobotFilter.ALL) },
                        label = { Text("Todos (${state.robots.size})") }
                    )
                    FilterChip(
                        selected = state.filter == RobotFilter.CRITICAL,
                        onClick = { onFilterChange(RobotFilter.CRITICAL) },
                        label = { Text("Críticos (${state.criticalCount})") }
                    )
                }
            }
            item {
                Button(onClick = onRefresh, enabled = !state.refreshing,
                    modifier = Modifier.fillMaxWidth()) { Text("Actualizar") }
                if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            item { FleetStatusCard(state) }
            if (state.status == FleetStatus.CONTENT || state.status == FleetStatus.ERROR_WITH_DATA) {
                val visible = state.visibleRobots
                item {
                    val label = if (state.filter == RobotFilter.CRITICAL) "Robots críticos" else "Robots"
                    Text("$label: ${visible.size}", style = MaterialTheme.typography.titleMedium)
                    if (visible.isEmpty()) {
                        Text(
                            if (state.filter == RobotFilter.CRITICAL) "No hay robots en condición crítica."
                            else "Ningún robot coincide con la búsqueda.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                items(visible, key = { it.robot.id }) { item ->
                    RobotCard(item, onOperation = { onOperation(item.robot.id) })
                }
            }
        }
    }
}

@Composable
private fun FleetStatusCard(state: RobotUiState) {
    val isError = state.status == FleetStatus.ERROR_NO_DATA || state.status == FleetStatus.ERROR_WITH_DATA
    val colors = if (isError) CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer
    ) else CardDefaults.cardColors()
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val (title, detail) = when (state.status) {
                FleetStatus.INITIAL_LOADING ->
                    "Cargando flota…" to "Todavía no hay datos confirmados."
                FleetStatus.CONTENT ->
                    "Flota actualizada" to null
                FleetStatus.CONFIRMED_EMPTY ->
                    "Flota vacía" to "El servidor confirmó que no hay robots registrados."
                FleetStatus.ERROR_NO_DATA ->
                    "Sin datos de la flota" to (state.error ?: "") + "\nNo hay información guardada para mostrar."
                FleetStatus.ERROR_WITH_DATA ->
                    "No se pudo actualizar" to (state.error ?: "") + if (state.robots.isEmpty())
                        "\nÚltima información válida: flota vacía confirmada."
                    else "\nSe muestra la última información válida guardada."
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
            state.lastSuccessAt?.let {
                Text("Última sincronización: ${formatTime(it)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val timeFormat = DateTimeFormatter.ofPattern("dd/MM HH:mm:ss").withZone(ZoneId.systemDefault())
private fun formatTime(millis: Long): String = timeFormat.format(Instant.ofEpochMilli(millis))

@Composable
private fun RobotCard(item: RobotItem, onOperation: () -> Unit) {
    val robot = item.robot
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${robot.id} · ${robot.name}", style = MaterialTheme.typography.titleMedium)
            if (robot.isCritical) {
                Text("⚠ Condición crítica", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelLarge)
            }
            Text("Sector: ${robot.sector}")
            Text("Batería: ${robot.battery}% · Estado: ${robot.status}")
            LinearProgressIndicator(progress = { (robot.battery / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
            Text("Antigüedad de telemetría: ${item.ageSeconds} s", style = MaterialTheme.typography.bodySmall)
            val inProgress = item.operation is OperationStatus.InProgress
            Button(onClick = onOperation, enabled = item.canRequest, modifier = Modifier.fillMaxWidth()) {
                Text(if (inProgress) "Solicitud en curso…" else "Solicitar operación")
            }
            if (inProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!item.canRequest && !inProgress) {
                Text("No se puede solicitar:", style = MaterialTheme.typography.labelMedium)
                item.blockReasons.forEach {
                    Text("• $it", style = MaterialTheme.typography.bodySmall)
                }
            }
            item.lastRefusal?.let { motivos ->
                Text("Último intento descartado: ${motivos.joinToString("; ")}",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            item.operation?.let { OperationResultText(it) }
        }
    }
}

@Composable
private fun OperationResultText(op: OperationStatus) {
    val hora = formatTime(op.at)
    val (texto, color) = when (op) {
        is OperationStatus.InProgress ->
            "Solicitud en curso (enviada $hora)" to MaterialTheme.colorScheme.onSurfaceVariant
        is OperationStatus.Accepted ->
            "Aceptada por el gateway ($hora): ${op.detail}. La aceptación no confirma la ejecución física." to
                MaterialTheme.colorScheme.primary
        is OperationStatus.Rejected ->
            "Rechazada explícitamente ($hora): ${op.detail}" to MaterialTheme.colorScheme.error
        is OperationStatus.Unknown ->
            "Resultado desconocido ($hora): ${op.reason}. No se sabe si la solicitud llegó; " +
                "no se reenvía automáticamente. Verificá el estado del robot antes de volver a solicitar." to
                MaterialTheme.colorScheme.tertiary
    }
    Text(texto, color = color, style = MaterialTheme.typography.bodySmall)
}
