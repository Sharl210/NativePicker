package de.robv.android.xposed;
import android.os.Bundle;
import dev.nativepicker.coloros.PickerHook;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;
import de.robv.android.xposed.XC_MethodHook.MethodHookParam;
public final class TestEntry {
    static final String AUTH="com.coloros.gallery3d.photopicker", KEY="gallery_data_is_available", METHOD="isGalleryDataValid";
    static Object run(String auth,String method,Object original,boolean error) throws Throwable {
        MethodHookParam p=new MethodHookParam();
        p.args=new Object[]{auth,method,null,null}; p.result=original; p.error=error;
        XposedHelpers.hook.afterHookedMethod(p);
        assert p.error==error;
        return p.result;
    }
    public static void main(String[] args) throws Throwable {
        if (!TestEntry.class.desiredAssertionStatus()) throw new Error();
        IXposedHookLoadPackage module=new PickerHook();
        LoadPackageParam p=new LoadPackageParam();
        p.classLoader=TestEntry.class.getClassLoader(); p.packageName="com.android.providers.media.module";
        module.handleLoadPackage(p); assert XposedHelpers.hook==null;
        p.packageName="com.coloros.gallery3d"; module.handleLoadPackage(p);
        assert XposedHelpers.hook!=null;
        Bundle b=new Bundle(); b.putBoolean(KEY,true); b.data.put("gallery_picker_provider_version",1);
        assert run("other",METHOD,b,false)==b;
        assert run(AUTH,"android:createSurfaceController",b,false)==b;
        assert run(AUTH,METHOD,b,true)==b;
        assert run(AUTH,METHOD,null,false)==null;
        assert run(AUTH,METHOD,"other",false)=="other";
        Bundle missing=new Bundle();
        assert run(AUTH,METHOD,missing,false)==missing;
        missing.putBoolean(KEY,false);
        assert run(AUTH,METHOD,missing,false)==missing;
        assert XposedBridge.logs==1;
        for(int i=0;i<2;i++) {
            Bundle answer=(Bundle)run(AUTH,METHOD,b,false);
            assert answer!=b && b.getBoolean(KEY,false) && !answer.getBoolean(KEY,true);
            assert answer.data.size()==2 && answer.data.get("gallery_picker_provider_version").equals(1);
        }
        assert XposedBridge.logs==2;
        System.out.println("PASS: actual compiled entry point + simulated Android/Xposed callbacks");
        assert XposedHelpers.resume==null && XposedHelpers.appCreated==null;
        p.processName=p.packageName;
        module.handleLoadPackage(p);
        assert XposedHelpers.resume!=null && XposedHelpers.appCreated!=null;
        try {
            RepairTest.run();
            assert run(AUTH,METHOD,b,false)!=b;
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
        System.exit(0);
    }
}
