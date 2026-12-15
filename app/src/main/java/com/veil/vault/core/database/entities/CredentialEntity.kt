package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class CredentialType {
    BROWSER,
    GAME,
    WIPE,
    VAULT
}

@Entity(
    tableName = "credentials",
    indices = [Index(value = ["credentialType"], unique = true)]
)
data class CredentialEntity(
    @PrimaryKey
    @ColumnInfo(name = "credentialId")
    val credentialId: String,

    @ColumnInfo(name = "credentialType")
    val credentialType: CredentialType,

    @ColumnInfo(name = "salt", typeAffinity = ColumnInfo.BLOB)
    val salt: ByteArray,

    @ColumnInfo(name = "passwordVerifier", typeAffinity = ColumnInfo.BLOB)
    val passwordVerifier: ByteArray,

    @ColumnInfo(name = "kdfParameters")
    val kdfParameters: String,

    @ColumnInfo(name = "createdAt")
    val createdAt: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CredentialEntity) return false
        return credentialId == other.credentialId &&
            credentialType == other.credentialType &&
            salt.contentEquals(other.salt) &&
            passwordVerifier.contentEquals(other.passwordVerifier) &&
            kdfParameters == other.kdfParameters &&
            createdAt == other.createdAt
    }

    override fun hashCode(): Int {
        var result = credentialId.hashCode()
        result = 31 * result + credentialType.hashCode()
        result = 31 * result + salt.contentHashCode()
        result = 31 * result + passwordVerifier.contentHashCode()
        result = 31 * result + kdfParameters.hashCode()
        result = 31 * result + createdAt.hashCode()
        return result
    }
}
