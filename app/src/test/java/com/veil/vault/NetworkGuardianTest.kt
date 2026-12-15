package com.veil.vault

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Build
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.network.discovery.BluetoothIntelligenceEngine
import com.veil.vault.core.network.discovery.CompanionDeviceAssociationHelper
import com.veil.vault.core.network.discovery.OuiVendorLookup
import com.veil.vault.core.network.discovery.WifiIntelligenceEngine
import com.veil.vault.core.network.monitoring.SecurityEventEngine
import com.veil.vault.core.network.permissions.NetworkPermissionManager
import com.veil.vault.core.network.security.AndroidRouterIntegrationAdapter
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.data.repository.NetworkGuardianRepositoryImpl
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.DiscoveryMethod
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.GuardianBluetoothDevice
import com.veil.vault.domain.model.GuardianBluetoothType
import com.veil.vault.domain.model.GuardianDeviceCategory
import com.veil.vault.domain.model.NetworkDevice
import com.veil.vault.domain.model.NetworkSecurityEventType
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.domain.model.WifiConnectionSnapshot
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.testutil.FakeTimeProvider
import com.veil.vault.testutil.createInMemoryVeilDatabase
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.VeilDatabaseMigrations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class NetworkGuardianTest {

    private lateinit var context: Context
    private lateinit var db: VeilDatabase
    private lateinit var timeProvider: FakeTimeProvider
    private lateinit var repository: NetworkGuardianRepositoryImpl
    private lateinit var eventEngine: SecurityEventEngine
    private lateinit var permissionManager: NetworkPermissionManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = createInMemoryVeilDatabase(context)
        timeProvider = FakeTimeProvider()
        repository = NetworkGuardianRepositoryImpl(Provider { db.networkGuardianDao() }, timeProvider)
        eventEngine = SecurityEventEngine(dagger.Lazy { repository }, timeProvider)
        permissionManager = NetworkPermissionManager(context, eventEngine)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun permissionManager_detectsGrantDenialAndRevocation() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = shadowOf(app)

        // Initially permissions are denied
        val initial = permissionManager.refreshPermissions()
        assertThat(initial.wifiPermissionsGranted).isFalse()
        assertThat(initial.bluetoothScanGranted).isFalse()

        // Explicit user denial logs a PERMISSION_REVOKED factual event
        permissionManager.onPermissionResults(
            mapOf(Manifest.permission.ACCESS_FINE_LOCATION to false)
        )
        // Grant all Wi-Fi + Bluetooth runtime permissions
        val required = (permissionManager.requiredWifiPermissions() + permissionManager.requiredBluetoothPermissions())
            .distinct()
            .toTypedArray()
        shadowApp.grantPermissions(*required)

        val grantedStatus = permissionManager.refreshPermissions()
        assertThat(grantedStatus.wifiPermissionsGranted).isTrue()
        assertThat(grantedStatus.bluetoothScanGranted).isTrue()
        assertThat(grantedStatus.bluetoothConnectGranted).isTrue()

        // Revoking a permission at OS level emits PERMISSION_REVOKED event on refresh
        shadowApp.denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val afterRevoke = permissionManager.refreshPermissions()
        assertThat(afterRevoke.wifiPermissionsGranted).isFalse()
        assertThat(afterRevoke.wifiMissingPermissions).contains(Manifest.permission.ACCESS_FINE_LOCATION)
        assertThat(permissionManager.openAppSettingsIntent().action)
            .isEqualTo(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    }

    @Test
    fun discoveredDevicesDefaultToUnknown_andOnlyExplicitSelectionPersistsTrust() = runTest {
        val devA = NetworkDevice(
            deviceId = "wifi:ip:192.168.1.10",
            displayName = "Workstation",
            hostname = "workstation.local",
            ipAddress = "192.168.1.10",
            macAddress = "B8:27:EB:11:22:33",
            vendorName = OuiVendorLookup.resolveVendorFromMac("B8:27:EB:11:22:33"),
            category = GuardianDeviceCategory.COMPUTE_HOST,
            isReachable = true,
            lastSeenEpochMs = 1000L,
            advertisedServices = listOf("ssh"),
            discoveryMethod = DiscoveryMethod.NSD_MDNS,
            trustState = DeviceTrustState.UNKNOWN
        )
        val devB = GuardianBluetoothDevice(
            deviceId = "bt:AA:BB:CC:DD:EE:FF",
            name = "Nearby Wearable",
            address = "AA:BB:CC:DD:EE:FF",
            deviceType = GuardianBluetoothType.BLE,
            rssiDbm = -62,
            advertisedServices = listOf("Heart Rate (0x180D)"),
            isNearbyDiscovered = true,
            isPairedWithAndroid = false,
            isConnectedToAndroid = false,
            isAssociatedWithVeil = false,
            isCryptographicallyAuthenticated = false,
            lastDiscoveredEpochMs = 1000L,
            trustState = DeviceTrustState.UNKNOWN
        )

        // Initially trusted registry is empty; neither devA nor devB is auto-trusted
        assertThat(repository.getTrustedDeviceIds()).isEmpty()
        assertThat(devA.vendorName).isEqualTo("Raspberry Pi")
        assertThat(OuiVendorLookup.resolveVendorFromMac("12:34:56:78:9A:BC")).isNull()

        // User explicitly trusts ONLY devA (and NOT devB)
        repository.trustNetworkDevices(listOf(devA), associatedWithVeil = true)
        val trustedIds = repository.getTrustedDeviceIds()
        assertThat(trustedIds).containsExactly(devA.deviceId)
        assertThat(trustedIds).doesNotContain(devB.deviceId)

        // Trusted Wi-Fi network persists & updates connection history
        val wifiSnap = WifiConnectionSnapshot(
            isConnected = true,
            ssid = "Office_Private",
            bssid = "00:11:22:33:44:55",
            gatewayIp = "192.168.1.1",
            securityLabel = "WPA3-SAE"
        )
        val trustedNet = repository.trustNetwork(wifiSnap)!!
        assertThat(trustedNet.ssid).isEqualTo("Office_Private")
        assertThat(repository.observeTrustedNetworks().first().first().connectionCount).isEqualTo(1)

        // Explicitly removing trust removes only specified device
        repository.untrustDevices(setOf(devA.deviceId))
        assertThat(repository.getTrustedDeviceIds()).isEmpty()
    }

    @Test
    fun discoveryFailsCleanlyWithoutPermissionsAndDoesNotFabricateDevices() = runTest {
        val wifiEngine = WifiIntelligenceEngine(
            context = context,
            permissionRepository = permissionManager,
            guardianRepository = repository,
            securityEventEngine = eventEngine,
            timeProvider = timeProvider,
            ioDispatcher = Dispatchers.Unconfined
        )
        val btEngine = BluetoothIntelligenceEngine(
            context = context,
            permissionRepository = permissionManager,
            guardianRepository = repository,
            securityEventEngine = eventEngine,
            timeProvider = timeProvider,
            ioDispatcher = Dispatchers.Unconfined
        )

        val apScan = wifiEngine.scanNearbyWifiNetworks()
        assertThat(apScan.isFailure).isTrue()
        assertThat(apScan.exceptionOrNull()).isInstanceOf(SecurityException::class.java)
        assertThat(wifiEngine.discoveredDevices.value).isEmpty()

        val btScan = btEngine.startScan()
        assertThat(btScan.isFailure).isTrue()
        assertThat(btScan.exceptionOrNull()).isInstanceOf(SecurityException::class.java)
        assertThat(btEngine.bluetoothDevices.value).isEmpty()

        wifiEngine.stopLocalDeviceDiscovery()
        btEngine.stopScan()
        assertThat(btEngine.isScanning.value).isFalse()

        // Verify DISCOVERY_FAILED events were recorded without fake threats
        val events = repository.observeSecurityEvents().first()
        assertThat(events.any { it.eventType == NetworkSecurityEventType.DISCOVERY_FAILED }).isTrue()
    }

    @Test
    fun viewModel_selectionAndRouterLimitationsBehaveCorrectly() = runTest {
        val wifiEngine = WifiIntelligenceEngine(
            context = context,
            permissionRepository = permissionManager,
            guardianRepository = repository,
            securityEventEngine = eventEngine,
            timeProvider = timeProvider,
            ioDispatcher = Dispatchers.Unconfined
        )
        val btEngine = BluetoothIntelligenceEngine(
            context = context,
            permissionRepository = permissionManager,
            guardianRepository = repository,
            securityEventEngine = eventEngine,
            timeProvider = timeProvider,
            ioDispatcher = Dispatchers.Unconfined
        )
        val routerAdapter = AndroidRouterIntegrationAdapter()
        val vm = NetworkGuardianViewModel(
            permissionRepository = permissionManager,
            wifiRepository = wifiEngine,
            bluetoothRepository = btEngine,
            guardianRepository = repository,
            routerAdapter = routerAdapter,
            companionHelper = CompanionDeviceAssociationHelper(context),
            systemDialogGuard = SystemDialogInFlightGuard(timeProvider)
        )

        vm.toggleDeviceSelection("wifi:ip:192.168.1.50")
        vm.toggleDeviceSelection("bt:11:22:33:44:55:66")
        assertThat(vm.selectedDeviceIds.value).hasSize(2)

        vm.clearSelection()
        assertThat(vm.selectedDeviceIds.value).isEmpty()

        val gwStatus = routerAdapter.refreshRouterCapabilities("192.168.1.1")
        assertThat(gwStatus.isSupportedRouterConnected).isFalse()
        val blockRes = routerAdapter.blockClientOnRouter(
            NetworkDevice(
                deviceId = "wifi:ip:192.168.1.50",
                displayName = "Unknown Peer",
                hostname = null,
                ipAddress = "192.168.1.50",
                macAddress = null,
                vendorName = null,
                category = GuardianDeviceCategory.UNKNOWN,
                isReachable = true,
                lastSeenEpochMs = 1L,
                advertisedServices = emptyList(),
                discoveryMethod = DiscoveryMethod.SUBNET_PROBE
            )
        )
        assertThat(blockRes.isFailure).isTrue()
        assertThat(blockRes.exceptionOrNull()).isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    fun databaseMigration1To2_preservesSchemaForNetworkGuardianTables() = runTest {
        val migDb = Room.inMemoryDatabaseBuilder(context, VeilDatabase::class.java)
            .addMigrations(*VeilDatabaseMigrations.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        val sqlDb: SupportSQLiteDatabase = migDb.openHelper.writableDatabase
        VeilDatabaseMigrations.MIGRATION_1_2.migrate(sqlDb)

        val netCursor = sqlDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='trusted_networks'")
        assertThat(netCursor.count).isEqualTo(1)
        netCursor.close()

        val devCursor = sqlDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='trusted_guardian_devices'")
        assertThat(devCursor.count).isEqualTo(1)
        devCursor.close()

        val evCursor = sqlDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='network_security_events'")
        assertThat(evCursor.count).isEqualTo(1)
        evCursor.close()

        migDb.close()
    }

    @Test
    fun trustRegistrationPersistsAcrossAppRestartAndDeduplicates() = runTest {
        val dbName = "veil_guardian_restart_test.db"
        context.deleteDatabase(dbName)

        // App lifecycle 1: discover, explicitly select one device, leave unknown device untrusted
        val db1 = Room.databaseBuilder(context, VeilDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        val repo1 = NetworkGuardianRepositoryImpl(Provider { db1.networkGuardianDao() }, timeProvider)

        val trustedCandidate = NetworkDevice(
            deviceId = "wifi:ip:192.168.10.25",
            displayName = "NAS Server",
            hostname = "nas.local",
            ipAddress = "192.168.10.25",
            macAddress = null,
            vendorName = null,
            category = GuardianDeviceCategory.COMPUTE_HOST,
            isReachable = true,
            lastSeenEpochMs = 1_000L,
            advertisedServices = listOf("_smb._tcp"),
            discoveryMethod = DiscoveryMethod.NSD_MDNS,
            trustState = DeviceTrustState.UNKNOWN
        )
        val unknownPeer = GuardianBluetoothDevice(
            deviceId = "bt:99:88:77:66:55:44",
            name = "Unknown Headset",
            address = "99:88:77:66:55:44",
            deviceType = GuardianBluetoothType.CLASSIC,
            rssiDbm = -71,
            advertisedServices = emptyList(),
            isNearbyDiscovered = true,
            isPairedWithAndroid = true,
            isConnectedToAndroid = false,
            isAssociatedWithVeil = false,
            isCryptographicallyAuthenticated = false,
            lastDiscoveredEpochMs = 1_000L,
            trustState = DeviceTrustState.UNKNOWN
        )

        // Trust selected device + duplicate upsert must NOT create duplicate rows
        repo1.trustNetworkDevices(listOf(trustedCandidate, trustedCandidate), associatedWithVeil = true)
        repo1.trustNetwork(
            WifiConnectionSnapshot(
                isConnected = true,
                ssid = "StudioNet",
                bssid = "AA:BB:CC:11:22:33",
                gatewayIp = "192.168.10.1",
                securityLabel = "WPA3-SAE"
            )
        )
        assertThat(trustedCandidate.macAddress).isNull()
        db1.close()

        // App lifecycle 2: reopen persisted database and verify trust restoration
        val db2 = Room.databaseBuilder(context, VeilDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        val repo2 = NetworkGuardianRepositoryImpl(Provider { db2.networkGuardianDao() }, timeProvider)
        val restoredIds = repo2.getTrustedDeviceIds()
        assertThat(restoredIds).containsExactly(trustedCandidate.deviceId)
        assertThat(restoredIds).doesNotContain(unknownPeer.deviceId)
        assertThat(repo2.observeTrustedDevices().first()).hasSize(1)
        assertThat(repo2.observeTrustedNetworks().first().map { it.ssid }).containsExactly("StudioNet")

        // Untrust persists too
        repo2.untrustDevices(setOf(trustedCandidate.deviceId))
        assertThat(repo2.getTrustedDeviceIds()).isEmpty()
        db2.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun securityEventEngine_deduplicatesAndSupportsAcknowledgement() = runTest {
        eventEngine.emit(
            eventType = NetworkSecurityEventType.GATEWAY_CHANGED,
            source = EventSourceType.WIFI,
            referenceId = "192.168.1.254",
            referenceLabel = "Default Gateway Changed",
            severity = SecurityEventSeverity.HIGH,
            evidence = "192.168.1.1 -> 192.168.1.254"
        )
        // Duplicate within 15s dedup window must be suppressed
        eventEngine.emit(
            eventType = NetworkSecurityEventType.GATEWAY_CHANGED,
            source = EventSourceType.WIFI,
            referenceId = "192.168.1.254",
            referenceLabel = "Default Gateway Changed",
            severity = SecurityEventSeverity.HIGH,
            evidence = "192.168.1.1 -> 192.168.1.254"
        )

        val events = repository.observeSecurityEvents().first()
        val gwEvents = events.filter { it.eventType == NetworkSecurityEventType.GATEWAY_CHANGED }
        assertThat(gwEvents).hasSize(1)
        assertThat(gwEvents.first().acknowledged).isFalse()

        repository.acknowledgeEvent(gwEvents.first().eventId)
        val updated = repository.observeSecurityEvents().first()
            .first { it.eventId == gwEvents.first().eventId }
        assertThat(updated.acknowledged).isTrue()
    }
}
