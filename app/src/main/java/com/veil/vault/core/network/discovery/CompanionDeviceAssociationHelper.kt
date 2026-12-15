package com.veil.vault.core.network.discovery

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wraps Android's [CompanionDeviceManager] for user-mediated device association
 * without granting silent automatic trust.
 */
@Singleton
class CompanionDeviceAssociationHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun requestAssociation(
        address: String?,
        namePrefix: String?,
        onLaunchIntentSender: (IntentSender) -> Unit,
        onAssociated: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        val cdm = context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager
        if (cdm == null) {
            onFailure("CompanionDeviceManager service unavailable on this device.")
            return
        }

        val filterBuilder = BluetoothDeviceFilter.Builder()
        if (!address.isNullOrBlank()) {
            filterBuilder.setAddress(address)
        } else if (!namePrefix.isNullOrBlank()) {
            filterBuilder.setNamePattern(java.util.regex.Pattern.compile(".*${Regex.escape(namePrefix)}.*"))
        }

        val request = AssociationRequest.Builder()
            .addDeviceFilter(filterBuilder.build())
            .setSingleDevice(!address.isNullOrBlank())
            .build()

        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                onLaunchIntentSender(intentSender)
            }

            @Deprecated("Deprecated in Android 13")
            override fun onDeviceFound(chooserLauncher: IntentSender) {
                onLaunchIntentSender(chooserLauncher)
            }

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                onAssociated()
            }

            override fun onFailure(error: CharSequence?) {
                onFailure(error?.toString() ?: "Device association failed or canceled.")
            }
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val executor: Executor = context.mainExecutor
                cdm.associate(request, executor, callback)
            } else {
                cdm.associate(request, callback, null)
            }
        }.onFailure { err ->
            onFailure(err.message ?: "Unable to launch CompanionDeviceManager chooser.")
        }
    }
}
