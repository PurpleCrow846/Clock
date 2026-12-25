# EventBus
-keepattributes *Annotation*
-keepclassmembers class ** {
    @org.greenrobot.eventbus.Subscribe <methods>;
}
-keep enum org.greenrobot.eventbus.ThreadMode { *; }

# Gson persists user-added alarm sounds as AlarmSound JSON in SharedPreferences
-keep class org.fossify.commons.models.AlarmSound { *; }

# Gson (commons ContactsDao converters) persists local contact emails, addresses, events, and IMs as JSON
-keep class org.fossify.commons.models.contacts.Email { *; }
-keep class org.fossify.commons.models.contacts.Address { *; }
-keep class org.fossify.commons.models.contacts.Event { *; }
-keep class org.fossify.commons.models.contacts.IM { *; }
