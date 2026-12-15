package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "network_security_events")
data class NetworkSecurityEventEntity(
    @PrimaryKey
    @ColumnInfo(name = "eventId")
    val eventId: String,

    @ColumnInfo(name = "eventType")
    val eventType: String,

    @ColumnInfo(name = "timestampEpochMs")
    val timestampEpochMs: Long,

    @ColumnInfo(name = "source")
    val source: String,

    @ColumnInfo(name = "referenceId")
    val referenceId: String?,

    @ColumnInfo(name = "referenceLabel")
    val referenceLabel: String,

    @ColumnInfo(name = "severity")
    val severity: String,

    @ColumnInfo(name = "supportingEvidence")
    val supportingEvidence: String,

    @ColumnInfo(name = "acknowledged")
    val acknowledged: Boolean
)
