package com.veil.vault

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.browser.BrowserUrlSanitizer
import com.veil.vault.core.browser.GeckoBrowserSessionManager
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.decoy.DecoyGameEngine
import com.veil.vault.core.decoy.MoveDirection
import com.veil.vault.core.motion.MotionDetector
import com.veil.vault.core.motion.VeilEmergencyLockManager
import com.veil.vault.core.network.DeviceChallengeAuthenticator
import com.veil.vault.core.session.LaunchRoute
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultSessionState
import com.veil.vault.core.session.VeilAppState
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.core.wipe.WipeStateStore
import com.veil.vault.core.vpn.AndroidVpnPermissionManager
import com.veil.vault.core.vpn.DnsPacketCodec
import com.veil.vault.core.vpn.WireGuardConfigValidator
import com.veil.vault.core.vpn.WireGuardVpnManager
import com.veil.vault.data.repository.ApprovedDeviceRepositoryImpl
import com.veil.vault.data.repository.SecuritySettingsRepositoryImpl
import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.repository.DeviceApprovalStatus
import com.veil.vault.domain.repository.DeviceConnectionType
import com.veil.vault.domain.repository.VpnConnectionState
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.testutil.FakeTimeProvider
import com.veil.vault.testutil.FakeVpnBackendAdapter
import com.veil.vault.testutil.InMemoryRootKeyStore
import com.veil.vault.testutil.createInMemoryVeilDatabase
import com.wireguard.android.backend.Tunnel
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.charset.StandardCharsets
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class Phase2PrivacyModulesTest {

    private lateinit var context: Context
    private lateinit var db: VeilDatabase
    private lateinit var aes: AesGcmCipher
    private lateinit var keyHierarchy: KeyHierarchyManager
    private lateinit var timeProvider: FakeTimeProvider
    private lateinit var sessionManager: SessionManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = createInMemoryVeilDatabase(context)
        aes = AesGcmCipher()
        keyHierarchy = KeyHierarchyManager(
            rootKeyStore = InMemoryRootKeyStore(aes),
            aesGcmCipher = aes,
            keyRegistryDaoProvider = Provider { db.keyRegistryDao() }
        )
        timeProvider = FakeTimeProvider()
        sessionManager = SessionManager(timeProvider)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun browserUrlSanitizer_blocksUnsafeSchemes_andEnforcesHttpsOnly() {
        assertThat(BrowserUrlSanitizer.isNavigationAllowed("file:///data/data/com.veil.vault/files", true)).isFalse()
        assertThat(BrowserUrlSanitizer.isNavigationAllowed("content://com.veil.vault/secret", true)).isFalse()
        assertThat(BrowserUrlSanitizer.isNavigationAllowed("javascript:alert(1)", true)).isFalse()
        assertThat(BrowserUrlSanitizer.isNavigationAllowed("http://example.com", true)).isFalse()
        assertThat(BrowserUrlSanitizer.isNavigationAllowed("http://example.com", false)).isTrue()
        assertThat(BrowserUrlSanitizer.isNavigationAllowed("https://duckduckgo.com/", true)).isTrue()

        assertThat(BrowserUrlSanitizer.normalizeInputToUrl("file:///etc/passwd", true)).isNull()
        assertThat(BrowserUrlSanitizer.normalizeInputToUrl("privacy search", true))
            .isEqualTo("https://duckduckgo.com/?q=privacy%20search")
        assertThat(BrowserUrlSanitizer.normalizeInputToUrl("http://eff.org", true))
            .isEqualTo("https://eff.org")
    }

    @Test
    fun browserDiskCleanup_removesCacheAndSessionFolders() {
        val browserManager = GeckoBrowserSessionManager(context)
        val geckoCache = File(context.cacheDir, "gecko").apply { mkdirs() }
        File(geckoCache, "cookies.sqlite").writeText("session-cookie")
        val mozillaFiles = File(context.filesDir, "mozilla").apply { mkdirs() }
        File(mozillaFiles, "cache.bin").writeText("cached")

        browserManager.clearBrowserDiskArtifacts()
        assertThat(geckoCache.exists()).isFalse()
        assertThat(mozillaFiles.exists()).isFalse()
    }

    @Test
    fun decoyGame_operatesIndependently_andTracksScore() {
        val game = DecoyGameEngine(context)
        game.wipeGameData()
        val initial = game.state.value
        assertThat(initial.grid.count { it != 0 }).isEqualTo(2)

        // Try directions until a move succeeds
        val moved = MoveDirection.entries.any { game.move(it) }
        assertThat(moved).isTrue()
        assertThat(game.state.value.moves).isEqualTo(1)
    }

    @Test
    fun vpnManager_validatesDns_encryptsPrivateKey_andDetectsUnexpectedDisconnect() = runTest {
        val backend = FakeVpnBackendAdapter()
        val vpnManager = WireGuardVpnManager(
            context = null,
            backend = backend,
            permissionManager = AndroidVpnPermissionManager(backend),
            vpnConfigDaoProvider = Provider { db.vpnConfigDao() },
            securityConfigDaoProvider = Provider { db.securityConfigDao() },
            keyHierarchyManager = keyHierarchy,
            timeProvider = timeProvider,
            ioDispatcher = Dispatchers.Unconfined
        )

        val serverKey = KeyPair().publicKey.toBase64()
        val (clientPriv, _) = vpnManager.generateClientKeyPairBase64()

        // Missing DNS rejected when DNS protection is enabled
        val missingDns = vpnManager.saveProfile(
            VpnProfileInput(
                profileName = "Strict VPN",
                endpointHostPort = "vpn.example.org:51820",
                serverPublicKey = serverKey,
                clientPrivateKey = clientPriv,
                clientAddressCidr = "10.8.0.2/32",
                dnsServers = ""
            )
        )
        assertThat(missingDns.isFailure).isTrue()

        // Valid full-tunnel IPv4 + IPv6 + explicit DNS config succeeds
        val saved = vpnManager.saveProfile(
            VpnProfileInput(
                profileName = "Strict VPN",
                endpointHostPort = "vpn.example.org:51820",
                serverPublicKey = serverKey,
                clientPrivateKey = clientPriv,
                clientAddressCidr = "10.8.0.2/32",
                dnsServers = "10.8.0.1",
                allowedIps = "0.0.0.0/0, ::/0"
            )
        )
        assertThat(saved.isSuccess).isTrue()

        // Verify stored DB row does NOT contain plaintext WireGuard private key
        val dbEntity = db.vpnConfigDao().getById()!!
        assertThat(String(dbEntity.encryptedClientPrivateKey, StandardCharsets.UTF_8))
            .doesNotContain(clientPriv)

        // Missing Android VPN permission blocks connect cleanly
        backend.permissionIntent = Intent("android.net.VpnService")
        assertThat(vpnManager.connect().isFailure).isTrue()
        assertThat(vpnManager.status.value.isTrafficProtected).isFalse()

        // Grant VPN permission -> connect succeeds
        backend.permissionIntent = null
        backend.alwaysOn = true
        backend.lockdown = true
        backend.stats = com.veil.vault.core.vpn.VpnBackendStats(1024L, 2048L, latestHandshakeEpochMs = timeProvider.wallClockEpochMs())
        assertThat(vpnManager.connect().isSuccess).isTrue()
        assertThat(vpnManager.status.value.state).isEqualTo(VpnConnectionState.CONNECTED)
        assertThat(vpnManager.status.value.isTrafficProtected).isTrue()
        assertThat(vpnManager.status.value.dnsProtectionActive).isTrue()
        assertThat(vpnManager.status.value.ipv6CoveredByTunnel).isTrue()
        assertThat(vpnManager.status.value.osLockdownEnabled).isTrue()

        // Simulate unexpected drop (not user-initiated)
        vpnManager.handleTunnelStateChange(Tunnel.State.DOWN)
        assertThat(vpnManager.status.value.state).isEqualTo(VpnConnectionState.UNEXPECTEDLY_DISCONNECTED)
        assertThat(vpnManager.status.value.isTrafficProtected).isFalse()

        // Simulate network loss -> recovery check when backend down
        backend.currentState = Tunnel.State.UP
        vpnManager.connect()
        vpnManager.onUnderlyingNetworkLost()
        assertThat(vpnManager.status.value.state).isEqualTo(VpnConnectionState.RECONNECTING)
        assertThat(vpnManager.status.value.isTrafficProtected).isFalse()

        // Reconnect and removeConfiguration cleanup
        assertThat(vpnManager.reconnect().isSuccess).isTrue()
        assertThat(vpnManager.status.value.state).isEqualTo(VpnConnectionState.CONNECTED)
        vpnManager.removeConfiguration()
        assertThat(vpnManager.status.value.profile).isNull()
        assertThat(vpnManager.status.value.state).isEqualTo(VpnConnectionState.DISCONNECTED)

        // Import raw .conf wg-quick profile
        val rawConf = """
            [Interface]
            PrivateKey = $clientPriv
            Address = 10.8.0.2/32
            DNS = 10.8.0.1

            [Peer]
            PublicKey = $serverKey
            Endpoint = vpn.example.org:51820
            AllowedIPs = 0.0.0.0/0, ::/0
            PersistentKeepalive = 25
        """.trimIndent()
        assertThat(vpnManager.importWgQuickConfig("Imported Conf", rawConf).isSuccess).isTrue()
        assertThat(vpnManager.status.value.profile?.isConfigured).isTrue()
    }

    @Test
    fun wireGuardValidator_rejectsBadEndpointAndKeys() {
        val res = WireGuardConfigValidator.validate(
            VpnProfileInput(
                profileName = "Bad",
                endpointHostPort = "missing-port",
                serverPublicKey = "not-base64",
                clientPrivateKey = "bad",
                clientAddressCidr = "10.0.0.2",
                dnsServers = "1.1.1.1"
            ),
            requireDnsProtection = true
        )
        assertThat(res.isValid).isFalse()
    }

    @Test
    fun approvedDevices_verifiesEd25519Signatures_andEnforcesRevocation() = runTest {
        val auth = DeviceChallengeAuthenticator(aes)
        val repo = ApprovedDeviceRepositoryImpl(
            approvedDeviceDaoProvider = Provider { db.approvedDeviceDao() },
            authenticator = auth,
            timeProvider = timeProvider
        )

        val peerKeyPair = auth.generateEd25519KeyPair()
        val peerPubBase64 = auth.encodePublicKeyBase64(peerKeyPair.public)

        // Spoofable name alone with invalid key must fail
        val badReg = repo.registerPendingOrApproveDevice(
            displayName = "BT-Headset-Name",
            publicKeyIdentity = "00:11:22:33:44:55",
            connectionType = DeviceConnectionType.BLUETOOTH,
            approveImmediately = true
        )
        assertThat(badReg.isFailure).isTrue()

        val reg = repo.registerPendingOrApproveDevice(
            displayName = "Trusted Companion",
            publicKeyIdentity = peerPubBase64,
            connectionType = DeviceConnectionType.LOCAL_PEER,
            approveImmediately = true
        ).getOrThrow()
        assertThat(reg.approvalStatus).isEqualTo(DeviceApprovalStatus.APPROVED)

        val challenge = auth.generateChallengeNonce()
        val validSig = auth.signChallenge(peerKeyPair.private, challenge)
        assertThat(repo.authenticateDeviceChallenge(reg.deviceId, challenge, validSig)).isTrue()

        // Tampered signature rejected
        val badSig = validSig.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        assertThat(repo.authenticateDeviceChallenge(reg.deviceId, challenge, badSig)).isFalse()

        // Revoked device cannot authenticate even with valid signature
        repo.revokeDevice(reg.deviceId)
        assertThat(repo.authenticateDeviceChallenge(reg.deviceId, challenge, validSig)).isFalse()
    }

    @Test
    fun motionDetector_filtersNormalHandling_andTriggersEmergencyLockOnSustainedSpikes() = runTest {
        val detector = MotionDetector(cooldownMs = 3_000L)

        // Normal walking / gravity variations must NOT trigger (initializes adaptive gravity filter)
        repeat(10) { i ->
            assertThat(
                detector.onAccelerometerSample(0.5f, 9.9f, 1.2f, i * 100L, MotionSensitivity.MEDIUM)
            ).isFalse()
        }

        // Gentle table placement (single brief bump) must NOT trigger
        assertThat(
            detector.onAccelerometerSample(0f, 35f, 0f, 2000L, MotionSensitivity.MEDIUM)
        ).isFalse()

        // Second spike outside 550ms window must NOT trigger
        assertThat(
            detector.onAccelerometerSample(0f, 35f, 0f, 2700L, MotionSensitivity.MEDIUM)
        ).isFalse()

        // Sustained rapid snatch/shake within 550ms window triggers lock (calibrated 1.25g excess after adaptive filter)
        assertThat(
            detector.onAccelerometerSample(0f, 35f, 0f, 2900L, MotionSensitivity.MEDIUM)
        ).isTrue()

        // Cooldown suppresses immediate re-trigger
        assertThat(
            detector.onAccelerometerSample(0f, 35f, 0f, 3100L, MotionSensitivity.MEDIUM)
        ).isFalse()

        // Verify linear acceleration path handles gravity-free hardware events after cooldown
        detector.reset()
        assertThat(
            detector.onLinearAccelerationSample(0f, 18f, 0f, 100L, MotionSensitivity.MEDIUM)
        ).isFalse()
        assertThat(
            detector.onLinearAccelerationSample(0f, 20f, 0f, 300L, MotionSensitivity.MEDIUM)
        ).isTrue()

        // Verify EmergencyLockManager revokes Vault and App sessions and returns state to DECOY_GAME without wiping
        val settingsRepo = SecuritySettingsRepositoryImpl(Provider { db.securityConfigDao() }, sessionManager)
        val wipeStore = WipeStateStore(context).apply { clearMarker() }
        val stateController = VeilAppStateController(sessionManager, wipeStore).apply {
            resolveInitialState(isSetupComplete = true)
        }
        val emergencyLock = VeilEmergencyLockManager(
            appStateController = stateController,
            browserSessionManager = GeckoBrowserSessionManager(context),
            settingsRepository = settingsRepo
        )
        val appTok = sessionManager.startAppSession(LaunchRoute.BROWSER)
        stateController.onBrowserAuthenticated(appTok)
        val cap = sessionManager.unlockVault(aes.generateRandomKey256(), 120L)
        stateController.onVaultUnlocked(cap)

        emergencyLock.triggerEmergencyLock("motion_test")
        assertThat(cap.isRevoked).isTrue()
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)
        assertThat(sessionManager.isAppSessionValid()).isFalse()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.DECOY_GAME)
        assertThat(wipeStore.isWipePending()).isFalse()
    }

    @Test
    fun dnsPacketCodec_parsesIpv4UdpDnsQueryAndComputesValidResponseChecksums() {
        val dnsQueryPayload = byteArrayOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        val udpLen = 8 + dnsQueryPayload.size
        val totalLen = 20 + udpLen
        val packet = ByteArray(totalLen)
        packet[0] = 0x45.toByte()
        packet[2] = ((totalLen ushr 8) and 0xFF).toByte()
        packet[3] = (totalLen and 0xFF).toByte()
        packet[9] = 17.toByte()
        // src = 10.120.0.2, dst = 10.120.0.1
        packet[12] = 10; packet[13] = 120; packet[14] = 0; packet[15] = 2
        packet[16] = 10; packet[17] = 120; packet[18] = 0; packet[19] = 1
        // srcPort = 43210 (0xA8CA), dstPort = 53 (0x0035)
        packet[20] = 0xA8.toByte(); packet[21] = 0xCA.toByte()
        packet[22] = 0x00; packet[23] = 0x35
        packet[24] = ((udpLen ushr 8) and 0xFF).toByte()
        packet[25] = (udpLen and 0xFF).toByte()
        System.arraycopy(dnsQueryPayload, 0, packet, 28, dnsQueryPayload.size)

        val parsed = DnsPacketCodec.parseIpv4UdpDnsQuery(packet, totalLen)!!
        assertThat(parsed.srcPort).isEqualTo(43210)
        assertThat(parsed.dstPort).isEqualTo(53)
        assertThat(parsed.dnsPayload).isEqualTo(dnsQueryPayload)

        val fakeReplyPayload = byteArrayOf(0x12, 0x34, 0x81.toByte(), 0x80.toByte(), 0x00, 0x01)
        val respPacket = DnsPacketCodec.buildIpv4UdpDnsResponse(parsed, fakeReplyPayload)
        // IPv4 header checksum verified to 0 when summed across full 20-byte header
        assertThat(DnsPacketCodec.computeChecksum(respPacket, 0, 20)).isEqualTo(0)
        // Src and Dst IPs swapped: src = 10.120.0.1, dst = 10.120.0.2
        assertThat(respPacket[15].toInt() and 0xFF).isEqualTo(1)
        assertThat(respPacket[19].toInt() and 0xFF).isEqualTo(2)
        // Payload matches reply
        assertThat(respPacket.copyOfRange(28, respPacket.size)).isEqualTo(fakeReplyPayload)
    }
}
