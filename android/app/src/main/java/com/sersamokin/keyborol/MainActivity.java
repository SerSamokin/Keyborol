package com.sersamokin.keyborol;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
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
    private ListView longList;
    private ArrayAdapter<Entry> longAdapter;
    private final List<Entry> longFiltered = new ArrayList<>();
    private Entry longSelected;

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
        ble = new BleManager(this, new BleManager.Listener() {
            @Override
            public void onStatus(String text) {
                runOnUiThread(() -> {
                    mainStatus.setText(text);
                    addLog("BLE: " + text);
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
        root.addView(buildPinView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildMainView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildSvcView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildLongView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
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
        subtitle.setText("Локальное хранилище паролей • версия 1.3.8");
        subtitle.setTextSize(14);
        subtitle.setGravity(Gravity.CENTER);
        pinView.addView(subtitle, marginTop(8));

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

        Button menuButton = new Button(this);
        menuButton.setText("Меню");
        menuButton.setAllCaps(false);
        menuButton.setOnClickListener(v -> showService());
        top.addView(menuButton);

        Button importButton = new Button(this);
        importButton.setText("Импорт");
        importButton.setAllCaps(false);
        importButton.setOnClickListener(v -> pickFile());
        top.addView(importButton);
        mainView.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mainStatus = new TextView(this);
        mainStatus.setTextSize(14);
        mainView.addView(mainStatus);

        LinearLayout scrollRow = new LinearLayout(this);
        scrollRow.setOrientation(LinearLayout.HORIZONTAL);
        Button up = new Button(this);
        up.setText("▲ Вверх");
        up.setAllCaps(false);
        up.setOnClickListener(v -> scrollBy(-SCROLL_STEP));
        scrollRow.addView(up, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button down = new Button(this);
        down.setText("▼ Вниз");
        down.setAllCaps(false);
        down.setOnClickListener(v -> scrollBy(SCROLL_STEP));
        scrollRow.addView(down, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mainView.addView(scrollRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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
        Button insert = new Button(this);
        insert.setText("Вставить");
        insert.setAllCaps(false);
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
        row2.addView(lockButton, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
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
        title.setText("Длинные пароли (от 64 симв.)");
        title.setTextSize(18);
        longView.addView(title);

        longStatus = new TextView(this);
        longStatus.setTextSize(14);
        longView.addView(longStatus);

        longList = new ListView(this);
        longAdapter = new ArrayAdapter<Entry>(this,
                android.R.layout.simple_list_item_single_choice, longFiltered);
        longList.setAdapter(longAdapter);
        longList.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        longList.setFastScrollEnabled(true);
        longList.setVerticalScrollBarEnabled(true);
        longList.setScrollingCacheEnabled(false);
        longList.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < longFiltered.size()) {
                longSelected = longFiltered.get(position);
                longList.setItemChecked(position, true);
                longStatus.setText("Выбрано: " + quickLabel(longSelected));
            }
        });
        longView.addView(longList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button ins = new Button(this);
        ins.setText("Вставить");
        ins.setAllCaps(false);
        ins.setOnClickListener(v -> sendEntry(longSelected));
        row1.addView(ins, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        longView.addView(row1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button manual = new Button(this);
        manual.setText("Ввести строку");
        manual.setAllCaps(false);
        manual.setOnClickListener(v -> showLongDialog());
        row2.addView(manual, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button back = new Button(this);
        back.setText("Назад");
        back.setAllCaps(false);
        back.setOnClickListener(v -> showMainScreen());
        row2.addView(back, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        longView.addView(row2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        longView.setVisibility(View.GONE);
        return longView;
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
        if (longList == null) {
            return;
        }
        longFiltered.clear();
        for (Entry e : entries) {
            if (e.password.length() >= LONG_MIN) {
                longFiltered.add(e);
            }
        }
        if (longSelected != null && !longFiltered.contains(longSelected)) {
            longSelected = null;
        }
        longList.clearChoices();
        longAdapter.notifyDataSetChanged();
        longStatus.setText("Длинных паролей: " + longFiltered.size());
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
            if (e.password.length() >= LONG_MIN) {
                continue; // длинные — в отдельном списке «Длинные»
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
        }
    }

    private void handleAck(boolean ok, String text) {
        if (pendingEntry == null) {
            mainStatus.setText(ok ? "Готово" : "Ошибка: " + text);
            return;
        }
        Entry sent = pendingEntry;
        pendingEntry = null;
        if (!ok) {
            mainStatus.setText("Ошибка: " + text);
            return;
        }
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
        if (lastEntry != null && lastEntry != e) {
            lastEntry.used = true;
        }
        if (lastEntry == e) {
            e.used = true;
        }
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
        longFiltered.clear();
        longSelected = null;
        if (longAdapter != null) {
            longAdapter.notifyDataSetChanged();
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        selected = null;
        lastEntry = null;
        currentPin = null;
        setupPinMode();
        pinStatus.setText("Заблокировано");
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
                importUri(data.getData());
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
    protected void onStop() {
        super.onStop();
        boolean visible = (mainView != null && mainView.getVisibility() == View.VISIBLE)
                || (svcView != null && svcView.getVisibility() == View.VISIBLE)
                || (longView != null && longView.getVisibility() == View.VISIBLE);
        if (visible && !externalActivity) {
            lock();
        }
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
                    text.setTextColor(e.used ? Color.GRAY : Color.BLACK);
                }
            }
            return view;
        }
    }
}
