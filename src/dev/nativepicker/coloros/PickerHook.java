package dev.nativepicker.coloros;

import android.os.Bundle;
import java.util.concurrent.atomic.AtomicBoolean;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/** 在 ColorOS 相册回答本地数据源可用性查询时，选择 Android 自带的数据源。 */
public final class PickerHook implements IXposedHookLoadPackage {
    private static final String GALLERY = "com.coloros.gallery3d";
    private static final String AUTHORITY = "com.coloros.gallery3d.photopicker";
    private static final String PROVIDER =
        "com.oplus.gallery.openabilitypage.photopicker.GalleryCloudMediaProvider";
    private static final String AVAILABLE = "gallery_data_is_available";

    @Override public void handleLoadPackage(LoadPackageParam pkg) {
        if (!GALLERY.equals(pkg.packageName) || pkg.classLoader == null) return;
        try {
            XposedHelpers.findAndHookMethod(PROVIDER, pkg.classLoader, "call",
                String.class, String.class, String.class, Bundle.class, new AvailabilityHook());
            XposedBridge.log("[NativePicker] Gallery availability hook registered");
        } catch (LinkageError | RuntimeException incompatible) {
            XposedBridge.log("[NativePicker] Gallery hook unavailable: "
                + incompatible.getClass().getName());
        }
        if (GALLERY.equals(pkg.processName)) {
            try {
                GalleryRepair.install(pkg.classLoader);
            } catch (LinkageError | RuntimeException incompatible) {
                XposedBridge.log("[NativePicker] Gallery repair unavailable: "
                    + incompatible.getClass().getName());
            }
        }
    }

    private static final class AvailabilityHook extends XC_MethodHook {
        private final AtomicBoolean reported = new AtomicBoolean();

        @Override protected void afterHookedMethod(MethodHookParam param) {
            // 仅处理 call(authority, method, arg, extras)，保留原始异常及所有其他调用。
            if (param.hasThrowable() || !AUTHORITY.equals(param.args[0])
                    || !"isGalleryDataValid".equals(param.args[1])) return;
            Object answer = param.getResult();
            if (!(answer instanceof Bundle)) return;
            Bundle original = (Bundle) answer;
            if (!original.getBoolean(AVAILABLE, false)) return;
            // 保留版本号及厂商新增字段，不就地修改原 Bundle。
            Bundle reply = new Bundle(original);
            reply.putBoolean(AVAILABLE, false);
            param.setResult(reply);
            if (reported.compareAndSet(false, true)) {
                XposedBridge.log("[NativePicker] isGalleryDataValid: gallery_data_is_available=false");
            }
        }
    }
}
