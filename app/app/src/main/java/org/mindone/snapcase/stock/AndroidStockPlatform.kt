// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.stock

import android.content.Context
import android.os.Process
import org.mindone.snapcase.BuildConfig
import org.mindone.snapcase.protocol.Transport
import org.mindone.snapcase.system.DeviceState
import org.mindone.snapcase.system.HidrawNode
import org.mindone.snapcase.system.Sysfs
import org.mindone.snapcase.system.TypecInfo
import org.mindone.snapcase.system.UsbDeviceInfo
import org.mindone.snapcase.system.UsbPresence
import org.mindone.snapcase.transport.CaseUsb
import org.mindone.snapcase.transport.HidrawTransport

class AndroidStockPlatform internal constructor(
    private val sysfs: Sysfs,
    private val sysfsAllowed: Boolean,
    private val presenceProvider: () -> UsbPresence,
    private val usbManagerInfoProvider: (Int, Int) -> UsbDeviceInfo?,
    private val opener: (HidrawNode) -> Transport,
) : StockPlatform {
    private val id = CaseUsb.STOCK

    constructor(context: Context, sysfs: Sysfs = Sysfs()) : this(
        sysfs = sysfs,
        sysfsAllowed = BuildConfig.SYSTEM_BUILD && Process.myUid() == Process.SYSTEM_UID,
        presenceProvider = { DeviceState.usbPresence(context) },
        usbManagerInfoProvider = { vid, pid -> DeviceState.usbManagerInfo(context, vid, pid) },
        opener = { node -> HidrawTransport.open(node.devPath) },
    )

    override fun findNode(): HidrawNode? =
        if (sysfsAllowed && presenceProvider().normal) sysfs.findHidraw(id.vendorId, id.productId) else null

    override fun usbInfo(): UsbDeviceInfo? {
        val fromSysfs = if (sysfsAllowed && presenceProvider().normal) sysfs.findUsbDevice(id.vendorId, id.productId) else null
        return fromSysfs ?: usbManagerInfoProvider(id.vendorId, id.productId)
    }

    override fun typec(): List<TypecInfo> = if (sysfsAllowed) sysfs.typecPorts() else emptyList()

    override fun presence(): UsbPresence = presenceProvider()

    override fun open(node: HidrawNode): Transport = opener(node)
}
