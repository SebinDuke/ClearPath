# Keep BroadcastReceivers referenced by AndroidManifest.xml
-keep public class * extends android.content.BroadcastReceiver

# Keep Activities referenced by AndroidManifest.xml
-keep public class * extends android.app.Activity
