package dev.ktmdash

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.ktmdash.nav.NavParse

/**
 * Reads notifications (needs the one-time Notification access grant).
 * Live guidance from Google Maps, or OsmAnd when it is the fallback router, drives the
 * dash centre panel. Messages from allowed apps pop the banner.
 */
class DashNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        val x = n.extras
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        if (n.category == Notification.CATEGORY_CALL) {
            // ponytail: needs the dialer's CallStyle extras (Android 12+ Phone app). A dialer
            // without them shows the name but the buttons can't answer; add TelecomManager then.
            val incoming = x.getInt(Notification.EXTRA_CALL_TYPE) == Notification.CallStyle.CALL_TYPE_INCOMING
            val person = x.parcel<android.app.Person>(Notification.EXTRA_CALL_PERSON)
            service()?.onCall(DashService.Call(
                name = person?.name?.toString() ?: title,
                answer = if (incoming) x.parcel<android.app.PendingIntent>(Notification.EXTRA_ANSWER_INTENT) else null,
                end = x.parcel<android.app.PendingIntent>(Notification.EXTRA_DECLINE_INTENT)
                    ?: x.parcel<android.app.PendingIntent>(Notification.EXTRA_HANG_UP_INTENT),
            ))
            return
        }

        if (isGuidance(sbn)) {
            val frame = NavParse.frame(
                title, text,
                x.getCharSequence(NavParse.EXTRA_SHORT_CRITICAL_TEXT)?.toString(),
                x.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
                leftHandTraffic = Prefs(this).leftHandRoundabouts,
            )
            service()?.onNav(frame)
            return
        }

        val prefs = Prefs(this)
        if (sbn.packageName !in prefs.allowed) return
        // Group summaries carry "3 new messages", not the message.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        service()?.onMessage(title.ifEmpty { Prefs.APPS[sbn.packageName] ?: "Message" }, text)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification?.category == Notification.CATEGORY_CALL) DashService.instance?.onCall(null)
        else if (isGuidance(sbn)) DashService.instance?.onNav(null)
    }

    // Maps doesn't always tag CATEGORY_NAVIGATION; ongoing is the reliable signal.
    private fun isGuidance(sbn: StatusBarNotification) = sbn.packageName in NAV_APPS &&
        (sbn.isOngoing || sbn.notification.category == Notification.CATEGORY_NAVIGATION)

    /** Guidance or a message brings the service back if Android stopped it. */
    private fun service(): DashService? =
        DashService.instance ?: run { DashService.start(this); null }

    @Suppress("DEPRECATION") // typed getParcelable is API 33; minSdk is 31
    private inline fun <reified T> android.os.Bundle.parcel(key: String): T? = get(key) as? T

    companion object {
        val NAV_APPS = setOf("com.google.android.apps.maps", "net.osmand", "net.osmand.plus")
    }
}
