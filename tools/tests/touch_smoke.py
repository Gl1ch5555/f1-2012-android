"""Exercise real TouchControlsView methods on desktop; replace Android/JNI endpoints, not logic.
Requires JDK 17+. Optional positional output directory receives AWT previews (not device shots).
"""
from pathlib import Path
import subprocess, tempfile, re, sys
src = Path(__file__).resolve().parents[2] / "android/app/src/main/java/com/f12012/android"
code = (src/"TouchControlsView.java").read_text()
code = re.sub(r"^import (android|org.json).*;$|^package .*;$", "", code, flags=re.M)
code = re.sub(r"static native void nativeSetTouchState\((.*?)\);",
              r"static void nativeSetTouchState(\1) { Probe.input=new int[]{buttons,leftX,leftY,rightX,rightY,leftTrigger,rightTrigger}; }", code, flags=re.S)
code += """
class SparseArray<T> {
    private final java.util.Map<Integer,T> values = new java.util.HashMap<>();
    void clear(){values.clear();}
    void put(int id,T v){values.put(id,v);}
    void remove(int id){values.remove(id);}
    T get(int id){return values.get(id);}
}
class Context {
    static int MODE_PRIVATE=0;
    SharedPreferences getSharedPreferences(String k,int v){return new SharedPreferences();}
}
class SharedPreferences {
    boolean getBoolean(String k,boolean d){return d;}
    float getFloat(String k,float d){return d;}
    String getString(String k,String d){return d;}
    SharedPreferences edit(){return this;}
    SharedPreferences putBoolean(String k,boolean d){return this;}
    SharedPreferences putFloat(String k,float d){return this;}
    SharedPreferences putString(String k,String d){return this;}
    void apply(){}
}
class JSONException extends RuntimeException {}
class JSONObject {
    JSONObject(){}
    JSONObject(String s){}
    JSONObject put(String key,Object value){return this;}
    JSONObject optJSONObject(String key){return null;}
    boolean optBoolean(String key,boolean d){return d;}
    double optDouble(String key,double d){return d;}
}
class HapticFeedbackConstants { static int VIRTUAL_KEY=1; }
class MotionEvent {
    static final int ACTION_DOWN=0,ACTION_UP=1,ACTION_MOVE=2,ACTION_CANCEL=3,ACTION_POINTER_DOWN=5,ACTION_POINTER_UP=6;
    float[] data;
    int action,index;
    int[] ids;
    MotionEvent(int a,int i,int[] ids,float[] d){action=a;index=i;data=d;this.ids=ids;}
    int getPointerCount(){return data.length/2;}
    int getActionMasked(){return action;}
    int getActionIndex(){return index;}
    int getPointerId(int i){return ids == null ? i : ids[i];}
    int findPointerIndex(int id){for(int i=0;i<getPointerCount();i++) if(getPointerId(i)==id)return i; return -1;}
    float getX(int i){return data[i*2]*Probe.w;}
    float getY(int i){return data[i*2+1]*Probe.h;}
    float getX(){return getX(0);}
    float getY(){return getY(0);}
}
class View {
    View(Context c){}
    void setClickable(boolean b){}
    void setHapticFeedbackEnabled(boolean b){}
    void performHapticFeedback(int x){}
    int getWidth(){return Probe.w;}
    int getHeight(){return Probe.h;}
    void invalidate(){}
    protected void onDraw(Canvas c){}
    public boolean onTouchEvent(MotionEvent m){return false;}
}
class DashPathEffect { DashPathEffect(float[] f,float v){} }
class RectF extends java.awt.geom.Rectangle2D.Float {
    void set(float x,float y,float x1,float y1){setRect(x,y,x1-x,y1-y);}
}
class Typeface {static int BOLD=1;static Typeface create(String s,int b){return null;}}
class Paint {
    static int ANTI_ALIAS_FLAG=1;
    enum Align {CENTER}
    enum Style {STROKE}
    boolean stroke;
    int color;
    float size, width;
    Paint(int f){}
    void setTextAlign(Align a){}
    void setStyle(Style s){stroke=true;}
    void setColor(int c){color=c;}
    void setTypeface(Typeface t){}
    void setStrokeWidth(float w){width=w;}
    float getStrokeWidth(){return width;}
    void setTextSize(float s){size=s;}
    float getTextSize(){return size;}
    void setShadowLayer(float s,float w,float z,int c){}
    void clearShadowLayer(){}
    void setPathEffect(DashPathEffect p){}
}
class android { static class graphics { static class Path extends java.awt.geom.Path2D.Float {
    void close(){closePath();}
    void rewind(){reset();}
}}}
class Canvas {
    java.awt.image.BufferedImage bitmap=new java.awt.image.BufferedImage(Probe.w,Probe.h,2);
    java.awt.Graphics2D g=bitmap.createGraphics();
    java.awt.geom.AffineTransform last;
    Canvas(){
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new java.awt.GradientPaint(0,0,new java.awt.Color(0x596a79),0,Probe.h,new java.awt.Color(0x172434)));
        g.fillRect(0,0,Probe.w,Probe.h);
    }
    void save(){last=g.getTransform();}
    void restore(){g.setTransform(last);}
    void rotate(float a,float x,float y){g.rotate(Math.toRadians(a),x,y);}
    void drawColor(int c){}
    void drawPath(java.awt.Shape s,Paint p){
        g.setColor(new java.awt.Color(p.color,true));
        if (p.stroke){ g.setStroke(new java.awt.BasicStroke(p.width));g.draw(s); }else g.fill(s);
    }
    void drawCircle(float x,float y,float r,Paint p){drawPath(new java.awt.geom.Ellipse2D.Float(x-r,y-r,r*2,r*2),p);}
    void drawRect(float l,float t,float r,float b,Paint p){drawPath(new java.awt.geom.Rectangle2D.Float(l,t,r-l,b-t),p);}
    void drawRoundRect(RectF r,float x,float y,Paint p){drawPath(new java.awt.geom.RoundRectangle2D.Float(r.x,r.y,r.width,r.height,2*x,2*y),p);}
    void drawLine(float x,float y,float x2,float y2,Paint p){drawPath(new java.awt.geom.Line2D.Float(x,y,x2,y2),p);}
    void drawText(String s,float x,float y,Paint p){
        g.setColor(new java.awt.Color(p.color,true));
        g.setFont(new java.awt.Font("Liberation Sans",1,Math.round(p.size)));
        g.drawString(s,x-g.getFontMetrics().stringWidth(s)*.5f,y);
    }
}
class Probe {
    static int w,h;
    static int[] input;
    static TouchControlsView view;
    static void emit(int action,int i,float... coords){emitAs(action,i,null,coords);}
    static void emitAs(int action,int i,int[] ids,float... coords) {
        view.onTouchEvent(new MotionEvent(action,i,ids,coords));
    }
    static void assertHudFree() throws Exception {
        java.lang.reflect.Method hit=TouchControlsView.class.getDeclaredMethod("hitAny",float.class,float.class);
        hit.setAccessible(true);
        // Regions approximated from the supplied guest HUD screenshots; no
        // game images or busy/ready heuristics are built into the overlay.
        for(float[] box:new float[][]{
                {0f,.19f,.03f,.30f}, {.77f,.995f,.03f,.26f},
                {.10f,.21f,.66f,.88f}, {.74f,.99f,.765f,.985f}}) {
            for(int ix=0;ix<=8;ix++) for(int iy=0;iy<=8;iy++) {
                float x=(box[0]+(box[1]-box[0])*ix/8)*w, y=(box[2]+(box[3]-box[2])*iy/8)*h;
                assert hit.invoke(view,x,y)==null : "HUD overlap at "+x/w+","+y/h;
            }
        }
    }
    static void tap(float x,float y,int expected){
        emit(0,0,x,y);
        assert input[0]==expected : java.util.Arrays.toString(input);
        emit(1,0,x,y);
        neutral();
    }
    static void neutral(){assert java.util.Arrays.equals(input,new int[7]) : java.util.Arrays.toString(input);}
    static void screenshot(String[] args,String mode) throws Exception {
        Canvas c=new Canvas();
        view.onDraw(c);
        if(args.length>0) javax.imageio.ImageIO.write(c.bitmap,"png",new java.io.File(args[0],mode+"-"+w+".png"));
    }
    public static void main(String[] args) throws Exception {
        for(int[] dim:new int[][]{{2400,1080},{1920,1080},{1280,960},{568,320}}){
            w=dim[0];h=dim[1];
            view=new TouchControlsView(new Context());
            assert !view.isRacing();
            screenshot(args,"Menu");
            tap(.923f,.376f,16); tap(.93f,.78f,4096); tap(.816f,.78f,8192);
            tap(.107f,.68f,1); tap(.107f,.79f,2); tap(.068f,.735f,4); tap(.15f,.735f,8);
            tap(.107f,.395f,0);
            assert view.isRacing();
            screenshot(args,"Race");
            assertHudFree();
            tap(.311f,.43f,32768); tap(.198f,.43f,256); tap(.405f,.095f,512);
            tap(.687f,.438f,4096); tap(.687f,.634f,16384); tap(.314f,.095f,8192);
            tap(.60f,.095f,32); tap(.688f,.095f,16);
            emitAs(0,0,new int[]{8},.326f,.72f);
            emitAs(5,1,new int[]{8,4},.326f,.72f,.93f,.553f);
            emitAs(2,0,new int[]{8,4},.38f,.72f,.93f,.553f);
            assert input[1]>10000 && input[6]==255;
            emitAs(5,2,new int[]{8,4,11},.38f,.72f,.93f,.553f,.198f,.43f);
            assert input[0]==256 && input[1]>10000 && input[6]==255;
            emitAs(6,1,new int[]{8,4,11},.38f,.72f,.93f,.553f,.198f,.43f);
            emitAs(2,0,new int[]{11,8},.198f,.43f,.38f,.72f);
            assert input[0]==256 && input[1]>10000 && input[6]==0;
            emitAs(6,0,new int[]{11,8},.198f,.43f,.38f,.72f);
            emitAs(5,1,new int[]{8,17},.38f,.72f,.93f,.553f);
            emitAs(2,0,new int[]{8,17},.38f,.72f,.805f,.554f);
            assert input[1]>10000 && input[5]==255 && input[6]==0;
            emitAs(2,0,new int[]{8,17},.38f,.72f,.687f,.438f);
            assert input[0]==0 && input[5]==0 && input[6]==0; // Cannot shift via a pedal slide.
            emit(3,0);
            neutral();
            emit(0,0,.5f,.5f);emit(2,0,.93f,.553f);neutral();emit(1,0,.93f,.553f);
            view.tiltSteering=true;view.setTilt(.5f);assert input[1]==16384;
            emit(0,0,.93f,.553f);assert input[6]==255;
            view.setInputPaused(true);neutral();view.setTilt(.8f);neutral();
            view.setInputPaused(false);emit(2,0,.93f,.553f);neutral();
            view.setTilt(.5f);assert input[1]==16384;
            view.onGamepadActive();neutral();
            view.onGamepadGone();view.setTilt(0);
            tap(.5f,.91f,0);assert view.isEditing();
            view.setEditing(false);
            tap(.5f,.095f,0);assert !view.isRacing();
            view.setTilt(.5f);neutral();
            System.out.println(w+"x"+h+": menu, D-pad, race controls, three fingers, cancel, tilt, gamepad, edit, return OK");
        }
    }
}
"""
with tempfile.TemporaryDirectory() as temp:
    target = Path(temp)/"TouchControlsView.java"
    target.write_text(code)
    subprocess.run(["javac","-encoding","UTF-8",str(target)],check=True)
    subprocess.run(["java","-ea","-Djava.awt.headless=true","-cp",temp,"Probe",*sys.argv[1:]],check=True)
