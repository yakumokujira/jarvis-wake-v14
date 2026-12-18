package jp.jarvis.wake;

import android.service.notification.NotificationListenerService;

/** Only to authorize MediaSessionManager access after explicit user approval.
 *  We intentionally do not inspect, save, or forward any notification content.
 */
public final class MediaAccessListener extends NotificationListenerService { }
