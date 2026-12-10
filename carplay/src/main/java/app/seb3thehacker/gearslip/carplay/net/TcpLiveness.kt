package app.seb3thehacker.gearslip.carplay.net

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.net.Socket

/**
 * Turns on TCP keepalive for the long-lived CarPlay sockets, with short timers.
 *
 * Linux waits two hours before its first keepalive probe. When the car switches off or the phone
 * leaves its Wi-Fi, no reset arrives, so a reader would sit in read() and the car's screen would
 * stay frozen with nothing noticing. Probing after 10 s idle, every 3 s, giving up after 3 misses
 * (about 19 s), with a 20 s cap on unacknowledged data, notices that well after the car's own
 * 15 s AirPlay watchdog, so we never give up on a session the car still considers alive.
 *
 * Written for Gearslip.
 */
object TcpLiveness {
    // Linux's TCP_KEEPIDLE, TCP_KEEPINTVL and TCP_KEEPCNT; OsConstants doesn't name them.
    private const val TCP_KEEPIDLE = 4
    private const val TCP_KEEPINTVL = 5
    private const val TCP_KEEPCNT = 6

    private const val IDLE_SECONDS = 10
    private const val INTERVAL_SECONDS = 3
    private const val PROBES = 3
    private const val USER_TIMEOUT_MS = 20_000

    /** Never throws: a socket that can't be tuned still works, it just notices a dead car later. */
    fun configure(
        socket: Socket,
        label: String,
        log: (String) -> Unit,
    ) {
        runCatching { socket.keepAlive = true }
        try {
            // A duplicate of the socket's descriptor, closed afterwards; the socket keeps its own.
            ParcelFileDescriptor.fromSocket(socket).use { dup ->
                val fd = dup.fileDescriptor
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPIDLE, IDLE_SECONDS)
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPINTVL, INTERVAL_SECONDS)
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPCNT, PROBES)
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, OsConstants.TCP_USER_TIMEOUT, USER_TIMEOUT_MS)
            }
            log("TCP: $label keepalive on (idle ${IDLE_SECONDS}s, every ${INTERVAL_SECONDS}s, $PROBES probes)")
        } catch (e: Exception) {
            log("TCP: $label keepalive tuning failed (${e.javaClass.simpleName}: ${e.message})")
        }
    }
}
