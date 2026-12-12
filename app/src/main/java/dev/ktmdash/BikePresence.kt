package dev.ktmdash

import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.IntentSender

/**
 * Android watches for the bike's Bluetooth (companion device presence) and wakes Helianthus
 * when it comes into range, so the service runs only around rides. The phone does the
 * watching in its Bluetooth chip; nothing of ours runs while the bike is away.
 */
@Suppress("DEPRECATION") // the address-based calls work on every Android from 12 up; newer ones forward to them
class BikePresence : CompanionDeviceService() {

    override fun onDeviceAppeared(address: String) {
        Live.log("bike in range")
        DashService.start(this) // does nothing while the rider has Helianthus off
    }

    override fun onDeviceDisappeared(address: String) {
        Live.log("bike out of range") // the service stops by itself once it has been idle a while
    }

    companion object {
        private fun cdm(ctx: Context) = ctx.getSystemService(CompanionDeviceManager::class.java)

        /** The linked bike, as Android's companion list knows it. */
        fun linked(ctx: Context): Boolean = runCatching {
            val bike = bikeAddress(ctx) ?: return false
            cdm(ctx).associations.any { it.equals(bike, ignoreCase = true) }
        }.getOrDefault(false)

        /** Ask Android to tell us when each linked bike comes into range. Safe to repeat. */
        fun watch(ctx: Context) = cdm(ctx).associations.forEach { a ->
            runCatching { cdm(ctx).startObservingDevicePresence(a) }.onFailure { Live.log("can't watch for the bike: ${it.message}") }
        }

        /**
         * One system prompt, "Allow Helianthus to access <bike>?". The bike must be on (dash awake),
         * because Android looks for it while asking. [launch] shows the prompt; [failed] says why not.
         */
        fun ask(act: Activity, launch: (IntentSender) -> Unit, failed: (String) -> Unit) {
            val bike = bikeAddress(act) ?: return failed("Link your bike first")
            val req = AssociationRequest.Builder()
                .addDeviceFilter(BluetoothLeDeviceFilter.Builder().setScanFilter(ScanFilter.Builder().setDeviceAddress(bike).build()).build())
                .setSingleDevice(true)
                .build()
            cdm(act).associate(req, object : CompanionDeviceManager.Callback() {
                override fun onDeviceFound(sender: IntentSender) = launch(sender)
                override fun onFailure(error: CharSequence?) = failed("Bike not found. Turn the ignition on and try again")
            }, null)
        }

        /** Stop watching for a bike that was forgotten. */
        fun forget(ctx: Context) = cdm(ctx).associations.forEach { a ->
            runCatching { cdm(ctx).stopObservingDevicePresence(a) }
            runCatching { cdm(ctx).disassociate(a) }
        }

        private fun bikeAddress(ctx: Context) = dev.ktmdash.ble.DashLink.knownAddress(ctx)
    }
}
