package ar.edu.dai.robotmonitor.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ar.edu.dai.robotmonitor.RobotMonitorApp
import ar.edu.dai.robotmonitor.data.FleetSnapshot
import ar.edu.dai.robotmonitor.data.OperationPolicy
import ar.edu.dai.robotmonitor.data.Robot
import ar.edu.dai.robotmonitor.data.RobotRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException

enum class FleetStatus {
    INITIAL_LOADING,
    CONTENT,
    CONFIRMED_EMPTY,
    ERROR_NO_DATA,
    ERROR_WITH_DATA
}

enum class RobotFilter { ALL, CRITICAL }

sealed interface OperationStatus {
    val at: Long
    data class InProgress(override val at: Long) : OperationStatus
    data class Accepted(val detail: String, override val at: Long) : OperationStatus
    data class Rejected(val detail: String, override val at: Long) : OperationStatus
    data class Unknown(val reason: String, override val at: Long) : OperationStatus
}

data class RobotItem(
    val robot: Robot,
    val ageSeconds: Long,
    val blockReasons: List<String>,
    val operation: OperationStatus?,
    val lastRefusal: List<String>?
) {
    val canRequest: Boolean get() = blockReasons.isEmpty()
}

data class RobotUiState(
    val status: FleetStatus = FleetStatus.INITIAL_LOADING,
    val robots: List<Robot> = emptyList(),
    val lastSuccessAt: Long? = null,
    val refreshing: Boolean = false,
    val error: String? = null,
    val search: String = "",
    val filter: RobotFilter = RobotFilter.ALL,
    val visibleRobots: List<RobotItem> = emptyList(),
    val criticalCount: Int = 0,
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

private data class LocalState(
    val refreshing: Boolean = false,
    val error: String? = null,
    val operations: Map<String, OperationStatus> = emptyMap(),
    val refusals: Map<String, List<String>> = emptyMap(),
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

class RobotViewModel(
    private val repository: RobotRepository,
    private val savedState: SavedStateHandle,
    private val now: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    private val local = MutableStateFlow(LocalState())

    private val filter: StateFlow<RobotFilter> = savedState.getStateFlow(KEY_FILTER, RobotFilter.ALL)
    private val search: StateFlow<String> = savedState.getStateFlow(KEY_SEARCH, "")
    private val prefs = combine(filter, search) { f, q -> f to q }

    private val fleet: StateFlow<FleetSnapshot?> =
        repository.fleet.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val clock: Flow<Long> = flow {
        while (true) {
            emit(now())
            delay(1_000)
        }
    }

    val uiState: StateFlow<RobotUiState> =
        combine(repository.fleet, local, prefs, clock) { snapshot, l, (f, q), t ->
            buildState(snapshot, l, f, q, t)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RobotUiState(refreshing = true))

    init {
        actualizar()
    }

    fun actualizar() {
        if (local.value.refreshing) return
        local.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                repository.actualizarFlota()
                local.update { it.copy(error = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(error = describirError(e)) }
            } finally {
                local.update { it.copy(refreshing = false) }
            }
        }
    }

    fun solicitar(id: String) {
        val t = now()
        val robot = fleet.value?.robots?.firstOrNull { it.id == id }
        val enCurso = local.value.operations[id] is OperationStatus.InProgress
        val motivos = OperationPolicy.motivosDeBloqueo(robot, t, enCurso)
        if (motivos.isNotEmpty()) {
            local.update { it.copy(refusals = it.refusals + (id to motivos)) }
            return
        }
        local.update {
            it.copy(
                operations = it.operations + (id to OperationStatus.InProgress(t)),
                refusals = it.refusals - id
            )
        }
        viewModelScope.launch {
            val resultado = try {
                val reply = repository.solicitarOperacion(id)
                if (reply.accepted) OperationStatus.Accepted(reply.detail, now())
                else OperationStatus.Rejected(reply.detail, now())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OperationStatus.Unknown(describirFallaOperacion(e), now())
            }
            local.update { it.copy(operations = it.operations + (id to resultado)) }
        }
    }

    fun consultarOperador() {
        if (local.value.operatorLoading) return
        local.update { it.copy(operatorLoading = true, operatorMessage = "Consultando operador...") }
        viewModelScope.launch {
            try {
                val info = repository.consultarOperador()
                local.update { it.copy(operatorMessage = "${info.origin}: ${info.name} (${info.username})") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(operatorMessage = "No se pudo consultar el operador.") }
            } finally {
                local.update { it.copy(operatorLoading = false) }
            }
        }
    }

    fun onSearchChange(text: String) {
        savedState[KEY_SEARCH] = text
    }

    fun onFilterChange(newFilter: RobotFilter) {
        savedState[KEY_FILTER] = newFilter
    }

    private fun buildState(
        snapshot: FleetSnapshot, l: LocalState, f: RobotFilter, q: String, t: Long
    ): RobotUiState {
        val visible = snapshot.robots
            .filter { f == RobotFilter.ALL || it.isCritical }
            .filter { it.name.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
            .map { robot ->
                val op = l.operations[robot.id]
                RobotItem(
                    robot = robot,
                    ageSeconds = ((t - robot.updatedAt) / 1000L).coerceAtLeast(0),
                    blockReasons = OperationPolicy.motivosDeBloqueo(
                        robot, t, op is OperationStatus.InProgress
                    ),
                    operation = op,
                    lastRefusal = l.refusals[robot.id]
                )
            }
        val hasData = snapshot.lastSuccessAt != null || snapshot.robots.isNotEmpty()
        val status = when {
            l.error != null && hasData -> FleetStatus.ERROR_WITH_DATA
            l.error != null -> FleetStatus.ERROR_NO_DATA
            !hasData -> FleetStatus.INITIAL_LOADING
            snapshot.robots.isEmpty() -> FleetStatus.CONFIRMED_EMPTY
            else -> FleetStatus.CONTENT
        }
        return RobotUiState(
            status = status,
            robots = snapshot.robots,
            lastSuccessAt = snapshot.lastSuccessAt,
            refreshing = l.refreshing,
            error = l.error,
            search = q,
            filter = f,
            visibleRobots = visible,
            criticalCount = snapshot.robots.count { it.isCritical },
            operatorLoading = l.operatorLoading,
            operatorMessage = l.operatorMessage
        )
    }

    private fun describirError(e: Exception): String = when (e) {
        is HttpException -> "Error HTTP ${e.code()} al consultar la flota"
        is SocketTimeoutException -> "Tiempo de espera agotado al consultar la flota"
        is IOException -> "Falla de comunicación: ${e.message ?: "sin detalle"}"
        else -> "Respuesta inválida: ${e.message ?: e::class.java.simpleName}"
    }

    private fun describirFallaOperacion(e: Exception): String = when (e) {
        is SocketTimeoutException -> "Sin respuesta del gateway (timeout)"
        is HttpException -> "Respuesta HTTP ${e.code()} sin confirmación"
        is IOException -> "Falla de comunicación: ${e.message ?: "sin detalle"}"
        else -> "Respuesta no interpretable: ${e.message ?: e::class.java.simpleName}"
    }

    companion object {
        private const val KEY_FILTER = "filter"
        private const val KEY_SEARCH = "search"

        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as RobotMonitorApp
                RobotViewModel(app.repository, createSavedStateHandle())
            }
        }
    }
}
