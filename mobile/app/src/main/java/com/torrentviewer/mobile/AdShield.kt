package com.torrentviewer.mobile

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.torrentviewer.core.AD_FILTER_DNS
import com.torrentviewer.core.DNS_FALLBACK
import com.torrentviewer.core.buildIpv4UdpReply
import com.torrentviewer.core.parseIpv4Udp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * System-wide ad blocking without the WireGuard tunnel (the owner's ask). Android gives an app one VPN slot, so this
 * can't run alongside the WireGuard VPN — [Vpn] hands the slot over: ad blocking rides the tunnel's DNS while the VPN
 * is on, and this tiny DNS-only VPN takes over when it's off.
 */
object AdShield {
    private val _on = MutableStateFlow(false)
    /** Whether the DNS-only shield is up, for Settings. */
    val on: StateFlow<Boolean> = _on
    internal fun mark(v: Boolean) { _on.value = v }

    /** Whether the phone has let this app be a VPN yet (the same consent WireGuard uses). */
    fun ready(context: Context): Boolean = VpnService.prepare(context) == null

    fun start(context: Context) {
        if (!ready(context)) return
        runCatching { context.startService(Intent(context, AdShieldService::class.java).setAction(AdShieldService.START)) }
    }

    fun stop(context: Context) {
        // Close the live TUN fd directly first (instant kernel disconnect), then stopService cleanly.
        AdShieldService.forceStopActive()
        mark(false)
        runCatching { context.stopService(Intent(context, AdShieldService::class.java)) }
    }
}

/**
 * A DNS-only VPN: it routes just the phone's DNS traffic ([TUN_DNS] is the only route), relays each query to an
 * ad-filtering resolver over a protected socket (so the name resolves — or doesn't, if it's an ad host — the same way
 * everywhere), and writes the answer back. Every other packet is left untouched.
 */
class AdShieldService : VpnService() {
    @Volatile private var running = false
    private var pfd: ParcelFileDescriptor? = null
    private var pool: java.util.concurrent.ExecutorService? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> bringUp()
            else -> { teardown(); stopSelf() }
        }
        return START_NOT_STICKY
    }

    private fun bringUp() {
        if (running) return
        val fd = runCatching {
            Builder()
                .setSession("WatchHub ad blocking")
                .addAddress(TUN_SELF, 24)
                .addDnsServer(TUN_DNS)
                .addRoute(TUN_DNS, 32)
                .setBlocking(true)
                .establish()
        }.getOrNull() ?: return
        pfd = fd
        running = true
        activeInstance = this
        pool = Executors.newFixedThreadPool(8)
        AdShield.mark(true)
        Thread { pump(fd) }.apply { isDaemon = true }.start()
    }

    /** Reads DNS queries off the tunnel and hands each to the pool, which relays it and writes the reply back. */
    private fun pump(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val writeLock = Any()
        // Every ad-filtering resolver first, then plain public ones: a query is sent to each in turn until one answers,
        // so a single unreachable resolver can no longer take all of the phone's DNS down with it (the owner hit
        // google.com failing to resolve with the shield on). The filtering ones lead, so ads stay blocked whenever
        // AdGuard can be reached; the fallback runs only when every filtering resolver is unreachable.
        val upstreams = (AD_FILTER_DNS + DNS_FALLBACK).mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
        val buf = ByteArray(32_767)
        while (running && upstreams.isNotEmpty()) {
            val n = runCatching { input.read(buf) }.getOrNull() ?: break
            if (n <= 0) continue
            val packet = buf.copyOf(n)   // the buffer is reused by the next read, so hand the worker its own copy
            pool?.execute {
                val env = parseIpv4Udp(packet, packet.size) ?: return@execute
                if (env.dstPort != 53) return@execute
                val reply = relay(env.payload, upstreams) ?: return@execute
                val out = buildIpv4UdpReply(env, reply)
                synchronized(writeLock) { runCatching { output.write(out) } }
            }
        }
        runCatching { input.close() }
        runCatching { output.close() }
    }

    /**
     * Sends one DNS query to each resolver in turn, over a protected socket (which bypasses the tunnel so the relay
     * can't loop back into itself), and returns the first reply that comes within [DNS_TIMEOUT_MS]. Null when none
     * answer — the query is then dropped, as before, rather than a wrong answer being invented.
     */
    private fun relay(query: ByteArray, upstreams: List<InetAddress>): ByteArray? {
        for (server in upstreams) {
            if (!running) return null
            val reply = runCatching {
                DatagramSocket().use { sock ->
                    protect(sock)
                    sock.soTimeout = DNS_TIMEOUT_MS
                    sock.send(DatagramPacket(query, query.size, server, 53))
                    val rb = ByteArray(32_767)
                    val rp = DatagramPacket(rb, rb.size)
                    sock.receive(rp)
                    rb.copyOf(rp.length)
                }
            }.getOrNull()
            if (reply != null) return reply
        }
        return null
    }

    private fun teardown() {
        running = false
        if (activeInstance === this) activeInstance = null
        AdShield.mark(false)
        runCatching { pool?.shutdownNow() }
        pool = null
        runCatching { pfd?.close() }
        pfd = null
    }

    // Another VPN (WireGuard) took the slot, or the system tore us down.
    override fun onRevoke() { teardown(); stopSelf() }
    override fun onDestroy() { teardown(); super.onDestroy() }

    companion object {
        @Volatile private var activeInstance: AdShieldService? = null

        fun forceStopActive() {
            activeInstance?.let { svc ->
                svc.teardown()
                runCatching { svc.stopSelf() }
            }
        }

        const val START = "com.torrentviewer.mobile.ADSHIELD_START"
        const val STOP = "com.torrentviewer.mobile.ADSHIELD_STOP"
        private const val TUN_SELF = "10.111.222.1"
        private const val TUN_DNS = "10.111.222.2"
        // Short per-resolver wait so a dead one is given up on quickly and the next is tried — the first reachable
        // resolver still answers in well under a second, so lookups stay fast.
        private const val DNS_TIMEOUT_MS = 2_000
    }
}
