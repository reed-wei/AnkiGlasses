package com.example.ankiglasses

internal class G2Setup {
    enum class Stage { CONNECTING, SERVICES, NOTIFICATIONS, MTU, READY }

    var stage = Stage.CONNECTING
        private set
    var maxWrite = 20
        private set
    private var hasMtu = false

    fun connected(): Boolean = advance(Stage.CONNECTING, Stage.SERVICES)

    fun servicesDiscovered(): Boolean = advance(Stage.SERVICES, Stage.NOTIFICATIONS)

    fun notificationsEnabled(): Boolean = advance(
        Stage.NOTIFICATIONS, if (hasMtu) Stage.READY else Stage.MTU
    )

    fun mtuChanged(mtu: Int?): Boolean {
        if (mtu != null && mtu >= 23) {
            maxWrite = mtu - 3
            hasMtu = true
        }
        return finishMtu()
    }

    fun finishMtu(): Boolean = advance(Stage.MTU, Stage.READY)

    private fun advance(from: Stage, to: Stage): Boolean {
        if (stage != from) return false
        stage = to
        return true
    }
}
