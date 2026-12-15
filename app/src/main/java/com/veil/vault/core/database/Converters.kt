package com.veil.vault.core.database

import androidx.room.TypeConverter
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.database.entities.VaultItemType

class VeilDatabaseConverters {
    @TypeConverter
    fun fromCredentialType(type: CredentialType): String = type.name

    @TypeConverter
    fun toCredentialType(value: String): CredentialType = CredentialType.valueOf(value)

    @TypeConverter
    fun fromVaultItemType(type: VaultItemType): String = type.name

    @TypeConverter
    fun toVaultItemType(value: String): VaultItemType = VaultItemType.valueOf(value)
}
