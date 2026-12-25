package android.os;
import java.util.HashMap;
public final class Bundle {
    public final HashMap<String,Object> data = new HashMap<>();
    public Bundle(){}
    public Bundle(Bundle other){ data.putAll(other.data); }
    public void putBoolean(String k, boolean b){ data.put(k,b); }
    public boolean getBoolean(String k,boolean d){ return data.get(k) instanceof Boolean ? (Boolean)data.get(k) : d; }
}
