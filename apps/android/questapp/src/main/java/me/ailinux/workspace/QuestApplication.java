package me.ailinux.workspace;

import android.app.Application;
import android.content.Context;
import rikka.shizuku.ShizukuProvider;

public final class QuestApplication extends Application {
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // This edition supports the user-authorized ADB Shizuku service, not Sui/root.
        ShizukuProvider.disableAutomaticSuiInitialization();
    }

    @Override public void onCreate() {
        super.onCreate();
        QuestShizukuSupport.install(new QuestShizukuAdapter(this));
    }
}
