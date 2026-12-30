package android.content;
import android.database.Cursor;
import android.net.Uri;
public abstract class ContentResolver {
    public abstract Cursor query(Uri u, String[] cols, android.os.Bundle b, android.os.CancellationSignal s);
    public abstract void registerContentObserver(Uri u, boolean descendants, android.database.ContentObserver observer);
    public abstract Cursor query(Uri u, String[] cols, String selection, String[] args, String order);
}
