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
        val title = (x.getCharSequence(Notification.EXTRA_TITLE) ?: x.getCharSequence(Notification.EXTRA_TITLE_BIG))?.toString()?.trim().orEmpty()
        val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        // Calls first: a CallStyle notification (WhatsApp, Teams, newer dialers) often has no
        // title or text at all, only the caller as a Person.
        val voip = sbn.packageName in CallText.VOIP_APPS
        if (isCall(sbn, title, text)) {
            callKey = sbn.key
            val incoming = x.getInt(Notification.EXTRA_CALL_TYPE) == Notification.CallStyle.CALL_TYPE_INCOMING
            val person = x.parcel<android.app.Person>(Notification.EXTRA_CALL_PERSON)
            @Suppress("DEPRECATION")
            val people = (x.getParcelableArrayList<android.app.Person>(Notification.EXTRA_PEOPLE_LIST) ?: arrayListOf())
                .mapNotNull { it.name?.toString() }
            val (answerAt, endAt) = CallText.actions(n.actions.orEmpty().map { it.title?.toString() })
            // What the app really sent, so a wrong or missing caller can be fixed from the exported log.
            Live.log("call note ${sbn.packageName}: title='$title' text='$text' person='${person?.name}' people=$people " +
                "type=${x.getInt(Notification.EXTRA_CALL_TYPE)} convo='${x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)}'")
            val ringing = incoming || (n.fullScreenIntent != null && answerAt != null)
            onCall(DashService.Call(
                name = CallText.callerName(title, text, person?.name?.toString(), people, appLabel(sbn.packageName)),
                answer = if (ringing) x.parcel<android.app.PendingIntent>(Notification.EXTRA_ANSWER_INTENT)
                    ?: answerAt?.let { n.actions[it].actionIntent } else null,
                end = x.parcel<android.app.PendingIntent>(Notification.EXTRA_DECLINE_INTENT)
                    ?: x.parcel<android.app.PendingIntent>(Notification.EXTRA_HANG_UP_INTENT)
                    ?: endAt?.let { n.actions[it].actionIntent },
            ))
            return
        }
        // A VoIP app's notification that wasn't taken for a call: logged so a missed call format shows up.
        if (voip) Live.log("voip note ${sbn.packageName}: cat=${n.category} ongoing=${sbn.isOngoing} fsi=${n.fullScreenIntent != null} title='$title' text='$text'")
        if (title.isEmpty() && text.isEmpty()) return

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
        countUnread()
        service()?.onMessage(title.ifEmpty { Prefs.APPS[sbn.packageName] ?: "Message" }, text)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.key == callKey || sbn.notification?.category == Notification.CATEGORY_CALL) {
            if (sbn.key == callKey) callKey = null
            DashService.pendingCall = null
            DashService.instance?.onCall(null)
        } else if (isGuidance(sbn)) DashService.instance?.onNav(null)
        else if (sbn.packageName in Prefs(this).allowed) countUnread()
    }

    override fun onListenerConnected() {
        connected = true
        Live.log("notifications: connected")
        countUnread()
    }

    // Android drops the listener after an app update or under memory pressure, and calls, music
    // and messages all go quiet with it. Ask straight away to be bound again.
    override fun onListenerDisconnected() {
        connected = false
        Live.log("notifications: disconnected, asking Android to reconnect")
        rebind(this)
    }

    /** Messages still in the shade from the apps the rider forwards: the dash's "unread" count. */
    private fun countUnread() {
        val allowed = Prefs(this).allowed
        Live.unread.value = runCatching {
            activeNotifications.count { s ->
                s.packageName in allowed && s.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                    s.notification.category != Notification.CATEGORY_CALL
            }
        }.getOrDefault(Live.unread.value)
    }

    private fun isCall(sbn: StatusBarNotification, title: String, text: String): Boolean {
        val n = sbn.notification
        if (n.category == Notification.CATEGORY_CALL) return true
        if (n.extras.containsKey(Notification.EXTRA_CALL_PERSON)) return true
        // WhatsApp and Teams don't always tag the category; a call is ongoing or rings full screen.
        return sbn.packageName in CallText.VOIP_APPS && (sbn.isOngoing || n.fullScreenIntent != null) &&
            CallText.looksLikeCall(title, text)
    }

    private fun appLabel(pkg: String): String? = Prefs.APPS[pkg] ?: runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    /**
     * Hands the call to the service, or keeps it for a service that starts during the call.
     * Never starts the service: notifications alone must not wake Helianthus without the bike.
     */
    private fun onCall(c: DashService.Call) {
        DashService.instance?.onCall(c) ?: run { DashService.pendingCall = c }
    }

    // Maps doesn't always tag CATEGORY_NAVIGATION; ongoing is the reliable signal.
    private fun isGuidance(sbn: StatusBarNotification) = sbn.packageName in NAV_APPS &&
        (sbn.isOngoing || sbn.notification.category == Notification.CATEGORY_NAVIGATION)

    /** The running service, if any. A message or Maps guidance never starts it. */
    private fun service(): DashService? = DashService.instance

    @Suppress("DEPRECATION") // typed getParcelable is API 33; minSdk is 31
    private inline fun <reified T> android.os.Bundle.parcel(key: String): T? = get(key) as? T

    companion object {
        /** The notification of the call on the dash now, so its removal clears the banner. */
        private var callKey: String? = null

        /** Bound by Android right now. Calls, music and messages need it. */
        @Volatile var connected = false; private set

        fun granted(ctx: android.content.Context) = ctx.getSystemService(android.app.NotificationManager::class.java)
            .isNotificationListenerAccessGranted(android.content.ComponentName(ctx, DashNotificationListener::class.java))

        fun rebind(ctx: android.content.Context) = runCatching {
            requestRebind(android.content.ComponentName(ctx, DashNotificationListener::class.java))
        }.onFailure { Live.log("notifications: rebind refused ($it)") }
        val NAV_APPS = setOf("com.google.android.apps.maps", "net.osmand", "net.osmand.plus")
    }
}
