package ar.edu.dai.robotmonitor.data

object OperationPolicy {
    const val MIN_BATTERY = 20
    const val MAX_TELEMETRY_AGE_MS = 30_000L

    fun motivosDeBloqueo(robot: Robot?, now: Long, solicitudEnCurso: Boolean): List<String> {
        if (robot == null) return listOf("El robot no está en la última flota válida")
        val motivos = mutableListOf<String>()
        if (robot.status != "IDLE") motivos += "Estado ${robot.status} (se requiere IDLE)"
        if (robot.battery < MIN_BATTERY) motivos += "Batería ${robot.battery}% (mínimo $MIN_BATTERY%)"
        val edad = now - robot.updatedAt
        if (edad > MAX_TELEMETRY_AGE_MS) {
            motivos += "Telemetría de ${edad / 1000} s (máximo ${MAX_TELEMETRY_AGE_MS / 1000} s)"
        }
        if (solicitudEnCurso) motivos += "Ya hay una solicitud en curso para este robot"
        return motivos
    }
}
