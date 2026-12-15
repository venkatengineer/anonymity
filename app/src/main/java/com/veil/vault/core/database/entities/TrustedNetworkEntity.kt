package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "trusted_networks")
data class TrustedNetworkEntity(
    @PrimaryKey
    @ColumnInfo(name = "networkKey")
    val networkKey: String,

    @ColumnInfo(name = "ssid")
    val ssid: String,

    @ColumnInfo(name = "bssid")
    val bssid: String?,

    @ColumnInfo(name = "gatewayIp")
    val gatewayIp: String?,

    @ColumnInfo(name = "securityLabel")
    val securityLabel: String,

    @ColumnInfo(name = "trustedAtEpochMs")
    val trustedAtEpochMs: Long,

    @ColumnInfo(name = "lastConnectedEpochMs")
    val lastConnectedEpochMs: Long,

    @ColumnInfo(name = "connectionCount")
    val connectionCount: Int
)
