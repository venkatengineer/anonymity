package com.veil.vault.core.database

import androidx.room.migration.Migration

/**
 * Versioned Room database migration registry.
 * Destructive fallback is strictly disabled on the encrypted vault database.
 */
object VeilDatabaseMigrations {
    val ALL_MIGRATIONS: Array<Migration> = emptyArray()
}
