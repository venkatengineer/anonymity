package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class VaultItemType {
    NOTE,
    PHOTO
}

@Entity(
    tableName = "vault_items",
    indices = [Index(value = ["itemType"])]
)
data class VaultItemEntity(
    @PrimaryKey
    @ColumnInfo(name = "itemId")
    val itemId: String,

    @ColumnInfo(name = "itemType")
    val itemType: VaultItemType,

    @ColumnInfo(name = "encryptedFilename", typeAffinity = ColumnInfo.BLOB)
    val encryptedFilename: ByteArray,

    @ColumnInfo(name = "encryptedMetadata", typeAffinity = ColumnInfo.BLOB)
    val encryptedMetadata: ByteArray,

    @ColumnInfo(name = "wrappedDEK", typeAffinity = ColumnInfo.BLOB)
    val wrappedDEK: ByteArray,

    @ColumnInfo(name = "nonce", typeAffinity = ColumnInfo.BLOB)
    val nonce: ByteArray,

    @ColumnInfo(name = "encryptionVersion")
    val encryptionVersion: Int,

    @ColumnInfo(name = "createdAt")
    val createdAt: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultItemEntity) return false
        return itemId == other.itemId &&
            itemType == other.itemType &&
            encryptedFilename.contentEquals(other.encryptedFilename) &&
            encryptedMetadata.contentEquals(other.encryptedMetadata) &&
            wrappedDEK.contentEquals(other.wrappedDEK) &&
            nonce.contentEquals(other.nonce) &&
            encryptionVersion == other.encryptionVersion &&
            createdAt == other.createdAt
    }

    override fun hashCode(): Int {
        var result = itemId.hashCode()
        result = 31 * result + itemType.hashCode()
        result = 31 * result + encryptedFilename.contentHashCode()
        result = 31 * result + encryptedMetadata.contentHashCode()
        result = 31 * result + wrappedDEK.contentHashCode()
        result = 31 * result + nonce.contentHashCode()
        result = 31 * result + encryptionVersion
        result = 31 * result + createdAt.hashCode()
        return result
    }
}
