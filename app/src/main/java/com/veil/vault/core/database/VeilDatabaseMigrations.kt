package com.veil.vault.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Versioned Room database migration registry.
 * Destructive fallback is strictly disabled on the encrypted vault database.
 */
object VeilDatabaseMigrations {
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `trusted_networks` (
                    `networkKey` TEXT NOT NULL,
                    `ssid` TEXT NOT NULL,
                    `bssid` TEXT,
                    `gatewayIp` TEXT,
                    `securityLabel` TEXT NOT NULL,
                    `trustedAtEpochMs` INTEGER NOT NULL,
                    `lastConnectedEpochMs` INTEGER NOT NULL,
                    `connectionCount` INTEGER NOT NULL,
                    PRIMARY KEY(`networkKey`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `trusted_guardian_devices` (
                    `deviceId` TEXT NOT NULL,
                    `source` TEXT NOT NULL,
                    `label` TEXT NOT NULL,
                    `hardwareOrIpIdentifier` TEXT NOT NULL,
                    `secondaryIdentifier` TEXT,
                    `vendorOrType` TEXT,
                    `trustedAtEpochMs` INTEGER NOT NULL,
                    `lastSeenEpochMs` INTEGER NOT NULL,
                    `associatedWithVeil` INTEGER NOT NULL,
                    `cryptoDeviceId` TEXT,
                    PRIMARY KEY(`deviceId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `network_security_events` (
                    `eventId` TEXT NOT NULL,
                    `eventType` TEXT NOT NULL,
                    `timestampEpochMs` INTEGER NOT NULL,
                    `source` TEXT NOT NULL,
                    `referenceId` TEXT,
                    `referenceLabel` TEXT NOT NULL,
                    `severity` TEXT NOT NULL,
                    `supportingEvidence` TEXT NOT NULL,
                    `acknowledged` INTEGER NOT NULL,
                    PRIMARY KEY(`eventId`)
                )
                """.trimIndent()
            )
        }
    }

    val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)
}
