package de.robv.android.xposed;
public abstract class XC_MethodHook {
    public class Unhook {}
    public static final class MethodHookParam {
        public Object[] args; public Object result, thisObject; public boolean error;
        public Object getResult(){return result;}
        public void setResult(Object o){result=o; error=false;}
        public boolean hasThrowable(){return error;}
    }
    protected void afterHookedMethod(MethodHookParam p) throws Throwable {}
}
