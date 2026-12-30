package android.database;
public abstract class ContentObserver {
    public ContentObserver(android.os.Handler h) {}
    public abstract void onChange(boolean self);
}
