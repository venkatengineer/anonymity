package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "key_registry",
    indices = [Index(value = ["keyType"])]
)
data class KeyRegistryEntity(
    @PrimaryKey
    @ColumnInfo(name = "keyId")
    val keyId: String,

    @ColumnInfo(name = "keyType")
    val keyType: String,

    @ColumnInfo(name = "wrappedKey", typeAffinity = ColumnInfo.BLOB)
    val wrappedKey: ByteArray,

    @ColumnInfo(name = "wrappingKeyId")
    val wrappingKeyId: String,

    @ColumnInfo(name = "keyVersion")
    val keyVersion: Int,

    @ColumnInfo(name = "createdAt")
    val createdAt: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KeyRegistryEntity) return false
        return keyId == other.keyId &&
            keyType == other.keyType &&
            wrappedKey.contentEquals(other.wrappedKey) &&
            wrappingKeyId == other.wrappingKeyId &&
            keyVersion == other.keyVersion &&
            createdAt == other.createdAt
    }

    override fun hashCode(): Int {
        var result = keyId.hashCode()
        result = 31 * result + keyType.hashCode()
        result = 31 * result + wrappedKey.contentHashCode()
        result = 31 * result + wrappingKeyId.hashCode()
        result = 31 * result + keyVersion
        result = 31 * result + createdAt.hashCode()
        return result
    }
}
