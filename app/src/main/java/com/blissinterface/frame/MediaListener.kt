package com.blissinterface.frame

import android.service.notification.NotificationListenerService

// Empty on purpose: having this listener enabled is what lets Frame read the "now playing" media session.
class MediaListener : NotificationListenerService()
