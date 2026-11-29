# Nothing reflective of our own: JSON is read by hand with org.json.
# The source is public, so names are left as written: shrunk, not renamed.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# WorkManager keeps its queue in a Room database, which Room makes by
# reflection; AGP 9's R8 full mode strips that constructor otherwise.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
