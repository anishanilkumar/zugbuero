package com.anishanilkumar.zugbuero.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.security.MessageDigest

/**
 * Off by default, and only offered when Friday is installed: tells Friday, another
 * app on this phone, when you watch a train and when a ride starts and ends, so it
 * can put the right things in front of you. It's an Android broadcast addressed to
 * Friday's package alone, checked to be signed by Friday's key first. Nothing goes
 * over the network: Zugbüro's "nothing leaves the phone" still holds.
 *
 * What goes: what happened (watching, unwatched, ride started, ride ended), and the
 * train's line, direction, departure and arrival. Never where you are.
 *
 * Friday's side only accepts these from an app signed with Zugbüro's Play key (a
 * knownSigner permission in Friday's manifest), so nothing else can pretend to be
 * Zugbüro either.
 */
object FridayLink {
    const val PACKAGE = "com.anishsheela.friday"
    const val ACTION = "com.anishsheela.friday.RIDE"
    /** Friday's signing certificate (SHA-256). Public by nature; it can't sign anything. */
    private const val CERT = "2624E61C9C8A4E069F3D254AF55219A9B7AC9788DDD4FDE70A54AE40E71F7886"

    /** Friday is on this phone, and it's the real one. */
    fun installed(context: Context): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
        val signing = info.signingInfo ?: return false
        val certs = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        certs.any { sha256(it.toByteArray()) == CERT }
    }.getOrDefault(false)

    fun watching(context: Context, train: Departure) = send(context, "watching", train)
    fun unwatched(context: Context, train: Departure?) = send(context, "unwatched", train)
    fun rideStarted(context: Context, train: Departure) = send(context, "ride_started", train)
    fun rideEnded(context: Context, train: Departure) = send(context, "ride_ended", train)

    private fun send(context: Context, kind: String, train: Departure?) {
        // Store calls these only with the setting on.
        if (!installed(context)) return
        val intent = Intent(ACTION).setPackage(PACKAGE)
            .putExtra("kind", kind)
            .putExtra("at", System.currentTimeMillis())
        if (train != null) {
            intent.putExtra("trip", train.trip).putExtra("line", train.line).putExtra("headsign", train.headsign)
                .putExtra("departure", train.departure).putExtra("arrival", train.arrival)
        }
        runCatching { context.sendBroadcast(intent) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }
}
