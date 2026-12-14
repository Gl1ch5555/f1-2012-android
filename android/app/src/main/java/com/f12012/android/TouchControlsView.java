package com.f12012.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The on-screen gamepad: a full Xbox 360 pad (both sticks, triggers, bumpers, D-pad, A/B/X/Y, Back and Start)
 * that the player can rearrange.
 *
 * Positions are stored as fractions of the view (centre x of the width, centre y of the height) and sizes as a
 * fraction of the height, so a layout keeps its shape on any screen. The state goes to the SDK's touch pad
 * (rex_sdl_set_touch_gamepad_state) only when it changes, and the view redraws only then.
 */
public final class TouchControlsView extends View {
    // XInput button bits (X_INPUT_GAMEPAD_*).
    static final int DPAD_UP = 0x0001, DPAD_DOWN = 0x0002, DPAD_LEFT = 0x0004, DPAD_RIGHT = 0x0008;
    static final int START = 0x0010, BACK = 0x0020, LTHUMB = 0x0040, RTHUMB = 0x0080;
    static final int LB = 0x0100, RB = 0x0200, A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;

    private static final int BUTTON = 0, STICK = 1, DPAD = 2, PEDAL = 3, MENU = 4, MODE = 5;
    private static final int TRIGGER_NONE = 0, TRIGGER_LEFT = 1, TRIGGER_RIGHT = 2;
    static final String PREFS = "nfsmw_controls";

    static native void nativeSetTouchState(int buttons, int leftX, int leftY, int rightX, int rightY,
                                           int leftTrigger, int rightTrigger);

    /** One control of the pad. */
    static final class Control {
        final String id;
        final int type;
        final String label;
        final String hint;
        final int mask;
        final int trigger;
        final int color;
        final float defX, defY, defSize;
        final boolean defVisible;
        float x, y, size;
        boolean visible;

        // Play state.
        boolean pressed;
        int dpad;                  // D-pad bits pressed
        int pointer = -1;          // stick: the finger that holds it
        float originX, originY;    // stick: where that finger went down
        float knobX, knobY;        // stick: -1..1

        Control(String id, int type, String label, String hint, int mask, int trigger, int color,
                float x, float y, float size, boolean visible) {
            this.id = id;
            this.type = type;
            this.label = label;
            this.hint = hint;
            this.mask = mask;
            this.trigger = trigger;
            this.color = color;
            this.defX = x;
            this.defY = y;
            this.defSize = size;
            this.defVisible = visible;
            reset();
        }

        void reset() {
            x = defX;
            y = defY;
            size = defSize;
            visible = defVisible;
        }
    }

    /** What the activity shows around the pad: the editor toolbar and the settings dialog. */
    interface Host {
        void onEditModeChanged(boolean editing);
    }

    private final List<Control> racing = new ArrayList<>();
    private final List<Control> navigation = new ArrayList<>();
    private List<Control> controls = navigation;
    private final SparseArray<Control> held = new SparseArray<>();
    private boolean inputPaused;
    private Control command;
    private int commandPointer = -1;
    private final android.graphics.Path arrow = new android.graphics.Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final SharedPreferences prefs;
    private Host host;

    // Settings.
    float opacity = 0.75f;
    boolean haptics = true;
    boolean tiltSteering = false;
    float tiltSensitivity = 1.0f;   // 1 = full lock at 30 degrees
    boolean hideWithGamepad = true;
    boolean stretch = true;

    // State.
    private boolean editing;
    private boolean hiddenByGamepad;
    private Control selected;
    private float dragDX, dragDY;
    private float pinchStart, sizeAtPinch;
    private float tilt;             // -1..1 from the gravity sensor
    private int lastButtons = -1, lastLX, lastLY, lastRX, lastRY, lastLT = -1, lastRT = -1;

    public TouchControlsView(Context context) {
        super(context);
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        setClickable(true);
        setHapticFeedbackEnabled(true);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextAlign(Paint.Align.CENTER);
        stroke.setStyle(Paint.Style.STROKE);
        dashed.setStyle(Paint.Style.STROKE);
        dashed.setPathEffect(new DashPathEffect(new float[] {14f, 10f}, 0f));
        createControls();
        load();
    }

    void setHost(Host host) {
        this.host = host;
    }

    // ---- Layout ------------------------------------------------------------------------------------------

    private void createControls() {
        final int grey = 0xFFBCD4E1;
        // Xbox 360 manual, Controls, page 3. Keep physical button letters for menu prompts.
        // Keep upper corners, the lower-left map and lower-right instrument panel clear
        // in the default race layout; tuning profiles remain editable.
        add(new Control("ls", STICK, "", "РУЛЬ", 0, 0, grey, .326f, .72f, .28f, true));
        add(new Control("dpad", DPAD, "", "", 0, 0, grey, .084f, .437f, .192f, true));
        add(new Control("lb", BUTTON, "LB", "KERS", LB, 0, 0xFFFFBE29, .198f, .43f, .152f, true));
        add(new Control("y", BUTTON, "Y", "DRS", Y, 0, 0xFF3FDDCA, .311f, .43f, .152f, true));
        add(new Control("rt", PEDAL, "ГАЗ", "RT", 0, TRIGGER_RIGHT, 0xFF45DCA4, .93f, .553f, .335f, true));
        add(new Control("lt", PEDAL, "ТОРМОЗ", "LT", 0, TRIGGER_LEFT, 0xFFFF4B54, .805f, .554f, .30f, true));
        add(new Control("a", BUTTON, "A", "+1", A, 0, 0xFF76E4A0, .687f, .438f, .151f, true));
        add(new Control("x", BUTTON, "X", "−1", X, 0, 0xFF73C8FF, .687f, .634f, .151f, true));
        add(new Control("b", BUTTON, "B", "ИНФО", B, 0, 0xFFFF7177, .314f, .095f, .128f, true));
        add(new Control("rb", BUTTON, "RB", "ВИД", RB, 0, grey, .405f, .095f, .128f, true));
        add(new Control("back", BUTTON, "BACK", "ПОВТОР", BACK, 0, grey, .60f, .095f, .128f, true));
        add(new Control("start", BUTTON, "START", "ПАУЗА", START, 0, grey, .688f, .095f, .144f, true));
        add(new Control("menu", MENU, "СЕТАП", "", 0, 0, grey, .5f, .91f, .145f, true));
        add(new Control("rs", STICK, "", "ОБЗОР", 0, 0, grey, .565f, .674f, .21f, false));
        add(new Control("l3", BUTTON, "L3", "", LTHUMB, 0, grey, .40f, .85f, .115f, false));
        add(new Control("r3", BUTTON, "R3", "", RTHUMB, 0, grey, .60f, .85f, .115f, false));

        // The launcher cannot tell which guest screen is active. Start with a small,
        // fixed navigation set; one tap switches to the user's editable driving layout.
        navigation.add(new Control("dpad", DPAD, "", "", 0, 0, grey, .107f, .735f, .305f, true));
        navigation.add(new Control("a", BUTTON, "A", "ВЫБОР", A, 0, 0xFF76E4A0, .93f, .78f, .177f, true));
        navigation.add(new Control("b", BUTTON, "B", "НАЗАД", B, 0, 0xFFFF7177, .816f, .78f, .165f, true));
        navigation.add(new Control("x", BUTTON, "X", "", X, 0, 0xFF73C8FF, .816f, .58f, .135f, true));
        navigation.add(new Control("y", BUTTON, "Y", "", Y, 0, 0xFFFFD35E, .93f, .58f, .135f, true));
        navigation.add(new Control("start", BUTTON, "START", "", START, 0, grey, .923f, .376f, .171f, true));
        navigation.add(new Control("back", BUTTON, "BACK", "", BACK, 0, grey, .816f, .376f, .13f, true));
        navigation.add(new Control("mode", MODE, "ГОНКА", "", 0, 0, 0xFF63DFEB, .107f, .395f, .174f, true));
        add(new Control("mode", MODE, "МЕНЮ", "", 0, 0, 0xFF63DFEB, .50f, .095f, .154f, true));
    }

    boolean isRacing() { return controls == racing; }

    private void switchMode() {
        releaseAll();
        controls = isRacing() ? navigation : racing;
        invalidate();
    }
    private void add(Control c) {
        racing.add(c);
    }

    private void load() {
        opacity = prefs.getFloat("opacity", opacity);
        haptics = prefs.getBoolean("haptics", haptics);
        tiltSteering = prefs.getBoolean("tilt", tiltSteering);
        tiltSensitivity = prefs.getFloat("tilt_sensitivity", tiltSensitivity);
        hideWithGamepad = prefs.getBoolean("hide_with_gamepad", hideWithGamepad);
        stretch = prefs.getBoolean("stretch", stretch);
        // The previous generic Xbox layout is left intact for downgrades.
        String json = prefs.getString("f1_layout", null);
        if (json == null) {
            return;
        }
        try {
            JSONObject all = new JSONObject(json);
            for (Control c : racing) {
                JSONObject o = all.optJSONObject(c.id);
                if (o != null && c.type != MODE) {
                    c.x = clamp((float) o.optDouble("x", c.defX), 0f, 1f);
                    c.y = clamp((float) o.optDouble("y", c.defY), 0f, 1f);
                    c.size = clamp((float) o.optDouble("s", c.defSize), .06f, .8f);
                    c.visible = c.type == MENU || o.optBoolean("v", c.defVisible);
                }
            }
        } catch (JSONException ignored) {
            // A damaged layout: keep the defaults.
        }
    }

    void save() {
        JSONObject all = new JSONObject();
        try {
            for (Control c : racing) {
                JSONObject o = new JSONObject();
                o.put("x", c.x).put("y", c.y).put("s", c.size).put("v", c.visible);
                all.put(c.id, o);
            }
        } catch (JSONException ignored) {
            return;
        }
        prefs.edit()
                .putString("f1_layout", all.toString())
                .putFloat("opacity", opacity)
                .putBoolean("haptics", haptics)
                .putBoolean("tilt", tiltSteering)
                .putFloat("tilt_sensitivity", tiltSensitivity)
                .putBoolean("hide_with_gamepad", hideWithGamepad)
                .putBoolean("stretch", stretch)
                .apply();
    }

    void resetLayout() {
        for (Control c : racing) {
            c.reset();
        }
        selected = null;
        invalidate();
    }

    // ---- Editor ------------------------------------------------------------------------------------------

    boolean isEditing() {
        return editing;
    }

    void setEditing(boolean on) {
        if (editing == on) {
            return;
        }
        if (on && !isRacing()) switchMode();
        editing = on;
        selected = null;
        releaseAll();
        if (!on) {
            save();
        }
        if (host != null) {
            host.onEditModeChanged(on);
        }
        invalidate();
    }

    /** The control the editor toolbar acts on, or null. */
    Control selected() {
        return selected;
    }

    void resizeSelected(float factor) {
        if (selected != null) {
            selected.size = clamp(selected.size * factor, .06f, .8f);
            invalidate();
        }
    }

    void toggleSelectedVisible() {
        if (selected != null && selected.type != MENU && selected.type != MODE) {
            selected.visible = !selected.visible;
            invalidate();
        }
    }

    // ---- Gamepad and sensors -----------------------------------------------------------------------------

    /** A physical gamepad was used or connected: the touch pad gets out of the way. */
    void onGamepadActive() {
        if (hideWithGamepad && !hiddenByGamepad && !editing) {
            hiddenByGamepad = true;
            releaseAll();
            invalidate();
        }
    }

    /** The last physical gamepad went away. */
    void onGamepadGone() {
        if (hiddenByGamepad) {
            hiddenByGamepad = false;
            invalidate();
        }
    }

    /** Background activity and modal windows must never leave the virtual pad held. */
    void setInputPaused(boolean paused) {
        if (inputPaused == paused) return;
        inputPaused = paused;
        releaseAll();
    }

    /** Tilt from the gravity sensor, -1 (left) to 1 (right), already corrected for the screen rotation. */
    void setTilt(float value) {
        if (inputPaused || !Float.isFinite(value)) return;
        tilt = value;
        if (isRacing() && tiltSteering && !editing && !hiddenByGamepad) {
            send();
        }
    }

    // ---- Input -------------------------------------------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (inputPaused) return true;
        if (editing) {
            return editTouch(event);
        }
        if (hiddenByGamepad) {
            // A touch brings the pad back.
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                hiddenByGamepad = false;
                invalidate();
            }
            return true;
        }
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            releaseAll();
            return true;
        }
        final int liftedIndex = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                ? event.getActionIndex() : -1;
        if (action == MotionEvent.ACTION_DOWN) {
            // Recover from a previously abandoned gesture before accepting a new one.
            held.clear();
            command = null;
            for (Control c : controls) {
                c.pointer = -1;
                c.knobX = c.knobY = 0f;
            }
        }
        final int buttonsBefore = buttonState();
        final boolean pedalBefore = isPedalPressed();

        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            int index = event.getActionIndex();
            int id = event.getPointerId(index);
            float x = event.getX(index), y = event.getY(index);
            Control c = hitAny(x, y);
            command = null;
            if (c != null && (c.type == MENU || c.type == MODE) && event.getPointerCount() == 1) {
                command = c;
                commandPointer = id;
            } else if (c != null && c.type == STICK && c.pointer < 0) {
                c.pointer = id;
                c.originX = x;
                c.originY = y;
            } else if (c != null && c.type != STICK && c.type != MENU && c.type != MODE) {
                held.put(id, c);
            }
        }

        // Recompute values by pointer identity, not event array index. A finger
        // still holding the accelerator never activates a gear/DRS while sliding.
        // Only the two pedals can hand off to each other without a fresh press.
        for (Control c : controls) {
            c.pressed = false;
            c.dpad = 0;
            if (c.type != STICK || c.pointer < 0) continue;
            int index = event.findPointerIndex(c.pointer);
            if (index < 0 || index == liftedIndex) {
                c.pointer = -1;
                c.knobX = c.knobY = 0f;
                continue;
            }
            float radius = Math.max(1f, radius(c));
            c.knobX = clamp((event.getX(index) - c.originX) / radius, -1f, 1f);
            c.knobY = clamp((event.getY(index) - c.originY) / radius, -1f, 1f);
            float length = (float) Math.hypot(c.knobX, c.knobY);
            if (length > 1f) {
                c.knobX /= length;
                c.knobY /= length;
            }
        }
        if (liftedIndex >= 0) held.remove(event.getPointerId(liftedIndex));
        for (int i = 0; i < event.getPointerCount(); i++) {
            if (i == liftedIndex) continue;
            Control c = held.get(event.getPointerId(i));
            if (c == null) continue;
            float x = event.getX(i), y = event.getY(i);
            if (c.type == PEDAL) {
                Control target = hitAny(x, y);
                if (target != null && target.type == PEDAL) target.pressed = true;
            } else if (contains(c, x, y, 1.15f)) {
                if (c.type == DPAD) c.dpad |= dpadBits(c, x, y);
                else c.pressed = true;
            }
        }
        if (liftedIndex >= 0 && command != null && commandPointer == event.getPointerId(liftedIndex)) {
            Control actionKey = command;
            command = null;
            if (hitAny(event.getX(liftedIndex), event.getY(liftedIndex)) == actionKey) {
                if (actionKey.type == MODE) switchMode();
                else setEditing(true);
                return true;
            }
        }
        final int buttonsAfter = buttonState();
        if (haptics && ((buttonsAfter & ~buttonsBefore) != 0 || isPedalPressed() && !pedalBefore)) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }
        send();
        return true;
    }

    private boolean editTouch(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            selected = hitAny(event.getX(), event.getY(), true);
            if (selected != null && selected.type == MODE) selected = null;
            if (selected != null) {
                dragDX = selected.x * getWidth() - event.getX();
                dragDY = selected.y * getHeight() - event.getY();
            }
            invalidate();
        } else if (action == MotionEvent.ACTION_POINTER_DOWN && selected != null && event.getPointerCount() == 2) {
            pinchStart = spacing(event);
            sizeAtPinch = selected.size;
        } else if (action == MotionEvent.ACTION_MOVE && selected != null) {
            if (event.getPointerCount() >= 2 && pinchStart > 0f) {
                selected.size = clamp(sizeAtPinch * spacing(event) / pinchStart, .06f, .8f);
            } else if (event.getPointerCount() == 1) {
                selected.x = clamp((event.getX() + dragDX) / getWidth(), 0f, 1f);
                selected.y = clamp((event.getY() + dragDY) / getHeight(), 0f, 1f);
            }
            invalidate();
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            pinchStart = 0f;
            if (selected != null) {
                // The finger left on screen keeps dragging from where it is now.
                int keep = event.getActionIndex() == 0 ? 1 : 0;
                dragDX = selected.x * getWidth() - event.getX(keep);
                dragDY = selected.y * getHeight() - event.getY(keep);
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            pinchStart = 0f;
        }
        return true;
    }

    private static float spacing(MotionEvent e) {
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    private boolean isPedalPressed() {
        for (Control c : controls) {
            if (c.type == PEDAL && c.pressed) return true;
        }
        return false;
    }

    private float unit() { return Math.min(getHeight(), getWidth() / 1.72f); }

    private float cx(Control c) {
        float margin = (c.type == PEDAL ? pedalWidth(c) * .5f : radius(c)) + 2;
        return clamp(c.x * getWidth(), margin, getWidth() - margin);
    }

    private float cy(Control c) {
        float margin = radius(c) + 2;
        return clamp(c.y * getHeight(), margin, getHeight() - margin);
    }

    private int dpadBits(Control c, float px, float py) {
        float dx = px - cx(c), dy = py - cy(c);
        if (Math.hypot(dx, dy) < radius(c) * .2f) {
            return 0;
        }
        double angle = Math.toDegrees(Math.atan2(-dy, dx));  // 0 = right, 90 = up
        if (angle < 0) {
            angle += 360;
        }
        int bits = 0;
        // 67.5-degree sectors per direction: diagonals press two.
        if (angle < 67.5 || angle > 292.5) bits |= DPAD_RIGHT;
        if (angle > 22.5 && angle < 157.5) bits |= DPAD_UP;
        if (angle > 112.5 && angle < 247.5) bits |= DPAD_LEFT;
        if (angle > 202.5 && angle < 337.5) bits |= DPAD_DOWN;
        return bits;
    }

    private Control hitAny(float px, float py) {
        return hitAny(px, py, false);
    }

    /** The control under a point; the nearest one when several overlap. In the editor, hidden ones too. */
    private Control hitAny(float px, float py, boolean includeHidden) {
        Control best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Control c : controls) {
            if ((!c.visible && !includeHidden) || !contains(c, px, py, c.type == STICK ? 1.15f : 1.08f)) {
                continue;
            }
            double d = Math.hypot(px - cx(c), py - cy(c)) / radius(c);
            if (d < bestDistance) {
                bestDistance = d;
                best = c;
            }
        }
        return best;
    }

    private boolean contains(Control c, float px, float py, float slack) {
        float cx = cx(c), cy = cy(c);
        if (c.type == PEDAL) {
            float halfW = pedalWidth(c) * .5f * slack, halfH = c.size * unit() * .5f * slack;
            return Math.abs(px - cx) <= halfW && Math.abs(py - cy) <= halfH;
        }
        if (c.type == MENU || c.type == MODE || c.type == BUTTON) {
            return Math.abs(px - cx) <= radius(c) * slack && Math.abs(py - cy) <= radius(c) * slack;
        }
        return Math.hypot(px - cx, py - cy) <= radius(c) * slack;
    }

    private float radius(Control c) {
        return c.size * unit() * .5f;
    }

    private float pedalWidth(Control c) {
        return c.size * unit() * .55f;
    }

    void releaseAll() {
        command = null;
        held.clear();
        tilt = 0f;
        for (Control c : controls) {
            c.pressed = false;
            c.dpad = 0;
            c.pointer = -1;
            c.knobX = c.knobY = 0f;
        }
        send();
        invalidate();
    }

    private int buttonState() {
        int buttons = 0;
        for (Control c : controls) {
            if (c.type == BUTTON && c.pressed) {
                buttons |= c.mask;
            } else if (c.type == DPAD) {
                buttons |= c.dpad;
            }
        }
        return buttons;
    }

    /** Sends the pad to the game if it changed, and redraws. */
    private void send() {
        boolean active = !inputPaused && !editing && !hiddenByGamepad;
        int buttons = active ? buttonState() : 0;
        int lx = 0, ly = 0, rx = 0, ry = 0, lt = 0, rt = 0;
        boolean steeringHeld = false;
        if (active) {
            for (Control c : controls) {
                if (c.type == STICK && c.id.equals("ls")) {
                    steeringHeld = c.pointer >= 0;
                    lx = axis(c.knobX);
                    ly = axis(-c.knobY);  // XInput: up is positive
                } else if (c.type == STICK) {
                    rx = axis(c.knobX);
                    ry = axis(-c.knobY);
                } else if (c.type == PEDAL && c.pressed) {
                    if (c.trigger == TRIGGER_LEFT) lt = 255;
                    else rt = 255;
                }
            }
            // Touch steering wins while held; releasing it resumes tilt steering.
            if (isRacing() && tiltSteering && !steeringHeld) {
                lx = axis(clamp(tilt * tiltSensitivity, -1f, 1f));
            }
        }
        if (buttons == lastButtons && lx == lastLX && ly == lastLY && rx == lastRX && ry == lastRY &&
                lt == lastLT && rt == lastRT) {
            return;
        }
        lastButtons = buttons;
        lastLX = lx;
        lastLY = ly;
        lastRX = rx;
        lastRY = ry;
        lastLT = lt;
        lastRT = rt;
        nativeSetTouchState(buttons, lx, ly, rx, ry, lt, rt);
        invalidate();
    }

    private static int axis(float v) {
        return Math.round(clamp(v, -1f, 1f) * 32767f);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    // ---- Drawing -----------------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (hiddenByGamepad && !editing) {
            return;
        }
        if (editing) {
            canvas.drawColor(0x66000000);
        }
        for (Control c : controls) {
            if (!c.visible && !editing) {
                continue;
            }
            float alpha = c.visible ? (editing ? 1f : opacity) : .35f;
            drawControl(canvas, c, alpha);
            if (editing) {
                float cx = cx(c), cy = cy(c);
                dashed.setStrokeWidth(3f);
                dashed.setColor(c == selected ? 0xFFFFC107 : 0x88FFFFFF);
                if (c.type == PEDAL) {
                    float hw = pedalWidth(c) * .5f + 8f, hh = c.size * unit() * .5f + 8f;
                    canvas.drawRect(cx - hw, cy - hh, cx + hw, cy + hh, dashed);
                } else {
                    canvas.drawCircle(cx, cy, radius(c) + 8f, dashed);
                }
                if (!c.visible) {
                    text.setColor(0xFFFFFFFF);
                    text.setTextSize(Math.max(22f, radius(c) * .28f));
                    canvas.drawText("СКРЫТО", cx, cy + radius(c) + text.getTextSize() + 6f, text);
                }
            }
        }
    }

    private void drawControl(Canvas canvas, Control c, float alpha) {
        final float cx = cx(c), cy = cy(c), r = radius(c);
        final int a = Math.round(alpha * 255f);
        switch (c.type) {
            case STICK: {
                boolean held = c.pointer >= 0;
                float bx = cx, by = cy;
                boolean tiltMode = c.id.equals("ls") && tiltSteering && !editing && !held;
                fill.setColor(withAlpha(0xFF101820, a * 110 / 255));
                canvas.drawCircle(bx, by, r, fill);
                stroke.setStrokeWidth(Math.max(2f, r * .03f));
                stroke.setColor(withAlpha(0xFFEAF2FA, a * 160 / 255));
                canvas.drawCircle(bx, by, r, stroke);
                // Fixed rim: steering follows the thumb without chasing it over the minimap.
                stroke.setColor(withAlpha(held || tiltMode ? 0xFF85F6FF : 0xFFE2F2F9, a));
                canvas.drawLine(bx, by - r, bx, by - r * .80f, stroke);
                canvas.drawLine(bx - r * .96f, by, bx - r * .46f, by, stroke);
                canvas.drawLine(bx + r * .46f, by, bx + r * .96f, by, stroke);
                float knobR = r * .42f;
                float kx = bx + (tiltMode ? clamp(tilt * tiltSensitivity, -1f, 1f) : c.knobX) * (r - knobR);
                float ky = by + (tiltMode ? 0f : c.knobY) * (r - knobR);
                fill.setColor(withAlpha(held ? 0xFF008AA2 : 0xFF3A4654, a * 220 / 255));
                canvas.drawCircle(kx, ky, knobR, fill);
                canvas.drawCircle(kx, ky, knobR, stroke);
                label(canvas, tiltMode ? "НАКЛОН" : c.hint, kx, ky + r * .055f, tiltMode ? r * .17f : r * .23f, a);
                break;
            }
            case DPAD: {
                float arm = r * .36f;
                fill.setColor(withAlpha(0xFF101820, a * 110 / 255));
                canvas.drawCircle(cx, cy, r, fill);
                stroke.setStrokeWidth(Math.max(2f, r * .03f));
                stroke.setColor(withAlpha(0xFFEAF2FA, a * 160 / 255));
                canvas.drawCircle(cx, cy, r, stroke);
                drawArrow(canvas, cx, cy - r * .6f, arm, 0, (c.dpad & DPAD_UP) != 0, a);
                drawArrow(canvas, cx, cy + r * .6f, arm, 180, (c.dpad & DPAD_DOWN) != 0, a);
                drawArrow(canvas, cx - r * .6f, cy, arm, 270, (c.dpad & DPAD_LEFT) != 0, a);
                drawArrow(canvas, cx + r * .6f, cy, arm, 90, (c.dpad & DPAD_RIGHT) != 0, a);
                break;
            }
            case PEDAL: {
                float hw = pedalWidth(c) * .5f, hh = c.size * unit() * .5f;
                rect.set(cx - hw, cy - hh, cx + hw, cy + hh);
                float corner = hw * .15f;
                fill.setColor(withAlpha(c.pressed ? c.color : 0xFF0C1A24, a * 225 / 255));
                canvas.drawRoundRect(rect, corner, corner, fill);
                stroke.setStrokeWidth(Math.max(2f, hw * .05f));
                stroke.setColor(withAlpha(c.pressed ? 0xFFFFFFFF : c.color, a));
                canvas.drawRoundRect(rect, corner, corner, stroke);
                // Grip lines, like a pedal.
                stroke.setStrokeWidth(Math.max(2f, hw * .04f));
                for (int i = 0; i <= 2; i++) {
                    float ly = cy + i * hh * .16f + hh * .25f;
                    canvas.drawLine(cx - hw * .55f, ly, cx + hw * .55f, ly, stroke);
                }
                label(canvas, c.label, cx, cy - hh * .45f, hw * .38f, a);
                label(canvas, c.hint, cx, cy - hh * .45f + hw * .42f, hw * .30f, a);
                break;
            }
            default: {
                boolean commandKey = c.type == MENU || c.type == MODE;
                float h = r * (commandKey ? .68f : .86f);
                rect.set(cx - r, cy - h, cx + r, cy + h);
                fill.setColor(withAlpha(c.pressed ? 0xFF00849B : c.type == MODE ? 0xFF00586A : 0xFF0F1D29, a * 225 / 255));
                canvas.drawRoundRect(rect, .22f * r, .22f * r, fill);
                stroke.setStrokeWidth(Math.max(1.5f, .065f * r));
                stroke.setColor(withAlpha(c.pressed ? 0xFFFFFFFF : c.color, a));
                canvas.drawRoundRect(rect, .22f * r, .22f * r, stroke);
                // Prioritise the meaning on track; keep the Xbox glyphs for
                // the default binding and for matching prompts in the guest UI.
                boolean raceAction = isRacing() && !c.hint.isEmpty();
                String primary = raceAction ? c.hint : c.label;
                String secondary = raceAction ? c.label : c.hint;
                float main = r * (primary.length() == 1 ? .79f : primary.length() == 2 ? .59f :
                        primary.length() > 5 ? .40f : .52f);
                if (secondary.isEmpty()) {
                    label(canvas, primary, cx, cy + main * .35f, main, a);
                } else {
                    label(canvas, primary, cx, cy, main, a);
                    label(canvas, secondary, cx, cy + r * .55f, r * .36f, a);
                }
                break;
            }
        }
    }

    private void drawArrow(Canvas canvas, float x, float y, float size, float rotation, boolean on, int a) {
        canvas.save();
        canvas.rotate(rotation, x, y);
        fill.setColor(withAlpha(on ? 0xFF008AA2 : 0xFFEAF2FA, a * (on ? 240 : 170) / 255));
        android.graphics.Path p = arrow;
        p.rewind();
        p.moveTo(x, y - size * .5f);
        p.lineTo(x + size * .5f, y + size * .35f);
        p.lineTo(x - size * .5f, y + size * .35f);
        p.close();
        canvas.drawPath(p, fill);
        canvas.restore();
    }

    private void label(Canvas canvas, String s, float x, float baseline, float size, int a) {
        if (s == null || s.isEmpty()) {
            return;
        }
        text.setTextSize(size);
        text.setColor(withAlpha(0xFFFFFFFF, a));
        text.setShadowLayer(size * .15f, 0f, size * .05f, withAlpha(0xFF000000, a));
        canvas.drawText(s, x, baseline, text);
        text.clearShadowLayer();
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }
}
