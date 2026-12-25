package de.robv.android.xposed;
import android.os.Bundle;
public class XposedHelpers {
    static XC_MethodHook hook;
    public static XC_MethodHook.Unhook findAndHookMethod(String c, ClassLoader cl,String name,Object... parts){
        assert c.equals("com.oplus.gallery.openabilitypage.photopicker.GalleryCloudMediaProvider");
        assert name.equals("call") && parts.length==5 && cl==XposedHelpers.class.getClassLoader();
        assert parts[0]==String.class && parts[1]==String.class && parts[2]==String.class && parts[3]==Bundle.class;
        hook=(XC_MethodHook)parts[4]; return null;
    }
}
