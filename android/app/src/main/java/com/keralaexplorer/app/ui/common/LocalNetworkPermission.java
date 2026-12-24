package com.keralaexplorer.app.ui.common;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

/**
 * Android 17 local network permission (TECHNICAL_DESIGN §A4.1, DEVELOPMENT_PLAN VF-23, VF-26).
 * Only the debug manifest declares it; release builds never need or request it.
 */
public final class LocalNetworkPermission {

    public static final String PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK";
    static final int API_LEVEL_LOCAL_NETWORK_PROTECTION = 37;

    /** What the entry screen shows or does next. */
    public enum Action {
        /** Nothing: not required, or already granted. */
        NONE,
        /** Launch the system permission request. */
        REQUEST,
        /** Explain why access is needed, with "Allow access" (re-request) and "Not now". */
        SHOW_RATIONALE,
        /** Point to the app's settings ("Nearby devices"); no further request. */
        SHOW_SETTINGS_HINT
    }

    private LocalNetworkPermission() {
    }

    /** First creation of the entry screen: request only when required and not granted. */
    @NonNull
    public static Action onEntry(boolean required, boolean granted) {
        return required && !granted ? Action.REQUEST : Action.NONE;
    }

    /**
     * After a denial (or when a call failed while the permission is missing): explain and offer
     * a re-request only while the platform says a rationale is appropriate and the user has not
     * denied the re-request already; otherwise fall back to Settings.
     */
    @NonNull
    public static Action afterDenial(boolean required, boolean granted,
                                     boolean shouldShowRationale, boolean reRequestDenied) {
        if (!required || granted) {
            return Action.NONE;
        }
        return shouldShowRationale && !reRequestDenied
                ? Action.SHOW_RATIONALE
                : Action.SHOW_SETTINGS_HINT;
    }

    /** True on API 37+ when this build declares the permission. */
    public static boolean isRequired(@NonNull Context context) {
        return Build.VERSION.SDK_INT >= API_LEVEL_LOCAL_NETWORK_PROTECTION
                && declaresPermission(context);
    }

    public static boolean isGranted(@NonNull Context context) {
        return ContextCompat.checkSelfPermission(context, PERMISSION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** True when the permission is required and not granted. */
    public static boolean isMissing(@NonNull Context context) {
        return isRequired(context) && !isGranted(context);
    }

    public static boolean shouldShowRationale(@NonNull Activity activity) {
        return ActivityCompat.shouldShowRequestPermissionRationale(activity, PERMISSION);
    }

    private static boolean declaresPermission(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        return declaresPermissionApi33(context);
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static boolean declaresPermissionApi33(@NonNull Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(),
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS));
            if (info.requestedPermissions != null) {
                for (String requested : info.requestedPermissions) {
                    if (PERMISSION.equals(requested)) {
                        return true;
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException e) {
            // Own package is always installed; treat as not declared.
        }
        return false;
    }
}
