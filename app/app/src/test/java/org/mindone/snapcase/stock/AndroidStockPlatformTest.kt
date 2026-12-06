// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.stock

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mindone.snapcase.system.Sysfs
import org.mindone.snapcase.system.UsbDeviceInfo
import org.mindone.snapcase.system.UsbPresence

class AndroidStockPlatformTest {
    private fun fakeSysfsRoot(): File {
        val root = Files.createTempDirectory("stock-platform-test").toFile()
        val hidraw = File(root, "sys/class/hidraw/hidraw0/device").apply { mkdirs() }
        File(hidraw, "uevent").writeText("HID_ID=0003:00000661:00000881\nHID_NAME=Snap-In Case\n")
        val usb = File(root, "sys/bus/usb/devices/1-1").apply { mkdirs() }
        File(usb, "idVendor").writeText("0661\n")
        File(usb, "idProduct").writeText("0881\n")
        File(usb, "manufacturer").writeText("iKKO\n")
        File(usb, "product").writeText("MindOne Case\n")
        File(usb, "speed").writeText("480\n")
        val port = File(root, "sys/class/typec/port0").apply { mkdirs() }
        File(port, "data_role").writeText("[host] device\n")
        File(port, "power_role").writeText("[source] sink\n")
        return root
    }

    @Test
    fun untrustedModeNeverReadsSysfsAndFallsBackToUsbManager() {
        val root = fakeSysfsRoot()
        try {
            val fallback = UsbDeviceInfo(
                "usb-mgr",
                mapOf(
                    "idVendor" to "0661",
                    "idProduct" to "0881",
                    "manufacturer" to "iKKO",
                    "product" to "Snap-In",
                ),
            )
            val platform = AndroidStockPlatform(
                sysfs = Sysfs(root),
                sysfsAllowed = false,
                presenceProvider = { UsbPresence(normal = true) },
                usbManagerInfoProvider = { _, _ -> fallback },
                opener = { error("should not open") },
            )
            assertNull(platform.findNode())
            assertTrue(platform.typec().isEmpty())
            assertEquals(fallback, platform.usbInfo())
            assertTrue(platform.presence().normal)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun systemModeSkipsHidrawAndUsbSysfsWhenStockAbsent() {
        val root = fakeSysfsRoot()
        try {
            val platform = AndroidStockPlatform(
                sysfs = Sysfs(root),
                sysfsAllowed = true,
                presenceProvider = { UsbPresence(normal = false) },
                usbManagerInfoProvider = { _, _ -> null },
                opener = { error("should not open") },
            )
            assertNull(platform.findNode())
            assertNull(platform.usbInfo())
            assertEquals(1, platform.typec().size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun systemModeReadsSysfsWhenStockNormalAttached() {
        val root = fakeSysfsRoot()
        try {
            val platform = AndroidStockPlatform(
                sysfs = Sysfs(root),
                sysfsAllowed = true,
                presenceProvider = { UsbPresence(normal = true) },
                usbManagerInfoProvider = { _, _ -> null },
                opener = { error("should not open") },
            )
            assertNotNull(platform.findNode())
            assertEquals("1-1", platform.usbInfo()?.sysfsName)
            assertEquals(1, platform.typec().size)
        } finally {
            root.deleteRecursively()
        }
    }
}
