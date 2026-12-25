package de.robv.android.xposed;
public class XposedBridge {
    public static int logs;
    public static synchronized void log(String msg){ System.out.println(msg); logs++; }
}
