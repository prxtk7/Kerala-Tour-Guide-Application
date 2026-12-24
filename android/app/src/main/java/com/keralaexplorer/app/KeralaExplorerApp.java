package com.keralaexplorer.app;

import android.app.Application;

/** Application entry point; builds the {@link AppContainer}. */
public class KeralaExplorerApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        AppContainer.init(this);
    }
}
