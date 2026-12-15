package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "trusted_guardian_devices")
data class TrustedGuardianDeviceEntity(
    @PrimaryKey
    @ColumnInfo(name = "deviceId")
    val deviceId: String,

    @ColumnInfo(name = "source")
    val source: String,

    @ColumnInfo(name = "label")
    val label: String,

    @ColumnInfo(name = "hardwareOrIpIdentifier")
    val hardwareOrIpIdentifier: String,

    @ColumnInfo(name = "secondaryIdentifier")
    val secondaryIdentifier: String?,

    @ColumnInfo(name = "vendorOrType")
    val vendorOrType: String?,

    @ColumnInfo(name = "trustedAtEpochMs")
    val trustedAtEpochMs: Long,

    @ColumnInfo(name = "lastSeenEpochMs")
    val lastSeenEpochMs: Long,

    @ColumnInfo(name = "associatedWithVeil")
    val associatedWithVeil: Boolean,

    @ColumnInfo(name = "cryptoDeviceId")
    val cryptoDeviceId: String?
)
