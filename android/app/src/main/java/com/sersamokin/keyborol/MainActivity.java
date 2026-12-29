package com.sersamokin.keyborol;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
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
    private static final int USES_TO_MARK = 2;
    private static final String[] BLE_31 = {
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
    };
    private static final String[] BLE_OLD = {
            Manifest.permission.ACCESS_FINE_LOCATION
    };

    private LinearLayout pinView;
    private LinearLayout mainView;
    private EditText pinEdit;
    private EditText confirmEdit;
    private Button pinButton;
    private TextView pinStatus;
    private EditText searchEdit;
    private TextView mainStatus;
    private ListView listView;
    private Button bleButton;
    private Button importButton;
    private Button insertButton;
    private Button pairButton;
    private Button lockButton;

    private final List<Entry> entries = new ArrayList<>();
    private final List<Entry> filtered = new ArrayList<>();
    private EntryAdapter adapter;
    private Entry selected;
    private Entry pendingEntry;
    private Entry lastCompleted;
    private String currentPin;
    private String keyHex;
    private String pendingKey;
    private BleManager ble;
    private boolean externalActivity;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(buildUi());
        ble = new BleManager(this, new BleManager.Listener() {
            @Override
            public void onStatus(String text) {
                runOnUiThread(() -> mainStatus.setText(text));
            }

            @Override
            public void onAck(boolean ok, String text) {
                runOnUiThread(() -> {
                    Entry sent = pendingEntry;
                    pendingEntry = null;
                    if (sent != null && ok) {
                        sent.useCount++;
                        if (sent.useCount >= USES_TO_MARK) {
                            sent.used = true;
                        }
                        if (lastCompleted != null && lastCompleted != sent) {
                            int prev = entries.indexOf(lastCompleted);
                            int cur = entries.indexOf(sent);
                            if (prev >= 0 && cur > prev) {
                                lastCompleted.used = true;
                            }
                        }
                        lastCompleted = sent;
                        saveVault();
                        adapter.notifyDataSetChanged();
                        mainStatus.setText("Готово: пароль введён"
                                + (sent.used ? " (использован)" : ""));
                    } else if (sent != null) {
                        mainStatus.setText("Ошибка: " + text);
                    } else {
                        mainStatus.setText(ok ? "Готово" : "Ошибка: " + text);
                    }
                });
            }

            @Override
            public void onPaired(boolean ok, String text) {
                runOnUiThread(() -> {
                    ble.setPairing(false);
                    ble.close();
                    if (ok) {
                        keyHex = pendingKey;
                        pendingKey = null;
                        saveVault();
                        mainStatus.setText("Устройство привязано: общий ключ сохранён, пароли шифруются");
                    } else {
                        pendingKey = null;
                        mainStatus.setText("Привязка не удалась: " + text);
                    }
                });
            }
        });
        setupPinMode();
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);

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
        subtitle.setText("Локальное хранилище паролей");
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
        pinButton.setOnClickListener(v -> onPinSubmit());
        pinView.addView(pinButton, marginTop(16));

        pinStatus = new TextView(this);
        pinStatus.setTextSize(14);
        pinStatus.setGravity(Gravity.CENTER);
        pinView.addView(pinStatus, marginTop(12));

        mainView = new LinearLayout(this);
        mainView.setOrientation(LinearLayout.VERTICAL);
        mainView.setPadding(dp(12), dp(12), dp(12), dp(12));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        searchEdit = new EditText(this);
        searchEdit.setHint("Поиск");
        searchEdit.setSingleLine(true);
        searchEdit.setTextSize(16);
        top.addView(searchEdit, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        bleButton = new Button(this);
        bleButton.setText("BLE");
        bleButton.setOnClickListener(v -> startBle());
        top.addView(bleButton);

        importButton = new Button(this);
        importButton.setText("Excel");
        importButton.setOnClickListener(v -> pickCsv());
        top.addView(importButton);
        mainView.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mainStatus = new TextView(this);
        mainStatus.setTextSize(14);
        mainView.addView(mainStatus, marginTop(4));

        TextView hint = new TextView(this);
        hint.setTextSize(12);
        hint.setText("CSV/XLSX • длинные до 4096 • ';' как есть • 2 вставки → ✓");
        mainView.addView(hint, marginTop(2));

        listView = new ListView(this);
        adapter = new EntryAdapter();
        listView.setAdapter(adapter);
        listView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        listView.setFastScrollEnabled(true);
        listView.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> {
            if (position >= 0 && position < filtered.size()) {
                selected = filtered.get(position);
                listView.setItemChecked(position, true);
                mainStatus.setText("Выбрано: " + selected.title
                        + " (" + selected.password.length() + " симв.)");
            }
        });
        mainView.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        insertButton = new Button(this);
        insertButton.setText("Вставить");
        insertButton.setOnClickListener(v -> insertSelected());
        bottom.addView(insertButton, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        pairButton = new Button(this);
        pairButton.setText("Привязать");
        pairButton.setOnClickListener(v -> startPair());
        bottom.addView(pairButton, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        lockButton = new Button(this);
        lockButton.setText("Закрыть");
        lockButton.setOnClickListener(v -> lock());
        bottom.addView(lockButton);
        mainView.addView(bottom, new LinearLayout.LayoutParams(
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

        root.addView(pinView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(mainView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mainView.setVisibility(View.GONE);
        return root;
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

    private void setupPinMode() {
        boolean exists = Vault.exists(this);
        pinView.setVisibility(View.VISIBLE);
        mainView.setVisibility(View.GONE);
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
                Vault.save(this, pin, vaultData());
            } else {
                Vault.Data loaded = Vault.load(this, pin);
                entries.clear();
                entries.addAll(loaded.entries);
                keyHex = loaded.keyHex;
            }
            currentPin = pin;
            showMain();
        } catch (Exception e) {
            pinStatus.setText("Неверный PIN или повреждённая база");
        }
    }

    private void showMain() {
        pinView.setVisibility(View.GONE);
        mainView.setVisibility(View.VISIBLE);
        pinEdit.setText("");
        confirmEdit.setText("");
        searchEdit.setText("");
        selected = null;
        refreshList();
        mainStatus.setText((entries.isEmpty()
                ? "База пуста — импортируйте CSV"
                : "Записей: " + entries.size())
                + (keyHex == null ? " • устройство не привязано" : " • устройство привязано"));
    }

    private void refreshList() {
        applyFilter();
    }

    private void applyFilter() {
        String query = searchEdit.getText().toString().trim().toLowerCase(Locale.ROOT);
        selected = null;
        listView.clearChoices();
        filtered.clear();
        for (Entry e : entries) {
            if (query.isEmpty()
                    || (e.title != null && e.title.toLowerCase(Locale.ROOT).contains(query))
                    || (e.username != null && e.username.toLowerCase(Locale.ROOT).contains(query))) {
                filtered.add(e);
            }
        }
        adapter.notifyDataSetChanged();
    }

    private Vault.Data vaultData() {
        Vault.Data d = new Vault.Data();
        d.entries.addAll(entries);
        d.keyHex = keyHex;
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

    private void insertSelected() {
        if (pendingEntry != null) {
            mainStatus.setText("Подождите завершения вставки");
            return;
        }
        if (selected == null) {
            mainStatus.setText("Сначала выберите запись");
            return;
        }
        if (keyHex == null) {
            mainStatus.setText("Устройство не привязано: нажмите «Привязать»");
            return;
        }
        if (ble == null || !ble.isConnected()) {
            mainStatus.setText("Нет подключения BLE (кнопка BLE)");
            return;
        }
        for (int i = 0; i < selected.password.length(); i++) {
            char c = selected.password.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                mainStatus.setText("В пароле есть символы вне ASCII — пока не поддерживается");
                return;
            }
        }
        pendingEntry = selected;
        if (ble.sendPassword(selected.password)) {
            mainStatus.setText("Отправлено (" + selected.password.length() + " симв.), ждём ACK...");
        } else {
            pendingEntry = null;
            mainStatus.setText("Не удалось отправить");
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
        if (!ensureBlePermissions()) {
            return;
        }
        if (ble == null) {
            return;
        }
        if (!ble.isBluetoothEnabled()) {
            Intent enable = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
            externalActivity = true;
            startActivityForResult(enable, REQ_ENABLE);
            return;
        }
        if (keyHex == null) {
            mainStatus.setText("Сначала привяжите устройство: кнопка «Привязать»");
            return;
        }
        ble.setPairing(false);
        ble.setKey(Crypto.unhex(keyHex));
        ble.startScan();
    }

    private void startPair() {
        if (!ensureBlePermissions()) {
            return;
        }
        if (ble == null) {
            return;
        }
        if (!ble.isBluetoothEnabled()) {
            mainStatus.setText("Включите Bluetooth и нажмите «Привязать» ещё раз");
            return;
        }
        pendingKey = Crypto.hex(Crypto.random(32));
        ble.close();
        ble.setKey(Crypto.unhex(pendingKey));
        ble.setPairing(true);
        ble.startScan();
        mainStatus.setText("Удерживайте кнопку на устройстве 3 с (LED мигает) — идёт привязка...");
    }

    private void pickCsv() {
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
        boolean xlsx = false;
        if (name != null) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".xls")) {
                mainStatus.setText("Старый .xls не поддерживается — сохраните как .xlsx или CSV");
                return;
            }
            xlsx = lower.endsWith(".xlsx");
        }
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) {
                mainStatus.setText("Не удалось открыть файл");
                return;
            }
            List<Entry> imported = xlsx ? XlsxParser.parse(in) : CsvParser.parse(in);
            if (imported.isEmpty()) {
                mainStatus.setText("В файле не найдено записей");
                return;
            }
            entries.addAll(imported);
            saveVault();
            refreshList();
            mainStatus.setText("Импортировано: " + imported.size());
        } catch (Exception e) {
            mainStatus.setText("Ошибка чтения файла");
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void lock() {
        externalActivity = false;
        if (ble != null) {
            ble.setPairing(false);
            ble.close();
            ble.setKey(null);
        }
        keyHex = null;
        pendingKey = null;
        entries.clear();
        filtered.clear();
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        selected = null;
        pendingEntry = null;
        lastCompleted = null;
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
                startBle();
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
                startBle();
            } else {
                mainStatus.setText("Bluetooth выключен");
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mainView != null && mainView.getVisibility() == View.VISIBLE && !externalActivity) {
            lock();
        }
    }

    @Override
    protected void onDestroy() {
        if (ble != null) {
            ble.close();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (mainView != null && mainView.getVisibility() == View.VISIBLE) {
            lock();
        } else {
            super.onBackPressed();
        }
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
                text.setText((e.used ? "✓ " : "") + e.title
                        + (e.username == null || e.username.isEmpty() ? "" : " — " + e.username));
                text.setTextColor(e.used ? Color.GRAY : Color.BLACK);
            }
            return view;
        }
    }
}
