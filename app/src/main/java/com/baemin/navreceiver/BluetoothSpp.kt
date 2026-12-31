package com.baemin.navreceiver

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import java.util.UUID

object BluetoothSpp {
    val SERVICE_UUID: UUID = UUID.fromString("0000b8a1-0000-1000-8000-00805f9b34fb")
    const val SPP_NAME = "BaeminNavBridge"

    fun adapter(context: Context): BluetoothAdapter? {
        val bm = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return bm?.adapter
    }
}
