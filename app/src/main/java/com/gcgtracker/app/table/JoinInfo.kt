package com.gcgtracker.app.table

/** What the Join dialog shows: the phone page's URL, or why there is none yet. */
sealed interface JoinInfo {
    val message: String

    data class Ready(val url: String) : JoinInfo {
        override val message get() = url
    }

    data object NoWifi : JoinInfo {
        override val message get() = "Connect the tablet to Wi-Fi"
    }

    data object Starting : JoinInfo {
        override val message get() = "Starting server…"
    }

    companion object {
        /**
         * [address] from [com.gcgtracker.app.net.LocalAddress.current], [port] from
         * [com.gcgtracker.app.AppGraph.port]. A missing address wins: it is the one the players can fix.
         */
        fun of(address: String?, port: Int?): JoinInfo = when {
            address == null -> NoWifi
            port == null -> Starting
            else -> Ready("http://$address:$port/")
        }
    }
}
