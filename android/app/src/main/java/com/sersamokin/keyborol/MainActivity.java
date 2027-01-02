package com.sersamokin.keyborol;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_IMPORT = 100;
    private static final int REQ_ENABLE = 101;
    private static final int REQ_PERMS = 102;
    private static final int SCROLL_STEP = 10;
    private static final int LONG_MIN = 64;
    private static final String[] LONG_SLOTS = {"MB430", "MA255", "BL400"};

    private static final String[] BLE_31 = {
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
    };
    private static final String[] BLE_OLD = {
            Manifest.permission.ACCESS_FINE_LOCATION
    };

    private LinearLayout pinView;
    private LinearLayout mainView;
    private LinearLayout svcView;
    private EditText pinEdit;
    private EditText confirmEdit;
    private EditText searchEdit;
    private Button pinButton;
    private TextView pinStatus;
    private TextView mainStatus;
    private TextView svcStatus;
    private TextView svcStats;
    private TextView svcLog;
    private final List<String> log = new ArrayList<>();
    private ListView listView;
    private EntryAdapter adapter;
    private LinearLayout longView;
    private TextView longStatus;
    private final TextView[] slotViews = new TextView[3];
    private String pendingSlot;
    private final List<TextView> indicators = new ArrayList<>();
    private long lastAutoConnect;
    private LinearLayout progressOverlay;
    private ProgressBar progressBar;
    private TextView progressText;
    private Runnable progressTask;
    private long progressStart;
    private long progressEstimate;
    private boolean sending;
    private ViewGroup rootView;
    private int bgColor = 0xFFFFFFFF;
    private int btnColor = 0xFF3F72D8;
    private int textOnBg = 0xFF000000;
    private static final int[][] COLOR_PRESETS = {
            {0xFF000000, 0xFF43A047},
            {0xFFFFFFFF, 0xFF3F72D8},
            {0xFFF0F0F0, 0xFF2E7D32},
            {0xFF1E1E1E, 0xFFE08000},
            {0xFF000000, 0xFF6A6A6A},
            {0xFFE8F0FF, 0xFF7B1FA2},
    };
    private static final String[] COLOR_NAMES = {
            "Чёрный фон, зелёные кнопки",
            "Белый фон, синие кнопки",
            "Светло-серый фон, зелёные кнопки",
            "Тёмный фон, оранжевые кнопки",
            "Чёрный фон, серые кнопки",
            "Голубой фон, фиолетовые кнопки",
    };

    private final List<Entry> entries = new ArrayList<>();
    private final List<Entry> filtered = new ArrayList<>();
    private Entry selected;
    private Entry pendingEntry;
    private Entry lastEntry;
    private String currentPin;
    private String keyHex;
    private String pendingKey;
    private long insertedCount;
    private int pendingAction;
    private BleManager ble;
    private boolean externalActivity;
    private final Handler handler = new Handler();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(buildUi());
        applyColors();
        ble = new BleManager(this, new BleManager.Listener() {
            @Override
            public void onStatus(String text) {
                runOnUiThread(() -> {
                    mainStatus.setText(text);
                    addLog("BLE: " + text);
                    updateIndicator();
                    if (svcView != null && svcView.getVisibility() == View.VISIBLE) {
                        updateSvc();
                        svcStatus.setText(text);
                    }
                });
            }

            @Override
            public void onAck(boolean ok, String text) {
                runOnUiThread(() -> {
                    addLog("ACK " + (ok ? "ok" : "fail") + ": " + text);
                    handleAck(ok, text);
                });
            }

            @Override
            public void onPaired(boolean ok, String text) {
                runOnUiThread(() -> {
                    addLog("PAIR " + (ok ? "ok" : "fail") + ": " + text);
                    handlePaired(ok, text);
                });
            }
        });
        setupPinMode();
    }

    // ---------- интерфейс ----------

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.addView(buildPinView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildMainView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildSvcView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildLongView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progressOverlay = new LinearLayout(this);
        progressOverlay.setOrientation(LinearLayout.VERTICAL);
        progressOverlay.setBackgroundColor(Color.argb(235, 255, 255, 255));
        progressOverlay.setPadding(dp(12), dp(8), dp(12), dp(8));

        progressText = new TextView(this);
        progressText.setTextSize(14);
        progressOverlay.addView(progressText);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressOverlay.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressOverlay.setVisibility(View.GONE);
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.gravity = Gravity.BOTTOM;
        root.addView(progressOverlay, olp);
        return root;
    }

    private void startProgress(int length) {
        long est = Math.max(1200L, length * 10L + (length / 20L) * 20L + 700L);
        progressEstimate = est;
        progressStart = System.currentTimeMillis();
        sending = true;
        progressBar.setProgress(0);
        progressText.setText("Вставка пароля (" + length + " симв.)…");
        progressOverlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(progressTask);
        progressTask = new Runnable() {
            @Override
            public void run() {
                if (!sending) {
                    return;
                }
                long el = System.currentTimeMillis() - progressStart;
                if (el > progressEstimate * 2L) {
                    sending = false;
                    progressOverlay.setVisibility(View.GONE);
                    setMsg("Нет ответа от устройства: пароль не подтверждён");
                    return;
                }
                int pct = (int) Math.min(98, el * 100 / progressEstimate);
                progressBar.setProgress(pct);
                progressText.setText(pct < 98
                        ? ("Вставка пароля: " + pct + "%")
                        : "Печать на ПК, ждём подтверждение…");
                handler.postDelayed(this, 150);
            }
        };
        handler.postDelayed(progressTask, 150);
    }

    private void finishProgress(boolean ok) {
        if (!sending) {
            return;
        }
        sending = false;
        handler.removeCallbacks(progressTask);
        progressBar.setProgress(100);
        progressText.setText(ok ? "Готово" : "Не подтверждено устройством");
        handler.postDelayed(() -> {
            if (!sending) {
                progressOverlay.setVisibility(View.GONE);
            }
        }, 900);
    }

    private void stopProgress() {
        sending = false;
        handler.removeCallbacks(progressTask);
        if (progressOverlay != null) {
            progressOverlay.setVisibility(View.GONE);
        }
    }

    private Button bigButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setMinHeight(dp(60));
        b.setPadding(dp(8), dp(12), dp(8), dp(12));
        return b;
    }

    private static double lum(int c) {
        return (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0;
    }

    private void applyColors() {
        android.content.SharedPreferences sp = getSharedPreferences("kb_ui", MODE_PRIVATE);
        bgColor = sp.getInt("bg", COLOR_PRESETS[0][0]);
        btnColor = sp.getInt("btn", COLOR_PRESETS[0][1]);
        textOnBg = lum(bgColor) > 0.55 ? 0xFF000000 : 0xFFFFFFFF;
        int textBtn = lum(btnColor) > 0.55 ? 0xFF000000 : 0xFFFFFFFF;
        if (rootView != null) {
            rootView.setBackgroundColor(bgColor);
            paintTree(rootView, textBtn);
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        updateIndicator();
    }

    private boolean darkBg() {
        return lum(bgColor) < 0.55;
    }

    private int borderColor() {
        return darkBg() ? 0xFF8A8A8A : 0xFFB0B0B0;
    }

    private int inputBgColor() {
        return darkBg() ? 0xFF2B2B2B : 0xFFFFFFFF;
    }

    private int dimColor() {
        return darkBg() ? 0xFF9E9E9E : 0xFF757575;
    }

    private void paintTree(View v, int textBtn) {
        if (v instanceof Button) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(btnColor);
            d.setCornerRadius(dp(10));
            d.setStroke(dp(2), borderColor());
            v.setBackground(d);
            ((Button) v).setTextColor(textBtn);
        } else if (v instanceof EditText) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(inputBgColor());
            d.setCornerRadius(dp(8));
            d.setStroke(dp(2), borderColor());
            v.setBackground(d);
            v.setPadding(dp(10), dp(10), dp(10), dp(10));
            ((TextView) v).setTextColor(textOnBg);
            ((TextView) v).setHintTextColor(dimColor());
        } else if (v instanceof TextView) {
            ((TextView) v).setTextColor(textOnBg);
        } else if (v instanceof LinearLayout || v instanceof FrameLayout
                || v instanceof ScrollView || v instanceof ListView) {
            v.setBackgroundColor(bgColor);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                paintTree(g.getChildAt(i), textBtn);
            }
        }
    }

    private void showColorDialog() {
        final android.content.SharedPreferences sp = getSharedPreferences("kb_ui", MODE_PRIVATE);
        int bg = sp.getInt("bg", COLOR_PRESETS[0][0]);
        int btn = sp.getInt("btn", COLOR_PRESETS[0][1]);
        int cur = 0;
        for (int i = 0; i < COLOR_PRESETS.length; i++) {
            if (COLOR_PRESETS[i][0] == bg && COLOR_PRESETS[i][1] == btn) {
                cur = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Цвета")
                .setSingleChoiceItems(COLOR_NAMES, cur, (d, which) -> {
                    sp.edit()
                            .putInt("bg", COLOR_PRESETS[which][0])
                            .putInt("btn", COLOR_PRESETS[which][1])
                            .apply();
                    applyColors();
                    d.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private TextView makeIndicator() {
        TextView v = new TextView(this);
        v.setText("●");
        v.setTextSize(20);
        v.setTextColor(Color.rgb(210, 0, 0));
        v.setContentDescription("BLE");
        indicators.add(v);
        return v;
    }

    private void updateIndicator() {
        boolean on = ble != null && ble.isConnected();
        int color = on ? Color.rgb(0, 170, 0) : Color.rgb(210, 0, 0);
        for (TextView v : indicators) {
            if (v != null) {
                v.setTextColor(color);
            }
        }
    }

    private void maybeReconnect() {
        if (keyHex == null || ble == null || ble.isConnected() || ble.isBusy()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAutoConnect < 5000) {
            return;
        }
        lastAutoConnect = now;
        startBle();
    }

    private View buildPinView() {
        pinView = new LinearLayout(this);
        pinView.setOrientation(LinearLayout.VERTICAL);
        pinView.setGravity(Gravity.CENTER_HORIZONTAL);
        pinView.setPadding(dp(24), dp(24), dp(24), dp(24));

        TextView title = new TextView(this);
        title.setText("Keyborol");
        title.setTextSize(30);
        title.setGravity(Gravity.CENTER);
        pinView.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView subtitle = new TextView(this);
        subtitle.setText("Локальное хранилище паролей • версия 1.4.7");
        subtitle.setTextSize(14);
        subtitle.setGravity(Gravity.CENTER);
        pinView.addView(subtitle, marginTop(8));

        TextView indPin = makeIndicator();
        indPin.setGravity(Gravity.CENTER);
        pinView.addView(indPin, marginTop(6));

        pinEdit = new EditText(this);
        pinEdit.setHint("PIN");
        pinEdit.setSingleLine(true);
        pinEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinEdit.setTransformationMethod(PasswordTransformationMethod.getInstance());
        pinView.addView(pinEdit, marginTop(32));

        confirmEdit = new EditText(this);
        confirmEdit.setHint("Повторите PIN");
        confirmEdit.setSingleLine(true);
        confirmEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        confirmEdit.setTransformationMethod(PasswordTransformationMethod.getInstance());
        pinView.addView(confirmEdit, marginTop(8));

        pinButton = new Button(this);
        pinButton.setText("Разблокировать");
        pinButton.setAllCaps(false);
        pinButton.setOnClickListener(v -> onPinSubmit());
        pinView.addView(pinButton, marginTop(16));

        pinStatus = new TextView(this);
        pinStatus.setTextSize(14);
        pinStatus.setGravity(Gravity.CENTER);
        pinView.addView(pinStatus, marginTop(12));
        return pinView;
    }

    private View buildMainView() {
        mainView = new LinearLayout(this);
        mainView.setOrientation(LinearLayout.VERTICAL);
        mainView.setPadding(dp(10), dp(10), dp(10), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        searchEdit = new EditText(this);
        searchEdit.setHint("Поиск");
        searchEdit.setSingleLine(true);
        searchEdit.setTextSize(16);
        top.addView(searchEdit, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        top.addView(makeIndicator());

        Button menuButton = new Button(this);
        menuButton.setText("Меню");
        menuButton.setAllCaps(false);
        menuButton.setOnClickListener(v -> showService());
        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        menuLp.leftMargin = dp(4);
        top.addView(menuButton, menuLp);

        Button importButton = new Button(this);
        importButton.setText("Импорт");
        importButton.setAllCaps(false);
        importButton.setOnClickListener(v -> pickFile());
        LinearLayout.LayoutParams importLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        importLp.leftMargin = dp(4);
        top.addView(importButton, importLp);
        mainView.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mainStatus = new TextView(this);
        mainStatus.setTextSize(14);
        mainView.addView(mainStatus);

        listView = new ListView(this);
        adapter = new EntryAdapter();
        listView.setAdapter(adapter);
        listView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        listView.setFastScrollEnabled(true);
        listView.setVerticalScrollBarEnabled(true);
        listView.setScrollingCacheEnabled(false);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < filtered.size()) {
                selected = filtered.get(position);
                listView.setItemChecked(position, true);
                mainStatus.setText("Выбрано: " + quickLabel(selected));
            }
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < filtered.size()) {
                confirmDelete(filtered.get(position));
                return true;
            }
            return false;
        });
        mainView.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button insert = bigButton("Вставить");
        insert.setOnClickListener(v -> insertSelected());
        row1.addView(insert, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainView.addView(row1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button longButton = new Button(this);
        longButton.setText("Длинные");
        longButton.setAllCaps(false);
        longButton.setOnClickListener(v -> showLongScreen());
        row2.addView(longButton, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button lockButton = new Button(this);
        lockButton.setText("Закрыть");
        lockButton.setAllCaps(false);
        lockButton.setOnClickListener(v -> lock());
        LinearLayout.LayoutParams lockLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lockLp.leftMargin = dp(6);
        row2.addView(lockButton, lockLp);
        mainView.addView(row2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                applyFilter();
            }
        });

        mainView.setVisibility(View.GONE);
        return mainView;
    }

    private View buildSvcView() {
        svcView = new LinearLayout(this);
        svcView.setOrientation(LinearLayout.VERTICAL);
        svcView.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = new TextView(this);
        title.setText("Сервисное меню");
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        svcView.addView(title);
        TextView indSvc = makeIndicator();
        indSvc.setGravity(Gravity.CENTER);
        svcView.addView(indSvc);

        svcStatus = new TextView(this);
        svcStatus.setTextSize(15);
        svcView.addView(svcStatus, marginTop(12));

        svcStats = new TextView(this);
        svcStats.setTextSize(15);
        svcView.addView(svcStats, marginTop(8));

        svcLog = new TextView(this);
        svcLog.setTextSize(11);
        svcLog.setTypeface(android.graphics.Typeface.MONOSPACE);
        svcLog.setTextColor(Color.DKGRAY);
        svcView.addView(svcLog, marginTop(8));

        Button connect = new Button(this);
        connect.setText("Подключить BLE");
        connect.setAllCaps(false);
        connect.setOnClickListener(v -> startBle());
        svcView.addView(connect, marginTop(16));

        Button pair = new Button(this);
        pair.setText("Привязать (удерживать кнопку на ESP32 3 с)");
        pair.setAllCaps(false);
        pair.setOnClickListener(v -> startPair());
        svcView.addView(pair);

        Button reset = new Button(this);
        reset.setText("Сбросить счётчик вставок");
        reset.setAllCaps(false);
        reset.setOnClickListener(v -> {
            insertedCount = 0;
            saveVault();
            updateSvc();
            mainStatus.setText("Счётчик вставок сброшен");
        });
        svcView.addView(reset);

        Button clear = new Button(this);
        clear.setText("Удалить все пароли (очистить базу)");
        clear.setAllCaps(false);
        clear.setOnClickListener(v -> confirmClearAll());
        svcView.addView(clear);

        Button colors = new Button(this);
        colors.setText("Цвета (фон и кнопки)");
        colors.setAllCaps(false);
        colors.setOnClickListener(v -> showColorDialog());
        svcView.addView(colors, marginTop(12));

        Button back = new Button(this);
        back.setText("Назад");
        back.setAllCaps(false);
        back.setOnClickListener(v -> showMainScreen());
        svcView.addView(back);

        svcView.setVisibility(View.GONE);
        return svcView;
    }

    private View buildLongView() {
        longView = new LinearLayout(this);
        longView.setOrientation(LinearLayout.VERTICAL);
        longView.setPadding(dp(10), dp(10), dp(10), dp(10));

        TextView title = new TextView(this);
        title.setText("Длинные пароли");
        title.setTextSize(20);
        title.setGravity(Gravity.CENTER);
        longView.addView(title);
        TextView indLong = makeIndicator();
        indLong.setGravity(Gravity.CENTER);
        longView.addView(indLong);

        longStatus = new TextView(this);
        longStatus.setTextSize(13);
        longView.addView(longStatus);

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(box);

        for (int i = 0; i < LONG_SLOTS.length; i++) {
            final String slot = LONG_SLOTS[i];

            TextView head = new TextView(this);
            head.setText(slot);
            head.setTextSize(18);
            head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            box.addView(head, marginTop(10));

            TextView value = new TextView(this);
            value.setTextSize(12);
            value.setTypeface(android.graphics.Typeface.MONOSPACE);
            value.setTextIsSelectable(true);
            slotViews[i] = value;
            box.addView(value, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout rowA = new LinearLayout(this);
            rowA.setOrientation(LinearLayout.HORIZONTAL);
            Button ins = bigButton("Вставить");
            ins.setOnClickListener(v -> sendEntry(findSlot(slot)));
            rowA.addView(ins, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button imp = new Button(this);
            imp.setText("Импорт из файла");
            imp.setAllCaps(false);
            imp.setOnClickListener(v -> pickFileForSlot(slot));
            LinearLayout.LayoutParams impLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            impLp.leftMargin = dp(6);
            rowA.addView(imp, impLp);
            box.addView(rowA, marginTop(6));

            LinearLayout rowB = new LinearLayout(this);
            rowB.setOrientation(LinearLayout.HORIZONTAL);
            Button edit = new Button(this);
            edit.setText("Вставить строку");
            edit.setAllCaps(false);
            edit.setOnClickListener(v -> editSlot(slot));
            rowB.addView(edit, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button del = new Button(this);
            del.setText("Удалить");
            del.setAllCaps(false);
            del.setOnClickListener(v -> confirmDeleteSlot(slot));
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            delLp.leftMargin = dp(6);
            rowB.addView(del, delLp);
            box.addView(rowB, marginTop(4));
        }

        longView.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Button back = new Button(this);
        back.setText("Назад");
        back.setAllCaps(false);
        back.setOnClickListener(v -> showMainScreen());
        longView.addView(back, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        longView.setVisibility(View.GONE);
        return longView;
    }

    private Entry findSlot(String title) {
        for (Entry e : entries) {
            if (title.equals(e.title)) {
                return e;
            }
        }
        return null;
    }

    private static boolean isSlotTitle(String title) {
        if (title == null) {
            return false;
        }
        for (String s : LONG_SLOTS) {
            if (s.equals(title)) {
                return true;
            }
        }
        return false;
    }

    private void setSlotValue(String title, String password) {
        Entry e = findSlot(title);
        if (e == null) {
            e = new Entry(title, "", password);
            entries.add(e);
        } else {
            e.password = password;
            e.used = false;
            e.useCount = 0;
            e.lastUsed = false;
        }
    }

    private void pickFileForSlot(String slot) {
        pendingSlot = slot;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        externalActivity = true;
        startActivityForResult(intent, REQ_IMPORT);
    }

    private void importForSlot(Uri uri, String slot) {
        String name = displayName(uri);
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) {
                setMsg("Не удалось открыть файл");
                return;
            }
            List<Entry> parsed;
            if (lower.endsWith(".xlsx")) {
                parsed = XlsxParser.parse(in);
            } else if (lower.endsWith(".txt") || lower.endsWith(".text") || lower.endsWith(".log")) {
                parsed = TxtParser.parse(in, name);
            } else {
                parsed = CsvParser.parse(in);
            }
            if (parsed.isEmpty()) {
                setMsg("В файле не найдено паролей (от 12 символов, только ASCII)");
                return;
            }
            boolean done = false;
            if (parsed.size() == LONG_SLOTS.length) {
                boolean allSlots = true;
                for (Entry e : parsed) {
                    if (!isSlotTitle(e.title)) {
                        allSlots = false;
                    }
                }
                if (allSlots) {
                    for (Entry e : parsed) {
                        setSlotValue(e.title, e.password);
                    }
                    done = true;
                }
            }
            if (!done) {
                setSlotValue(slot, parsed.get(0).password);
            }
            saveVault();
            refreshList();
            updateLong();
            setMsg("Слот " + slot + ": загружено " + parsed.get(0).password.length() + " симв.");
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            setMsg("Ошибка файла: " + msg);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void editSlot(final String slot) {
        final EditText input = new EditText(this);
        input.setSingleLine(false);
        input.setHint("вставьте или введите строку пароля");
        input.setTextSize(14);
        Entry cur = findSlot(slot);
        if (cur != null) {
            input.setText(cur.password);
        }
        new AlertDialog.Builder(this)
                .setTitle(slot + ": вставить строку")
                .setView(input)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String v = input.getText().toString().trim();
                    if (v.isEmpty()) {
                        setMsg("Пустая строка");
                        return;
                    }
                    for (int i = 0; i < v.length(); i++) {
                        char c = v.charAt(i);
                        if (c < 0x20 || c > 0x7E) {
                            setMsg("В строке есть символы вне ASCII — не поддерживается");
                            return;
                        }
                    }
                    setSlotValue(slot, v);
                    saveVault();
                    refreshList();
                    updateLong();
                    setMsg(slot + ": строка сохранена (" + v.length() + " симв.)");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void confirmDeleteSlot(final String slot) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить пароль " + slot + "?")
                .setMessage("Слот будет очищен")
                .setPositiveButton("Удалить", (d, w) -> {
                    Entry e = findSlot(slot);
                    if (e != null) {
                        entries.remove(e);
                    }
                    saveVault();
                    refreshList();
                    updateLong();
                    setMsg(slot + ": удалён");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private LinearLayout.LayoutParams marginTop(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ---------- экраны ----------

    private void showMainScreen() {
        svcView.setVisibility(View.GONE);
        longView.setVisibility(View.GONE);
        mainView.setVisibility(View.VISIBLE);
        updateLong();
    }

    private void showLongScreen() {
        mainView.setVisibility(View.GONE);
        svcView.setVisibility(View.GONE);
        updateLong();
        longView.setVisibility(View.VISIBLE);
    }

    private void updateLong() {
        int filled = 0;
        for (int i = 0; i < LONG_SLOTS.length; i++) {
            Entry e = findSlot(LONG_SLOTS[i]);
            TextView tv = slotViews[i];
            if (tv == null) {
                continue;
            }
            if (e == null || e.password == null || e.password.isEmpty()) {
                tv.setText("(пусто — «Импорт из файла» или «Вставить строку»)");
            } else {
                tv.setText(e.password);
                filled++;
            }
        }
        if (longStatus != null) {
            longStatus.setText("Заполнено слотов: " + filled + " из " + LONG_SLOTS.length);
        }
    }

    private void showService() {
        updateSvc();
        mainView.setVisibility(View.GONE);
        svcView.setVisibility(View.VISIBLE);
    }

    private void updateSvc() {
        if (svcStatus == null) {
            return;
        }
        svcStatus.setText("BLE: " + (ble != null && ble.isConnected()
                ? "подключено, канал зашифрован"
                : "не подключено")
                + "\nКлюч привязки: " + (keyHex == null ? "нет (устройство не привязано)" : "есть")
                + "\nУстройство: PasswdStation");
        svcStats.setText("Вставлено паролей: " + insertedCount
                + "\nЗаписей в базе: " + entries.size());
        if (svcLog != null) {
            StringBuilder sb = new StringBuilder();
            int start = Math.max(0, log.size() - 12);
            for (int i = start; i < log.size(); i++) {
                sb.append(log.get(i)).append('\n');
            }
            svcLog.setText(sb.toString());
        }
    }

    private void addLog(String text) {
        String t = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT)
                .format(new java.util.Date());
        log.add(t + " " + text);
        while (log.size() > 100) {
            log.remove(0);
        }
        if (svcLog != null && svcView != null && svcView.getVisibility() == View.VISIBLE) {
            updateSvc();
        }
    }

    // ---------- PIN ----------

    private void setupPinMode() {
        boolean exists = Vault.exists(this);
        pinView.setVisibility(View.VISIBLE);
        mainView.setVisibility(View.GONE);
        svcView.setVisibility(View.GONE);
        longView.setVisibility(View.GONE);
        confirmEdit.setVisibility(exists ? View.GONE : View.VISIBLE);
        pinButton.setText(exists ? "Разблокировать" : "Создать хранилище");
        pinStatus.setText(exists ? "" : "Задайте PIN (минимум 6 цифр)");
        pinEdit.setText("");
        confirmEdit.setText("");
    }

    private void onPinSubmit() {
        String pin = pinEdit.getText().toString();
        if (pin.length() < 6) {
            pinStatus.setText("PIN должен быть не короче 6 цифр");
            return;
        }
        try {
            if (!Vault.exists(this)) {
                if (!pin.equals(confirmEdit.getText().toString())) {
                    pinStatus.setText("PIN не совпадает");
                    return;
                }
                entries.clear();
                keyHex = null;
                insertedCount = 0;
                Vault.save(this, pin, vaultData());
            } else {
                Vault.Data loaded = Vault.load(this, pin);
                entries.clear();
                entries.addAll(loaded.entries);
                keyHex = loaded.keyHex;
                insertedCount = loaded.insertedCount;
                if (fixOldTitles()) {
                    Vault.save(this, pin, vaultData());
                }
            }
            currentPin = pin;
            lastEntry = null;
            for (Entry e : entries) {
                if (e.lastUsed) {
                    lastEntry = e;
                }
            }
            showMain();
        } catch (Exception e) {
            pinStatus.setText("Неверный PIN или повреждённая база");
        }
    }

    private boolean fixOldTitles() {
        boolean changed = false;
        for (Entry e : entries) {
            if (e == null || e.password == null) {
                continue;
            }
            if (e.username != null && !e.username.isEmpty()) {
                continue;
            }
            String t = e.title == null ? "" : e.title.trim();
            boolean auto = t.isEmpty() || t.matches("Пароль \\d+");
            boolean digits = !t.isEmpty() && t.length() <= 8;
            if (digits) {
                for (int i = 0; i < t.length(); i++) {
                    char c = t.charAt(i);
                    if (c < '0' || c > '9') {
                        digits = false;
                        break;
                    }
                }
            }
            if (auto || digits) {
                e.title = e.password;
                changed = true;
            }
        }
        return changed;
    }

    private void showMain() {
        pinView.setVisibility(View.GONE);
        svcView.setVisibility(View.GONE);
        longView.setVisibility(View.GONE);
        mainView.setVisibility(View.VISIBLE);
        pinEdit.setText("");
        confirmEdit.setText("");
        searchEdit.setText("");
        selected = null;
        refreshList();
        updateLong();
        mainStatus.setText("Записей: " + entries.size()
                + (keyHex == null ? " • устройство не привязано" : " • устройство привязано"));
    }

    // ---------- список ----------

    private void refreshList() {
        applyFilter();
    }

    private void applyFilter() {
        String query = searchEdit.getText().toString().trim().toLowerCase(Locale.ROOT);
        selected = null;
        listView.clearChoices();
        filtered.clear();
        for (Entry e : entries) {
            if (isSlotTitle(e.title) || e.password.length() >= LONG_MIN) {
                continue; // длинные слоты и длинные — в «Длинные»
            }
            boolean hit = query.isEmpty();
            if (!hit && e.title != null && e.title.toLowerCase(Locale.ROOT).contains(query)) {
                hit = true;
            }
            if (!hit && e.username != null && e.username.toLowerCase(Locale.ROOT).contains(query)) {
                hit = true;
            }
            if (hit) {
                filtered.add(e);
            }
        }
        adapter.notifyDataSetChanged();
        if (query.isEmpty()) {
            mainStatus.setText("Показано: " + filtered.size() + " из " + entries.size());
        } else {
            mainStatus.setText("Найдено: " + filtered.size() + " из " + entries.size());
        }
    }

    private void scrollBy(int delta) {
        int count = filtered.size();
        if (count == 0) {
            return;
        }
        int first = listView.getFirstVisiblePosition();
        int pos = Math.max(0, Math.min(count - 1, first + delta));
        listView.setSelection(pos);
        mainStatus.setText("Позиция " + (pos + 1) + " из " + count);
    }

    private String quickLabel(Entry e) {
        String t = e.title == null ? "" : e.title;
        return t + (e.username == null || e.username.isEmpty() ? "" : " — " + e.username)
                + " (" + e.password.length() + " симв.)";
    }

    // ---------- вставка ----------

    private String asciiError(String password) {
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                return "В пароле есть символы вне ASCII — не поддерживается";
            }
        }
        return null;
    }

    private void insertSelected() {
        addLog("Вставить: " + (selected == null ? "запись не выбрана" : quickLabel(selected)));
        sendEntry(selected);
    }

    private void setMsg(String text) {
        mainStatus.setText(text);
        if (longView != null && longView.getVisibility() == View.VISIBLE) {
            longStatus.setText(text);
        }
    }

    private void sendEntry(Entry e) {
        if (pendingEntry != null) {
            setMsg("Подождите завершения вставки");
            return;
        }
        if (e == null) {
            setMsg("Сначала выберите запись в списке");
            return;
        }
        if (keyHex == null) {
            setMsg("Устройство не привязано: Меню → Привязать");
            return;
        }
        if (ble == null || !ble.isConnected()) {
            setMsg("Нет подключения BLE: Меню → Подключить BLE");
            return;
        }
        String err = asciiError(e.password);
        if (err != null) {
            setMsg(err);
            return;
        }
        pendingEntry = e;
        setMsg("Отправка (" + e.password.length() + " симв.)…");
        sendPending(e);
    }

    private void sendManual(String raw) {
        String pwd = raw == null ? "" : raw.trim();
        if (pwd.isEmpty()) {
            mainStatus.setText("Пустой пароль");
            return;
        }
        if (pendingEntry != null) {
            mainStatus.setText("Подождите завершения вставки");
            return;
        }
        if (keyHex == null) {
            mainStatus.setText("Устройство не привязано: Меню → Привязать");
            return;
        }
        if (ble == null || !ble.isConnected()) {
            mainStatus.setText("Нет подключения BLE: Меню → Подключить BLE");
            return;
        }
        String err = asciiError(pwd);
        if (err != null) {
            mainStatus.setText(err);
            return;
        }
        Entry temp = new Entry("Длинный пароль", "", pwd);
        pendingEntry = temp;
        addLog("Ручной ввод: " + pwd.length() + " симв.");
        setMsg("Отправка " + pwd.length() + " симв.…");
        sendPending(temp);
    }

    private void sendPending(Entry e) {
        if (ble == null || !ble.isConnected()) {
            pendingEntry = null;
            setMsg("Нет подключения BLE");
            return;
        }
        if (!ble.sendPassword(e.password)) {
            pendingEntry = null;
            setMsg("Не удалось отправить");
        } else {
            startProgress(e.password.length());
        }
    }

    private void handleAck(boolean ok, String text) {
        if (pendingEntry == null) {
            finishProgress(ok);
            mainStatus.setText(ok ? "Готово" : "Ошибка: " + text);
            return;
        }
        Entry sent = pendingEntry;
        pendingEntry = null;
        if (!ok) {
            finishProgress(false);
            mainStatus.setText("Ошибка: " + text);
            return;
        }
        finishProgress(true);
        markInserted(sent);
        saveVault();
        adapter.notifyDataSetChanged();
        addLog("Вставлено: " + quickLabel(sent));
        if (svcView.getVisibility() == View.VISIBLE) {
            updateSvc();
        }
        mainStatus.setText("Готово: вставлен пароль \"" + quickLabel(sent) + "\"");
        if (longView.getVisibility() == View.VISIBLE) {
            updateLong();
            longStatus.setText(mainStatus.getText());
        }
    }

    private void markInserted(Entry e) {
        e.used = true;
        for (Entry x : entries) {
            if (x != e && x.lastUsed) {
                x.lastUsed = false;
            }
        }
        e.lastUsed = true;
        e.useCount++;
        insertedCount++;
        lastEntry = e;
    }

    private void confirmDelete(final Entry e) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить запись?")
                .setMessage(quickLabel(e))
                .setPositiveButton("Удалить", (d, w) -> deleteEntry(e))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void deleteEntry(Entry e) {
        entries.remove(e);
        if (selected == e) {
            selected = null;
        }
        if (lastEntry == e) {
            lastEntry = null;
        }
        saveVault();
        refreshList();
        mainStatus.setText("Удалено: " + quickLabel(e));
    }

    private void confirmClearAll() {
        new AlertDialog.Builder(this)
                .setTitle("Удалить все пароли?")
                .setMessage("Записей: " + entries.size() + ". Отменить будет нельзя.")
                .setPositiveButton("Удалить все", (d, w) -> {
                    entries.clear();
                    selected = null;
                    lastEntry = null;
                    saveVault();
                    refreshList();
                    updateSvc();
                    mainStatus.setText("База очищена");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showLongDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("вставьте или введите пароль");
        input.setTextSize(16);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("Длинный пароль строкой")
                .setView(input)
                .setPositiveButton("Вставить", (d, w) -> sendManual(input.getText().toString()))
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ---------- BLE ----------

    private void handlePaired(boolean ok, String text) {
        ble.setPairing(false);
        ble.close();
        if (ok) {
            keyHex = pendingKey;
            pendingKey = null;
            saveVault();
            mainStatus.setText("Устройство привязано: общий ключ сохранён");
        } else {
            pendingKey = null;
            mainStatus.setText("Привязка не удалась: " + text);
        }
        if (svcView.getVisibility() == View.VISIBLE) {
            updateSvc();
        }
    }

    private boolean ensureBlePermissions() {
        String[] required;
        if (Build.VERSION.SDK_INT >= 31) {
            required = BLE_31;
        } else if (Build.VERSION.SDK_INT >= 23) {
            required = BLE_OLD;
        } else {
            return true;
        }
        for (String permission : required) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                externalActivity = true;
                requestPermissions(required, REQ_PERMS);
                return false;
            }
        }
        return true;
    }

    private void startBle() {
        pendingAction = 1;
        if (!ensureBlePermissions()) {
            return;
        }
        doConnect();
    }

    private void doConnect() {
        if (ble == null) {
            return;
        }
        if (!ble.isBluetoothEnabled()) {
            externalActivity = true;
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            return;
        }
        if (keyHex == null) {
            mainStatus.setText("Сначала привяжите устройство: Меню → Привязать");
            return;
        }
        ble.setPairing(false);
        ble.setKey(Crypto.unhex(keyHex));
        ble.startScan();
        scheduleNotFound();
    }

    private void startPair() {
        pendingAction = 2;
        if (!ensureBlePermissions()) {
            return;
        }
        doPair();
    }

    private void doPair() {
        if (ble == null) {
            return;
        }
        if (!ble.isBluetoothEnabled()) {
            externalActivity = true;
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            return;
        }
        pendingKey = Crypto.hex(Crypto.random(32));
        ble.close();
        ble.setKey(Crypto.unhex(pendingKey));
        ble.setPairing(true);
        ble.startScan();
        mainStatus.setText("Удерживайте кнопку на ESP32 3 с (LED мигает) — идёт привязка…");
        scheduleNotFound();
    }

    private void scheduleNotFound() {
        handler.postDelayed(() -> {
            if (ble != null && !ble.isBusy()) {
                mainStatus.setText("PasswdStation не найдено: ESP32 включён? LED мигает после 3 с удержания кнопки?");
                if (svcStatus != null && svcView.getVisibility() == View.VISIBLE) {
                    svcStatus.setText("Устройство PasswdStation не найдено");
                }
            }
        }, 12000);
    }

    // ---------- импорт ----------

    private void pickFile() {
        pendingSlot = null;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        externalActivity = true;
        startActivityForResult(intent, REQ_IMPORT);
    }

    private String displayName(Uri uri) {
        String name = uri.getLastPathSegment();
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    name = cursor.getString(index);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return name;
    }

    private void importUri(Uri uri) {
        String name = displayName(uri);
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".xls")) {
            mainStatus.setText("Формат .xls не поддерживается: пересохраните как .xlsx или CSV");
            return;
        }
        boolean xlsx = lower.endsWith(".xlsx");
        boolean txt = lower.endsWith(".txt") || lower.endsWith(".text") || lower.endsWith(".log");
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) {
                mainStatus.setText("Не удалось открыть файл");
                return;
            }
            mainStatus.setText("Читаю " + name + "…");
            List<Entry> imported;
            if (xlsx) {
                imported = XlsxParser.parse(in);
            } else if (txt) {
                imported = TxtParser.parse(in, name);
            } else {
                imported = CsvParser.parse(in);
            }
            int dup = 0;
            int added = 0;
            for (Entry e : imported) {
                if (isSlotTitle(e.title)) {
                    setSlotValue(e.title, e.password);
                    added++;
                    continue;
                }
                if (isDuplicate(e)) {
                    dup++;
                    continue;
                }
                entries.add(e);
                added++;
            }
            saveVault();
            refreshList();
            updateLong();
            if (imported.isEmpty()) {
                mainStatus.setText("В файле не найдено паролей длиной от 12 символов");
            } else {
                int longCnt = 0;
                for (Entry x : entries) {
                    if (x.password.length() >= LONG_MIN) {
                        longCnt++;
                    }
                }
                mainStatus.setText("Импортировано: " + added
                        + (longCnt > 0 ? " (длинных: " + longCnt + ")" : "")
                        + (dup > 0 ? ", дублей пропущено: " + dup : ""));
            }
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            mainStatus.setText("Ошибка чтения файла: " + msg);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private boolean isDuplicate(Entry e) {
        for (Entry x : entries) {
            if (eq(x.password, e.password) && eq(x.title, e.title) && eq(x.username, e.username)) {
                return true;
            }
        }
        return false;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    // ---------- хранилище и блокировка ----------

    private Vault.Data vaultData() {
        Vault.Data d = new Vault.Data();
        d.entries.addAll(entries);
        d.keyHex = keyHex;
        d.insertedCount = insertedCount;
        return d;
    }

    private void saveVault() {
        if (currentPin != null) {
            try {
                Vault.save(this, currentPin, vaultData());
            } catch (Exception ignored) {
            }
        }
    }

    private void lock() {
        externalActivity = false;
        handler.removeCallbacksAndMessages(null);
        if (ble != null) {
            ble.setPairing(false);
            ble.close();
            ble.setKey(null);
        }
        keyHex = null;
        pendingKey = null;
        pendingEntry = null;
        entries.clear();
        filtered.clear();
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        selected = null;
        lastEntry = null;
        currentPin = null;
        setupPinMode();
        pinStatus.setText("Заблокировано");
        stopProgress();
        updateIndicator();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) {
            externalActivity = false;
            boolean all = grantResults.length > 0;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    all = false;
                }
            }
            if (all) {
                if (pendingAction == 2) {
                    startPair();
                } else if (pendingAction == 1) {
                    startBle();
                }
            } else {
                mainStatus.setText("Нет разрешения для BLE");
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT) {
            externalActivity = false;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                if (pendingSlot != null) {
                    String slot = pendingSlot;
                    pendingSlot = null;
                    importForSlot(data.getData(), slot);
                } else {
                    importUri(data.getData());
                }
            } else {
                pendingSlot = null;
            }
        } else if (requestCode == REQ_ENABLE) {
            externalActivity = false;
            if (resultCode == RESULT_OK) {
                if (pendingAction == 2) {
                    doPair();
                } else {
                    doConnect();
                }
            } else {
                mainStatus.setText("Bluetooth выключен");
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateIndicator();
        boolean unlocked = pinView != null && pinView.getVisibility() != View.VISIBLE;
        if (unlocked) {
            maybeReconnect();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // уход в фон (мессенджер, другой экран) не разрывает BLE и не блокирует хранилище:
        // блокировка — только кнопкой «Блокировать» или кнопкой «Назад» на главном экране
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (ble != null) {
            ble.close();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (svcView != null && svcView.getVisibility() == View.VISIBLE) {
            showMainScreen();
            return;
        }
        if (longView != null && longView.getVisibility() == View.VISIBLE) {
            showMainScreen();
            return;
        }
        if (mainView != null && mainView.getVisibility() == View.VISIBLE) {
            lock();
            return;
        }
        super.onBackPressed();
    }

    private final class EntryAdapter extends ArrayAdapter<Entry> {
        EntryAdapter() {
            super(MainActivity.this, android.R.layout.simple_list_item_single_choice, filtered);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = super.getView(position, convertView, parent);
            Entry e = getItem(position);
            if (view instanceof CheckedTextView && e != null) {
                CheckedTextView text = (CheckedTextView) view;
                String mark = e.used ? "✓ " : (e.lastUsed ? "▶ " : "");
                text.setText(mark + (e.title == null ? "" : e.title)
                        + (e.username == null || e.username.isEmpty() ? "" : " — " + e.username));
                if (e.lastUsed) {
                    text.setBackgroundColor(Color.rgb(255, 236, 150));
                    text.setTextColor(Color.BLACK);
                } else {
                    text.setBackgroundColor(Color.TRANSPARENT);
                    text.setTextColor(e.used ? (lum(bgColor) > 0.55 ? Color.GRAY : Color.LTGRAY) : textOnBg);
                }
            }
            return view;
        }
    }
}
