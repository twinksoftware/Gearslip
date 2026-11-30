# The instrumentation APK shares these dependencies with the target app. Its runner and
# tests call Kotlin facades and coroutine helpers which the app itself may not use. R8
# cannot see those references while shrinking the app; keep the shared runtime for debug
# instrumentation. Release shrinking still uses only proguard-rules.pro.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
