package android.os;
import java.util.HashMap;
public final class Bundle {
    public final HashMap<String,Object> data = new HashMap<>();
    public Bundle(){}
    public Bundle(Bundle other){ data.putAll(other.data); }
    public void putBoolean(String k, boolean b){ data.put(k,b); }
    public void putString(String k, String s){ data.put(k,s); }
    public void putStringArray(String k, String[] a){ data.put(k,a); }
    public boolean getBoolean(String k,boolean d){ return data.get(k) instanceof Boolean ? (Boolean)data.get(k) : d; }
}
