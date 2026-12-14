package com.f12012.android;

import static org.junit.Assert.*;
import android.content.Context;
import android.view.InputDevice;
import android.view.MotionEvent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.shadows.ShadowView;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,instrumentedPackages={"com.f12012.android"},shadows=RacePadMultitouchTest.JniSink.class)
public final class RacePadMultitouchTest {
    @Implements(value=TouchControlsView.class,isInAndroidSdk=false)
    public static class JniSink extends ShadowView {
        static int[] state = new int[7];
        @Implementation
        protected static void nativeSetTouchState(int buttons, int x, int y, int rx, int ry, int brake, int gas) {
            state = new int[]{buttons,x,y,rx,ry,brake,gas};
        }
    }

    private TouchControlsView pad;
    private void send(int action,int index,int[] ids,float... xy) {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[ids.length];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[ids.length];
        for (int i=0;i<ids.length;i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = ids[i];
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = xy[i*2] * pad.getWidth();
            coords[i].y = xy[i*2+1] * pad.getHeight();
            coords[i].pressure = coords[i].size = 1f;
        }
        MotionEvent m = MotionEvent.obtain(100,120,action | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                ids.length,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
        assertTrue(pad.dispatchTouchEvent(m));
        m.recycle();
    }

    @Test public void capturesTouchOwnersAndNeutralizesWhenFocusIsLost() {
        Context c = RuntimeEnvironment.getApplication();
        c.getSharedPreferences(TouchControlsView.PREFS,0).edit().clear().commit();
        pad = new TouchControlsView(c);
        pad.layout(0,0,2400,1080);
        send(0,0,new int[]{3},.107f,.395f);send(1,0,new int[]{3},.107f,.395f);
        assertTrue(pad.isRacing());
        send(0,0,new int[]{8},.326f,.72f);
        send(5,1,new int[]{8,4},.326f,.72f,.93f,.553f);
        send(5,2,new int[]{8,4,11},.38f,.72f,.93f,.553f,.198f,.43f);
        assertEquals(256,JniSink.state[0]);assertTrue(JniSink.state[1]>10000);
        assertEquals(255,JniSink.state[6]);
        send(6,1,new int[]{8,4,11},.38f,.72f,.93f,.553f,.198f,.43f);
        send(2,0,new int[]{11,8},.198f,.43f,.38f,.72f);
        assertEquals(256,JniSink.state[0]);assertTrue(JniSink.state[1]>10000);
        assertEquals(0,JniSink.state[6]);
        send(6,0,new int[]{11,8},.198f,.43f,.38f,.72f);
        send(5,1,new int[]{8,17},.38f,.72f,.93f,.553f);
        send(2,0,new int[]{8,17},.38f,.72f,.805f,.554f);
        assertEquals(255,JniSink.state[5]);assertEquals(0,JniSink.state[6]);
        send(2,0,new int[]{8,17},.38f,.72f,.687f,.438f);
        assertEquals(0,JniSink.state[0]);assertEquals(0,JniSink.state[5]);assertEquals(0,JniSink.state[6]);
        pad.setInputPaused(true);
        assertArrayEquals(new int[7],JniSink.state);
        pad.setTilt(.75f);
        pad.setInputPaused(false);
        send(2,0,new int[]{8,17},.38f,.72f,.93f,.553f);
        assertArrayEquals(new int[7],JniSink.state);
    }
}
