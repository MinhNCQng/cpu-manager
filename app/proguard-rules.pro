# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.cpu.manager.domain.model.**$$serializer { *; }
-keepclassmembers class com.cpu.manager.domain.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.cpu.manager.domain.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Room / WorkManager Database_Impl and Worker constructors under R8 full mode
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep AndroidViewModel constructors under R8 full mode
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}
