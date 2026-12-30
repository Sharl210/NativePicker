package android.database;
public interface Cursor extends java.io.Closeable {
    boolean moveToNext();
    long getLong(int index);
    String getString(int index);
    void close();
}
