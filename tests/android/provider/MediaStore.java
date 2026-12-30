package android.provider;
import android.content.Context;
public final class MediaStore {
    public static volatile long generation = 1;
    public static String getVersion(Context app) { return "test-media"; }
    public static long getGeneration(Context app, String volume) {
        assert "external_primary".equals(volume);
        return generation;
    }
}
