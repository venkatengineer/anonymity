package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "approved_devices")
data class ApprovedDeviceEntity(
    @PrimaryKey
    @ColumnInfo(name = "deviceId")
    val deviceId: String,

    @ColumnInfo(name = "displayName")
    val displayName: String,

    @ColumnInfo(name = "publicKeyIdentity")
    val publicKeyIdentity: String,

    @ColumnInfo(name = "connectionType")
    val connectionType: String,

    @ColumnInfo(name = "approvalStatus")
    val approvalStatus: String,

    @ColumnInfo(name = "approvedAtEpochMs")
    val approvedAtEpochMs: Long,

    @ColumnInfo(name = "lastAuthenticatedEpochMs")
    val lastAuthenticatedEpochMs: Long,

    @ColumnInfo(name = "connectionHistorySummary")
    val connectionHistorySummary: String
)
