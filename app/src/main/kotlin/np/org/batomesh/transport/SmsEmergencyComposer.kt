package np.org.batomesh.transport

import android.content.Context
import android.content.Intent
import android.net.Uri
import np.org.batomesh.protocol.BatoPacket
import np.org.batomesh.protocol.BatoPayload

/**
 * Layer 4 — 2G SMS Emergency Composer (Faint-Signal Fallback).
 * Encodes coordinates, altitude, hazard type, and timestamp into <160 characters.
 */
object SmsEmergencyComposer {

    fun formatSmsBody(packet: BatoPacket, payload: BatoPayload): String {
        val lat = "%.5f".format(packet.latitude)
        val lon = "%.5f".format(packet.longitude)
        val base = "BATO! ${payload.hazardType.name} $lat,$lon ${packet.altitudeM}m ${payload.corridorId} ${payload.roadStatus.name} t=${packet.timestampUtc}"
        val note = payload.note.trim()
        val combined = if (note.isNotEmpty()) "$base | $note" else base
        return if (combined.length <= 160) combined else combined.take(157) + "..."
    }

    fun launchSmsComposer(context: Context, packet: BatoPacket, payload: BatoPayload, phoneNumber: String = "") {
        val body = formatSmsBody(packet, payload)
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:$phoneNumber")
            putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
