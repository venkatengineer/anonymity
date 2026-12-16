package com.veil.vault.core.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.veil.vault.core.security.SecurityAuditLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class FreeDnsResolver(
    val displayName: String,
    val upstreamIp: String,
    val sniHost: String,
    val port: Int = 853
) {
    QUAD9("Quad9 Free DNS (9.9.9.9:853)", "9.9.9.9", "dns.quad9.net"),
    CLOUDFLARE("Cloudflare Free DNS (1.1.1.1:853)", "1.1.1.1", "cloudflare-dns.com")
}

data class FreeDnsShieldStatus(
    val isActive: Boolean = false,
    val resolver: FreeDnsResolver = FreeDnsResolver.QUAD9,
    val forwardedQueries: Long = 0L,
    val errorMessage: String? = null
)

/**
 * Free, zero-account Android [VpnService] implementing an Encrypted DNS-over-TLS (DoT)
 * resolver shield (`10.120.0.1` -> Quad9/Cloudflare port 853 TLS).
 *
 * Scope honesty:
 * - Encrypts DNS queries without any paid subscription or untrusted proxy.
 * - Captures ONLY DNS traffic (`10.120.0.1/32`) and therefore does NOT mask external IP
 *   or encrypt non-DNS connections (use WireGuard full tunnel for full IP/traffic protection).
 */
class VeilFreeDnsVpnService : VpnService() {

    private var tunInterface: ParcelFileDescriptor? = null
    private var workerJob: Job? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopShield()
            return START_NOT_STICKY
        }

        val resolverName = intent?.getStringExtra(EXTRA_RESOLVER)
        val resolver = FreeDnsResolver.entries.firstOrNull { it.name == resolverName }
            ?: FreeDnsResolver.QUAD9

        startForegroundStatus(resolver)
        startTunnelAndForwarder(resolver)
        return START_STICKY
    }

    override fun onRevoke() {
        stopShield()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopShield()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTunnelAndForwarder(resolver: FreeDnsResolver) {
        tunInterface?.let { runCatching { it.close() } }
        workerJob?.cancel()

        val pfd = runCatching {
            Builder()
                .setSession("248 Encrypted DNS Shield")
                .setMtu(1500)
                .addAddress(LOCAL_TUN_IP, 32)
                .addDnsServer(LOCAL_DNS_SERVER)
                .addRoute(LOCAL_DNS_SERVER, 32)
                .addDisallowedApplication(packageName)
                .establish()
        }.getOrElse { err ->
            _shieldStatus.value = FreeDnsShieldStatus(
                isActive = false,
                resolver = resolver,
                errorMessage = err.message ?: "Unable to establish local DNS VPN interface."
            )
            stopSelf()
            return
        }

        if (pfd == null) {
            _shieldStatus.value = FreeDnsShieldStatus(
                isActive = false,
                resolver = resolver,
                errorMessage = "Android VPN permission is not granted."
            )
            stopSelf()
            return
        }

        tunInterface = pfd
        _shieldStatus.value = FreeDnsShieldStatus(
            isActive = true,
            resolver = resolver,
            forwardedQueries = 0L,
            errorMessage = null
        )
        SecurityAuditLogger.event("FreeDnsVpn", "Started Free DNS Shield resolver=${resolver.sniHost}")

        workerJob = serviceScope.launch {
            val input = FileInputStream(pfd.fileDescriptor)
            val output = FileOutputStream(pfd.fileDescriptor)
            val buffer = ByteArray(32767)
            val writeLock = Any()

            while (isActive) {
                val len = runCatching { input.read(buffer) }.getOrElse { -1 }
                if (len <= 0) {
                    if (len < 0) break
                    continue
                }
                val parsed = DnsPacketCodec.parseIpv4UdpDnsQuery(buffer, len) ?: continue
                launch {
                    val replyPayload = forwardOverTls(parsed.dnsPayload, resolver) ?: return@launch
                    val replyPacket = DnsPacketCodec.buildIpv4UdpDnsResponse(parsed, replyPayload)
                    synchronized(writeLock) {
                        runCatching {
                            output.write(replyPacket)
                            output.flush()
                        }
                    }
                    _shieldStatus.value = _shieldStatus.value.copy(
                        forwardedQueries = _shieldStatus.value.forwardedQueries + 1L
                    )
                }
            }
        }
    }

    private fun forwardOverTls(dnsPayload: ByteArray, resolver: FreeDnsResolver): ByteArray? {
        return runCatching {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val socket = factory.createSocket() as SSLSocket
            protect(socket)
            socket.use { tlsSocket ->
                tlsSocket.soTimeout = 4_000
                val params = tlsSocket.sslParameters
                params.serverNames = listOf(SNIHostName(resolver.sniHost))
                params.endpointIdentificationAlgorithm = "HTTPS"
                tlsSocket.sslParameters = params

                tlsSocket.connect(InetSocketAddress(resolver.upstreamIp, resolver.port), 4_000)
                tlsSocket.startHandshake()

                val out = DataOutputStream(tlsSocket.outputStream)
                out.writeShort(dnsPayload.size)
                out.write(dnsPayload)
                out.flush()

                val din = DataInputStream(tlsSocket.inputStream)
                val respLen = din.readUnsignedShort()
                if (respLen <= 0 || respLen > 16_384) return@use null
                ByteArray(respLen).also { din.readFully(it) }
            }
        }.onFailure { err ->
            SecurityAuditLogger.warn("FreeDnsVpn", "DoT query failed: ${err.message}")
        }.getOrNull()
    }

    private fun stopShield() {
        workerJob?.cancel()
        workerJob = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        _shieldStatus.value = _shieldStatus.value.copy(isActive = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundStatus(resolver: FreeDnsResolver) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "248 Encrypted DNS Shield",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Encrypted DNS Active")
            .setContentText("${resolver.displayName} (DNS-over-TLS)")
            .setOngoing(true)
            .setSilent(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    companion object {
        private const val LOCAL_TUN_IP = "10.120.0.2"
        private const val LOCAL_DNS_SERVER = "10.120.0.1"
        private const val CHANNEL_ID = "veil_free_dns_vpn"
        private const val NOTIFICATION_ID = 4202
        const val ACTION_START = "com.veil.vault.action.START_FREE_DNS_VPN"
        const val ACTION_STOP = "com.veil.vault.action.STOP_FREE_DNS_VPN"
        const val EXTRA_RESOLVER = "extra_resolver"

        private val _shieldStatus = MutableStateFlow(FreeDnsShieldStatus())
        val shieldStatus: StateFlow<FreeDnsShieldStatus> = _shieldStatus.asStateFlow()

        fun start(context: Context, resolver: FreeDnsResolver) {
            val intent = Intent(context, VeilFreeDnsVpnService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESOLVER, resolver.name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, VeilFreeDnsVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
