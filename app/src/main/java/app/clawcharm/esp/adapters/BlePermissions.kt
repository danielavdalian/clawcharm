package app.clawcharm.esp.adapters

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Los permisos que pide hablar con la placa por BLE. */
object BlePermissions {
    /** API 31+: escanear y conectar; API 29-30: el escaneo BLE exige ubicación. */
    fun needed(): List<String> =
        if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun missing(c: Context): List<String> = needed().filter { c.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
}
