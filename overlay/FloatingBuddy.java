package com.wavelord.lexicalwarrior;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Process;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

public class FloatingBuddy {
    public interface ServiceHost {
        void onExitOverlay();
    }

    private static final String PREFS = "lexicalwarrior_overlay_prefs";
    private static final String KEY_X = "buddy_x";
    private static final String KEY_Y = "buddy_y";
    private static final int DRAG_THRESHOLD_PX = 12;
    private static final long JUST_DRAGGED_COOLDOWN_MS = 250L;

    private final Context ctx;
    private final ServiceHost host;
    private final WindowManager wm;
    private final SharedPreferences prefs;

    private ImageView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private LinearLayout menuView;

    private long lastDragEndMs = 0L;

    public FloatingBuddy(Context ctx, ServiceHost host) {
        this.ctx = ctx.getApplicationContext();
        this.host = host;
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = this.ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private DisplayMetrics screen() {
        return ctx.getResources().getDisplayMetrics();
    }

    public void show() {
        if (bubbleView != null) return;

        bubbleView = new ImageView(ctx);
        bubbleView.setImageResource(R.mipmap.ic_launcher);
        bubbleView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bubbleView.setClipToOutline(true);
        bubbleView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        bubbleView.setElevation(dp(8));

        int size = dp(60);
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        bubbleParams = new WindowManager.LayoutParams(
                size,
                size,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = prefs.getInt(KEY_X, dp(16));
        bubbleParams.y = prefs.getInt(KEY_Y, dp(220));
        clampPosition();

        bubbleView.setOnTouchListener(new View.OnTouchListener() {
            float startRawX, startRawY;
            int startX, startY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startX = bubbleParams.x;
                        startY = bubbleParams.y;
                        moved = false;
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - startRawX);
                        int dy = Math.round(event.getRawY() - startRawY);
                        if (Math.abs(dx) > DRAG_THRESHOLD_PX || Math.abs(dy) > DRAG_THRESHOLD_PX) {
                            moved = true;
                        }
                        if (moved) {
                            bubbleParams.x = startX + dx;
                            bubbleParams.y = startY + dy;
                            clampPosition();
                            if (bubbleView != null) {
                                wm.updateViewLayout(bubbleView, bubbleParams);
                            }
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                        long now = System.currentTimeMillis();
                        if (!moved && now - lastDragEndMs >= JUST_DRAGGED_COOLDOWN_MS) {
                            toggleMenu();
                        } else if (moved) {
                            lastDragEndMs = now;
                            int screenW = screen().widthPixels;
                            int maxX = Math.max(dp(8), screenW - dp(60) - dp(8));
                            int center = bubbleParams.x + dp(30);
                            bubbleParams.x = center < screenW / 2 ? dp(8) : maxX;
                            clampPosition();
                            savePosition();
                            if (bubbleView != null) {
                                wm.updateViewLayout(bubbleView, bubbleParams);
                            }
                        }
                        return true;
                }
                return false;
            }
        });

        wm.addView(bubbleView, bubbleParams);
    }

    private void clampPosition() {
        DisplayMetrics dm = screen();
        int maxX = Math.max(dp(8), dm.widthPixels - dp(60) - dp(8));
        int maxY = Math.max(dp(24), dm.heightPixels - dp(60) - dp(24));
        bubbleParams.x = Math.max(dp(8), Math.min(maxX, bubbleParams.x));
        bubbleParams.y = Math.max(dp(24), Math.min(maxY, bubbleParams.y));
    }

    private void savePosition() {
        prefs.edit().putInt(KEY_X, bubbleParams.x).putInt(KEY_Y, bubbleParams.y).apply();
    }

    private void toggleMenu() {
        if (menuView != null) {
            hideMenu();
        } else {
            showMenu();
        }
    }

    private GradientDrawable cardBg(int color, int radiusDp, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private void showMenu() {
        hideMenu();
        DisplayMetrics dm = screen();
        int width = Math.min(Math.max(dp(260), dm.widthPixels - dp(24)), dp(560));
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(84);

        menuView = new LinearLayout(ctx);
        menuView.setOrientation(LinearLayout.VERTICAL);
        menuView.setPadding(28, 28, 28, 28);
        menuView.setBackground(cardBg(Color.parseColor("#1C1C22"), 18, Color.parseColor("#33333C")));
        menuView.setElevation(dp(14));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(ctx);
        title.setText("Lexical Warrior Buddy");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleLp);

        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextColor(Color.WHITE);
        close.setTextSize(20);
        close.setPadding(dp(10), dp(4), dp(6), dp(4));
        close.setOnClickListener(v -> hideMenu());
        header.addView(close);
        menuView.addView(header);

        menuView.addView(makeMenuBtn("1. Return to App", v -> returnToApp()));
        menuView.addView(makeMenuBtn("2. Exit App", v -> exitApp()));

        menuView.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                hideMenu();
                return true;
            }
            return false;
        });

        wm.addView(menuView, lp);
    }

    private TextView makeMenuBtn(String text, View.OnClickListener listener) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(18);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        tv.setBackgroundColor(Color.TRANSPARENT);
        tv.setPadding(dp(8), 28, dp(8), 28);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(listener);
        return tv;
    }

    private void returnToApp() {
        hide();
        if (host != null) host.onExitOverlay();
        Intent i = new Intent(ctx, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        ctx.startActivity(i);
    }

    private void exitApp() {
        hide();
        if (host != null) host.onExitOverlay();
        MainActivity.finishIfRunning();
        Process.killProcess(Process.myPid());
    }

    private void hideMenu() {
        if (menuView != null) {
            try { wm.removeView(menuView); } catch (Exception ignored) {}
            menuView = null;
        }
    }

    public void hide() {
        hideMenu();
        if (bubbleView != null) {
            try { wm.removeView(bubbleView); } catch (Exception ignored) {}
            bubbleView = null;
        }
    }
}
