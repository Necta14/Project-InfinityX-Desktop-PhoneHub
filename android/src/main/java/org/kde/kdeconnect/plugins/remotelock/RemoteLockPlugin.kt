/*
 * SPDX-FileCopyrightText: 2026 Phone Hub
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.remotelock

import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin

/**
 * Phone Hub: locks the laptop from the phone. Talks to the desktop "lockdevice" plugin
 * (kdeconnect.lock.request { setLocked } → logind Session.Lock() → the shell's lock screen).
 * Unlocking remotely is deliberately not offered.
 */
@LoadablePlugin
class RemoteLockPlugin : Plugin() {
    /** Last state reported by the laptop, null until it answers */
    var isRemoteLocked: Boolean? = null
        private set

    override val displayName: String
        get() = "Lock laptop"

    override val description: String
        get() = "Lock the laptop's screen from the phone"

    override fun onCreate() {
        device.sendPacket(NetworkPacket(PACKET_TYPE_LOCK_REQUEST).apply { this["requestLocked"] = true })
    }

    fun lock() {
        device.sendPacket(NetworkPacket(PACKET_TYPE_LOCK_REQUEST).apply { this["setLocked"] = true })
        isRemoteLocked = true
        device.onPluginsChanged()
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_LOCK) return false
        if (np.has("isLocked")) {
            isRemoteLocked = np.getBoolean("isLocked")
            device.onPluginsChanged()
        }
        return true
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_LOCK)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_LOCK_REQUEST)

    companion object {
        const val PACKET_TYPE_LOCK = "kdeconnect.lock"
        const val PACKET_TYPE_LOCK_REQUEST = "kdeconnect.lock.request"
    }
}
