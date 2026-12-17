package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.local.RobotDao
import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.mock.OperatorSource
import ar.edu.dai.robotmonitor.remote.ApiClient
import ar.edu.dai.robotmonitor.remote.RobotDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class Robot(
    val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
) {
    val isCritical: Boolean get() = status == "ERROR" || battery < CRITICAL_BATTERY

    companion object { const val CRITICAL_BATTERY = 20 }
}

data class FleetSnapshot(val robots: List<Robot>, val lastSuccessAt: Long?)

data class OperationResult(val accepted: Boolean, val detail: String)

data class OperatorInfo(val origin: String, val name: String, val username: String)

class RobotRepository(
    private val client: ApiClient,
    private val dao: RobotDao,
    private val now: () -> Long = { System.currentTimeMillis() }
) {

    val fleet: Flow<FleetSnapshot> =
        combine(dao.observarTodos(), dao.observarSync()) { robots, sync ->
            FleetSnapshot(robots.map { it.toDomain() }, sync?.lastSuccessAt)
        }

    suspend fun actualizarFlota() {
        val remotos = client.api.obtenerRobots()
        dao.reemplazarFlota(remotos.map { it.toEntity() }, now())
    }

    suspend fun solicitarOperacion(id: String): OperationResult {
        val reply = client.api.solicitarOperacion(id)
        return OperationResult(reply.accepted, reply.detail)
    }

    suspend fun consultarOperador(): OperatorInfo {
        val publico = client.operatorSource() == OperatorSource.PUBLIC
        val origen = if (publico) "HTTPS público" else "Mock local"
        val api = if (publico) client.publicOperator else client.mockOperator
        val ficha = api.consultarOperador()
        return OperatorInfo(origen, ficha.name, ficha.username)
    }
}

private fun RobotDto.toEntity() = RobotEntity(id, name, sector, battery, status, updatedAt)
private fun RobotEntity.toDomain() = Robot(id, name, sector, battery, status, updatedAt)
