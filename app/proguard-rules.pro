# Category and account pickers look up saved drawable names through R.drawable.
-keep class com.oentap.ledger.R$drawable { public static <fields>; }

# CalendarView constructs the week bar and page views with getConstructor(Context.class).
-keepclassmembers class com.haibin.calendarview.* extends android.view.View {
    public <init>(android.content.Context);
}
# The month_view XML attribute names this class for Class.forName().
-keep class com.oentap.ledger.detail.widget.DetailCalendarMonthView {
    public <init>(android.content.Context);
}

# Settings use class-name intents. WorkManager stores worker names in its database.
-keepnames class com.oentap.ledger.** extends android.app.Activity
-keep class com.oentap.ledger.** extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
# WorkManager also reconstructs its input merger from the persisted class name.
-keep class androidx.work.** extends androidx.work.InputMerger {
    public <init>();
}

# Gson uses these field names in backups, filters, templates and saved preferences.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep class com.google.gson.reflect.TypeToken
-keep class * extends com.google.gson.reflect.TypeToken
-keep class com.oentap.ledger.data.entity.** { <fields>; <init>(...); }
-keep class com.oentap.ledger.transfer.backup.BackupSnapshot { <fields>; <init>(...); }
-keep class com.oentap.ledger.transfer.backup.BackupPreference { <fields>; <init>(...); }
-keep class com.oentap.ledger.transfer.backup.BackupPreferenceEntry { <fields>; <init>(...); }
-keep class com.oentap.ledger.transfer.export.ExportConfig { <fields>; <init>(...); }
-keep class com.oentap.ledger.transfer.import.ImportBatch { <fields>; <init>(...); }
-keep class com.oentap.ledger.auto.data.AutoSourceConfig { <fields>; <init>(...); }
-keep class com.oentap.ledger.auto.parser.ParserModel { <fields>; <init>(...); }
-keep class com.oentap.ledger.auto.parser.AutoDraftModel { <fields>; <init>(...); }
-keep class com.oentap.ledger.auto.parser.MultiAccountItem { <fields>; <init>(...); }
-keep class com.oentap.ledger.main.entry.MultiAccountEntry { <fields>; <init>(...); }
-keep class com.oentap.ledger.auto.parser.ParsedDetail { <fields>; <init>(...); }
-keep class com.oentap.ledger.budget.cycle.CycleDetailModel { <fields>; <init>(...); }
-keep class com.oentap.ledger.detail.extra.InstallmentItem { <fields>; <init>(...); }
-keep class com.oentap.ledger.detail.extra.InstallmentCustom* { <fields>; <init>(...); }
-keep class com.oentap.ledger.detail.extra.RefundRecord { <fields>; <init>(...); }
-keep class com.oentap.ledger.extra.CommonRemark { <fields>; <init>(...); }
-keep class com.oentap.ledger.extra.DetailFilter { <fields>; <init>(...); }
-keep class com.oentap.ledger.extra.SavedFilter { <fields>; <init>(...); }
-keep class com.oentap.ledger.manage.DetailAction*Model { <fields>; <init>(...); }
-keep class com.oentap.ledger.misc.DetailPhotoStore$PhotoModel { <fields>; <init>(...); }
-keep class com.oentap.ledger.scheme.SchemeModel { <fields>; <init>(...); }
-keep class com.oentap.ledger.sms.SmsRecord { <fields>; <init>(...); }

# WebDAV XML models are instantiated reflectively by Simple XML.
-keep class com.thegrizzlylabs.sardineandroid.model.** { *; }
