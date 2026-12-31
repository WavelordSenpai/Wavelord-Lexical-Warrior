package com.wavelord.lexicalwarrior;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class FloatingBuddy {
    public interface ServiceHost {
        void onExitOverlay();
    }

    private static final String PREFS = "lexicalwarrior_overlay_prefs";
    private static final String KEY_X = "buddy_x";
    private static final String KEY_Y = "buddy_y";
    private static final String GROQ_CHAT_URL = "https://wavelord-lexical-warrior.netlify.app/.netlify/functions/groq-chat";
    private static final int DRAG_THRESHOLD_PX = 12;
    private static final long JUST_DRAGGED_COOLDOWN_MS = 250L;
    private static final int BUBBLE_ACCENT = Color.parseColor("#6B3FA0");

    private final Context ctx;
    private final ServiceHost host;
    private final WindowManager wm;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;

    private ImageView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private LinearLayout menuView;
    private LinearLayout chatView;
    private LinearLayout chatMessages;
    private ScrollView chatScroll;
    private SpeechRecognizer speechRecognizer;

    private final List<JSONObject> history = new ArrayList<>();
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
        if (chatView != null) {
            hideChat();
            return;
        }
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
        menuView.addView(makeMenuBtn("2. Talk to AI", v -> {
            hideMenu();
            showChat();
        }));
        menuView.addView(makeMenuBtn("3. Exit App", v -> exitApp()));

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

    private void showChat() {
        hideChat();
        DisplayMetrics dm = screen();
        int width = Math.min(Math.max(dp(280), dm.widthPixels - dp(24)), dp(560));
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(84);
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;

        chatView = new LinearLayout(ctx);
        chatView.setOrientation(LinearLayout.VERTICAL);
        chatView.setPadding(24, 24, 24, 24);
        chatView.setBackground(cardBg(Color.parseColor("#1C1C22"), 18, Color.parseColor("#33333C")));
        chatView.setElevation(dp(14));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(ctx);
        back.setText("←");
        back.setTextColor(Color.WHITE);
        back.setTextSize(20);
        back.setPadding(dp(4), dp(4), dp(10), dp(4));
        back.setOnClickListener(v -> {
            hideChat();
            showMenu();
        });
        header.addView(back);

        TextView title = new TextView(ctx);
        title.setText("Lexical Warrior Buddy - Talk to AI");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextColor(Color.WHITE);
        close.setTextSize(20);
        close.setPadding(dp(10), dp(4), dp(4), dp(4));
        close.setOnClickListener(v -> hideChat());
        header.addView(close);
        chatView.addView(header);

        chatScroll = new ScrollView(ctx);
        int maxScrollH = Math.max(dp(180), Math.round(dm.heightPixels * 0.48f));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxScrollH
        );
        scrollLp.topMargin = dp(10);
        scrollLp.bottomMargin = dp(10);

        chatMessages = new LinearLayout(ctx);
        chatMessages.setOrientation(LinearLayout.VERTICAL);
        chatScroll.addView(chatMessages);
        chatView.addView(chatScroll, scrollLp);

        if (history.isEmpty()) {
            addChatBubble("Yo! I'm Lexical Warrior Buddy. Ask me anything right here while your app stays collapsed!", false);
        } else {
            for (JSONObject msg : history) {
                addChatBubble(msg.optString("content", ""), "user".equals(msg.optString("role")));
            }
        }

        LinearLayout inputRow = new LinearLayout(ctx);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        EditText input = new EditText(ctx);
        input.setHint("Ask Buddy anything...");
        input.setHintTextColor(Color.parseColor("#B5B5C2"));
        input.setTextColor(Color.WHITE);
        input.setTextSize(16);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(cardBg(Color.parseColor("#2A2A33"), 12, 0));
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        inputRow.addView(input, inputLp);

        TextView micBtn = new TextView(ctx);
        micBtn.setText("Mic");
        micBtn.setTextColor(Color.WHITE);
        micBtn.setTextSize(14);
        micBtn.setTypeface(Typeface.DEFAULT_BOLD);
        micBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        micBtn.setBackground(cardBg(Color.parseColor("#2A2A33"), 12, 0));
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        micLp.leftMargin = dp(6);
        micBtn.setOnClickListener(v -> startOverlayVoice());
        inputRow.addView(micBtn, micLp);

        TextView sendBtn = new TextView(ctx);
        sendBtn.setText("Send");
        sendBtn.setTextColor(Color.WHITE);
        sendBtn.setTextSize(16);
        sendBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sendBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        sendBtn.setBackground(cardBg(BUBBLE_ACCENT, 12, 0));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        sendLp.leftMargin = dp(6);

        Runnable doSend = () -> {
            String q = input.getText().toString().trim();
            if (!q.isEmpty()) {
                input.setText("");
                sendChatQuery(q);
            }
        };

        sendBtn.setOnClickListener(v -> doSend.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                doSend.run();
                return true;
            }
            return false;
        });

        inputRow.addView(sendBtn, sendLp);
        chatView.addView(inputRow);

        chatView.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                hideChat();
                return true;
            }
            return false;
        });

        wm.addView(chatView, lp);
        input.requestFocus();
    }

    private TextView addChatBubble(String text, boolean isMe) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(16);
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setBackground(cardBg(isMe ? BUBBLE_ACCENT : Color.parseColor("#2A2A33"), 14, 0));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(6);
        lp.gravity = isMe ? Gravity.END : Gravity.START;
        tv.setLayoutParams(lp);
        if (chatMessages != null) {
            chatMessages.addView(tv);
            scrollToBottom();
        }
        return tv;
    }

    private void scrollToBottom() {
        if (chatScroll != null) {
            chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void trimHistory() {
        while (history.size() > 12) {
            history.remove(0);
        }
    }

    private void sendChatQuery(String query) {
        addChatBubble(query, true);
        try {
            JSONObject userMsg = new JSONObject();
            userMsg.put("role", "user");
            userMsg.put("content", query);
            history.add(userMsg);
            trimHistory();
        } catch (Exception ignored) {
        }

        TextView thinkingView = addChatBubble("Thinking...", false);

        new Thread(() -> {
            String finalReply;
            HttpURLConnection conn = null;
            try {
                URL url = new URL(GROQ_CHAT_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");

                JSONObject payload = new JSONObject();
                payload.put("message", query);
                payload.put("mode", "general");
                JSONArray msgs = new JSONArray();
                for (JSONObject m : history) msgs.put(m);
                payload.put("messages", msgs);

                byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }

                int code = conn.getResponseCode();
                BufferedReader br = new BufferedReader(new InputStreamReader(
                        code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(),
                        StandardCharsets.UTF_8
                ));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                String body = sb.toString();
                if (code >= 200 && code < 300) {
                    JSONObject res = new JSONObject(body);
                    String reply = res.optString("reply",
                            res.optString("answer", res.optString("text", "")));
                    finalReply = reply != null && !reply.trim().isEmpty()
                            ? reply.trim()
                            : "No reply right now - try again!";
                } else {
                    finalReply = "AI error: " + body;
                }
            } catch (Exception e) {
                finalReply = "Could not reach AI right now - check internet and try again.";
            } finally {
                if (conn != null) conn.disconnect();
            }

            String replyText = finalReply;
            mainHandler.post(() -> {
                thinkingView.setText(replyText);
                try {
                    JSONObject assistantMsg = new JSONObject();
                    assistantMsg.put("role", "assistant");
                    assistantMsg.put("content", replyText);
                    history.add(assistantMsg);
                    trimHistory();
                } catch (Exception ignored) {
                }
                scrollToBottom();
            });
        }).start();
    }

    private void startOverlayVoice() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(ctx, "Voice permission off - type instead or open App to allow mic", Toast.LENGTH_LONG).show();
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            Toast.makeText(ctx, "Voice not supported - type instead", Toast.LENGTH_SHORT).show();
            return;
        }
        stopVoice();
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(ctx);
        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override
            public void onError(int error) {
                Toast.makeText(ctx, "Voice not supported - type instead", Toast.LENGTH_SHORT).show();
            }
            @Override
            public void onResults(Bundle results) {
                ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty()) {
                    sendChatQuery(list.get(0));
                }
            }
            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
        });
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        speechRecognizer.startListening(intent);
    }

    private void stopVoice() {
        if (speechRecognizer != null) {
            try {
                speechRecognizer.destroy();
            } catch (Exception ignored) {
            }
            speechRecognizer = null;
        }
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

    private void hideChat() {
        stopVoice();
        if (chatView != null) {
            try { wm.removeView(chatView); } catch (Exception ignored) {}
            chatView = null;
            chatMessages = null;
            chatScroll = null;
        }
    }

    public void hide() {
        hideMenu();
        hideChat();
        if (bubbleView != null) {
            try { wm.removeView(bubbleView); } catch (Exception ignored) {}
            bubbleView = null;
        }
    }
}
