package de.robv.android.xposed;
import android.os.Bundle;
public class XposedHelpers {
    static XC_MethodHook hook, resume, appCreated;
    public static XC_MethodHook.Unhook findAndHookMethod(String c, ClassLoader cl,String name,Object... parts){
        if (c.equals("android.app.Instrumentation")) {
            assert name.equals("callApplicationOnCreate") && parts.length==2;
            assert parts[0]==android.app.Application.class;
            appCreated=(XC_MethodHook)parts[1];
            return null;
        }
        if (c.equals("com.coloros.gallery3d.app.MainActivity")) {
            assert parts.length==1 && name.equals("onResume");
            resume=(XC_MethodHook)parts[0];
            return null;
        }
        assert c.equals("com.oplus.gallery.openabilitypage.photopicker.GalleryCloudMediaProvider");
        assert name.equals("call") && parts.length==5 && cl==XposedHelpers.class.getClassLoader();
        assert parts[0]==String.class && parts[1]==String.class && parts[2]==String.class && parts[3]==Bundle.class;
        hook=(XC_MethodHook)parts[4]; return null;
    }
}
