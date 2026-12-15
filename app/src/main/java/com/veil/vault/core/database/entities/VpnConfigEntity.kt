package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "vpn_configs")
data class VpnConfigEntity(
    @PrimaryKey
    @ColumnInfo(name = "profileId")
    val profileId: String = DEFAULT_PROFILE_ID,

    @ColumnInfo(name = "profileName")
    val profileName: String,

    @ColumnInfo(name = "endpointHostPort")
    val endpointHostPort: String,

    @ColumnInfo(name = "serverPublicKey")
    val serverPublicKey: String,

    @ColumnInfo(name = "encryptedClientPrivateKey", typeAffinity = ColumnInfo.BLOB)
    val encryptedClientPrivateKey: ByteArray,

    @ColumnInfo(name = "clientAddressCidr")
    val clientAddressCidr: String,

    @ColumnInfo(name = "dnsServers")
    val dnsServers: String,

    @ColumnInfo(name = "allowedIps")
    val allowedIps: String,

    @ColumnInfo(name = "mtu")
    val mtu: Int,

    @ColumnInfo(name = "updatedAt")
    val updatedAt: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VpnConfigEntity) return false
        return profileId == other.profileId &&
            profileName == other.profileName &&
            endpointHostPort == other.endpointHostPort &&
            serverPublicKey == other.serverPublicKey &&
            encryptedClientPrivateKey.contentEquals(other.encryptedClientPrivateKey) &&
            clientAddressCidr == other.clientAddressCidr &&
            dnsServers == other.dnsServers &&
            allowedIps == other.allowedIps &&
            mtu == other.mtu &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = profileId.hashCode()
        result = 31 * result + profileName.hashCode()
        result = 31 * result + endpointHostPort.hashCode()
        result = 31 * result + serverPublicKey.hashCode()
        result = 31 * result + encryptedClientPrivateKey.contentHashCode()
        result = 31 * result + clientAddressCidr.hashCode()
        result = 31 * result + dnsServers.hashCode()
        result = 31 * result + allowedIps.hashCode()
        result = 31 * result + mtu
        result = 31 * result + updatedAt.hashCode()
        return result
    }

    companion object {
        const val DEFAULT_PROFILE_ID = "default_wg_profile"
    }
}
