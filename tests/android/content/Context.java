package android.content;
import android.content.pm.PackageManager;
public abstract class Context {
    public Context getApplicationContext() { return this; }
    public String getPackageName() { return "com.coloros.gallery3d"; }
    public abstract java.io.File getDatabasePath(String name);
    public abstract java.io.File getNoBackupFilesDir();
    public abstract ContentResolver getContentResolver();
    public abstract PackageManager getPackageManager();
    public int checkCallingOrSelfPermission(String permission) { return 0; }
}
