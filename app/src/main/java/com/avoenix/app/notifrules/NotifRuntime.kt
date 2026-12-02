package com.avoenix.app.notifrules

import android.content.Context

/** One dispatcher for the whole process, shared by the listener service and the screens. */
object NotifRuntime {
    private var dispatcher: NotifDispatcher? = null

    fun dispatcher(ctx: Context): NotifDispatcher = synchronized(this) {
        dispatcher ?: NotifDispatcher(AndroidNotifPorts(ctx.applicationContext)).also { dispatcher = it }
    }

    /** The Notification Engine was switched off: drop everything held in memory and let Android unbind the listener. */
    fun stop() {
        synchronized(this) { dispatcher?.reset() }
        NotifRepo.clearSamples()
        AvoenixNotificationListener.requestUnbind()
    }
}
