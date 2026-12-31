package com.baemin.navsender

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.util.UUID

object BluetoothSpp {
    val SERVICE_UUID: UUID = UUID.fromString("0000b8a1-0000-1000-8000-00805f9b34fb")
    const val SPP_NAME = "BaeminNavBridge"

    fun adapter(context: Context): BluetoothAdapter? {
        val bm = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return bm?.adapter
    }

    @SuppressLint("MissingPermission")
    fun bondedDevices(context: Context): List<BluetoothDevice> {
        val a = adapter(context) ?: return emptyList()
        return try {
            a.bondedDevices?.toList() ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    fun send(context: Context, mac: String, text: String): String {
        val a = adapter(context) ?: return "이 기기에 블루투스가 없습니다."
        if (!a.isEnabled) return "블루투스가 꺼져 있습니다. 블루투스를 켜 주세요."
        val device: BluetoothDevice = try {
            a.getRemoteDevice(mac)
        } catch (_: Throwable) {
            return "대상 기기 주소가 올바르지 않습니다."
        }
        try {
            a.cancelDiscovery()
        } catch (_: Throwable) {
        }
        var socket: BluetoothSocket? = null
        return try {
            val s = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
            socket = s
            s.connect()
            val out = s.outputStream
            out.write((text + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
            "전송 성공"
        } catch (e: SecurityException) {
            "블루투스 권한이 없습니다. 앱의 블루투스 권한을 허용해 주세요."
        } catch (e: Throwable) {
            "블루투스 연결 실패: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
        } finally {
            try {
                socket?.close()
            } catch (_: Throwable) {
            }
        }
    }
}
