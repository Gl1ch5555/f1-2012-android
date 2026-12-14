#!/usr/bin/env python3
"""Check real Java launch options and compare them to the compiled APK config."""
from pathlib import Path
import tempfile,subprocess as sp,sys,zipfile
root=Path(__file__).resolve().parents[2]
src=root/'android/app/src/main/java/com/f12012/android'
assert 'args.addAll(GameOptions.arguments(this));' in (src/'GameActivity.java').read_text()
assert 'GameOptions.set(MainActivity.this, key, value);' in (src/'MainActivity.java').read_text()
with zipfile.ZipFile(sys.argv[1]) as z:
    dex=b''.join(z.read(f) for f in z.namelist() if f.startswith('classes') and f.endswith('.dex'))
    assert b'renderfix_output_pass' in dex and b'--vulkan_allow_present_mode_fifo_relaxed=false' in dex
    assert b'--vulkan_allow_present_mode_immediate=false' in dex and b'--vulkan_allow_present_mode_mailbox=' in dex
    toml=z.read('assets/f1_2012.toml')
    assert b'renderfix_output_pass = "raster"' in toml and b'vulkan_allow_present_mode_mailbox = false' in toml
    assert b'data-output-pass' not in z.read('assets/launcher/index.html') # buttons are populated by JS
    assert b'renderOutputPass' in z.read('assets/launcher/launcher.js')
with tempfile.TemporaryDirectory() as work:
    w=Path(work)
    a=w/'android/content'; a.mkdir(parents=True)
    (a/'SharedPreferences.java').write_text("""
package android.content;
import java.util.*;
public class SharedPreferences {
  private final Map<String,Object> vals = new HashMap<>();
  public boolean contains(String k) {return vals.containsKey(k);}
  public int getInt(String k,int d) {return (Integer)vals.getOrDefault(k,d);}
  public String getString(String k,String d) {return (String)vals.getOrDefault(k,d);}
  public Editor edit(){return new Editor();}
  public class Editor {
    private final Map<String,Object> ops=new HashMap<>();
    public Editor putString(String k,String v){ops.put(k,v);return this;}
    public Editor putInt(String k,int v){ops.put(k,v);return this;}
    public Editor remove(String k){ops.put(k,null);return this;}
    public void apply(){for(var p:ops.entrySet()){if(p.getValue()==null) vals.remove(p.getKey());
                                                    else vals.put(p.getKey(),p.getValue());}}
  }
}
""")
    (a/'Context.java').write_text("""
package android.content;
public class Context {
  public static final int MODE_PRIVATE=0;
  private final SharedPreferences p=new SharedPreferences();
  public SharedPreferences getSharedPreferences(String name, int mode){return p;}
}
""")
    case=w/'PresentationLaunch.java'
    case.write_text("""
package com.f12012.android;
import android.content.Context;
public class PresentationLaunch {
    static boolean has(Context c,String s){return GameOptions.arguments(c).contains(s);}
    public static void main(String[] args) {
        Context c=new Context();
        assert has(c,"--gpu_plugin=xenos");
        assert has(c,"--renderfix_output_pass=raster");
        assert has(c,"--vulkan_allow_present_mode_mailbox=false");
        assert has(c,"--vulkan_allow_present_mode_immediate=false");
        assert has(c,"--vulkan_allow_present_mode_fifo_relaxed=false");
        assert GameRenderer.resolve("gles-native-experimental")==GameRenderer.VULKAN;
        assert !GameRenderer.select(c,"gles-native-experimental");
        for(String mode : new String[]{"compute","raw","raster"}) {
            GameOptions.set(c,GameOptions.OUTPUT_PASS,mode);
            assert has(c,"--renderfix_output_pass="+mode);
            assert has(c,"--gpu_plugin=xenos");
        }
        GameOptions.set(c,GameOptions.OUTPUT_PASS,"madeup");
        assert has(c,"--renderfix_output_pass=raster");
        GameOptions.set(c,GameOptions.QUEUE_MODE,"mailbox");
        assert has(c,"--vulkan_allow_present_mode_mailbox=true");
        assert !has(c,"--renderfix_present_queue=mailbox");
        GameOptions.set(c,GameOptions.QUEUE_MODE,"fifo");
        assert has(c,"--vulkan_allow_present_mode_mailbox=false");
        for (String x : new String[]{"small","none","full"}){
            GameOptions.set(c,"readback_resolve",x);
            assert has(c,"--readback_resolve="+x);
        }
        System.out.println("PASS JVM + APK DEX: Vulkan backend only, 3 real output passes, FIFO/Mailbox WSI, reject bad values, readback unchanged");
    }
}
""")
    sp.run(['javac','-d',w,*a.glob('*.java'),src/'GameOptions.java',src/'GameRenderer.java',case],check=True)
    sp.run(['java','-ea','-cp',w,'com.f12012.android.PresentationLaunch'],check=True)

