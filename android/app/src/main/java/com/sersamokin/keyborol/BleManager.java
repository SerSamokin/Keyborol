package com.sersamokin.keyborol;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * BLE central для PasswdStation (Nordic UART Service), протокол 2:
 * взаимная аутентификация на общем ключе (HMAC-SHA256) и шифрование
 * пароля AES-256-GCM. Открытым текстом пароль по воздуху не идёт.
 */
public final class BleManager {
    public interface Listener {
        void onStatus(String text);

        void onAck(boolean ok, String text);

        /** Результат привязки (устройство в режиме привязки приняло ключ или нет). */
        void onPaired(boolean ok, String text);
    }

    private static final UUID SERVICE = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID RX = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID TX = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB");

    private static final int ST_IDLE = 0;
    private static final int ST_PAIR = 1;
    private static final int ST_HELLO = 2;
    private static final int ST_AUTH = 3;
    private static final int ST_READY = 4;

    private final Context context;
    private final Listener listener;
    private final BluetoothAdapter adapter;
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    private final ByteArrayOutputStream notifyBuffer = new ByteArrayOutputStream();

    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx;
    private BluetoothGattCharacteristic tx;
    private boolean scanning;
    private boolean connecting;

    private byte[] key;          // общий ключ K (32 байта)
    private boolean pairing;     // режим привязки: отправить PAIR вместо HELLO
    private String ntHex;
    private String neHex;
    private byte[] sessionKey;   // SK
    private long seq;
    private int state = ST_IDLE;

    public BleManager(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        BluetoothManager manager = (BluetoothManager) this.context.getSystemService(Context.BLUETOOTH_SERVICE);
        this.adapter = manager == null ? null : manager.getAdapter();
    }

    /** Задать общий ключ (до подключения). */
    public void setKey(byte[] key) {
        this.key = key;
    }

    public boolean hasKey() {
        return key != null;
    }

    /** Включить/выключить режим привязки (следующее подключение пошлёт PAIR). */
    public void setPairing(boolean on) {
        this.pairing = on;
    }

    public boolean isBluetoothEnabled() {
        return adapter != null && adapter.isEnabled();
    }

    public boolean isConnected() {
        return state == ST_READY;
    }

    /** Идёт подключение, привязка или handshake (ещё не готово, но процесс живой). */
    public boolean isBusy() {
        return state != ST_IDLE || connecting || gatt != null;
    }

    public void startScan() {
        if (adapter == null) {
            status("Bluetooth не поддерживается");
            return;
        }
        if (!adapter.isEnabled()) {
            status("Включите Bluetooth");
            return;
        }
        stopScan();
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            status("Сканер BLE недоступен");
            return;
        }
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        try {
            scanning = true;
            status("Поиск PasswdStation...");
            // без фильтра по UUID: не все прошивки кладут service UUID в рекламу
            scanner.startScan(null, settings, scanCallback);
        } catch (SecurityException e) {
            scanning = false;
            status("Нет разрешения на сканирование BLE");
        }
    }

    /** Зашифровать пароль (AES-256-GCM) и отправить на устройство. */
    public boolean sendPassword(String password) {
        if (state != ST_READY || gatt == null || rx == null || sessionKey == null) {
            return false;
        }
        seq++;
        String aad = "kb2|" + seq;
        byte[] nonce = Crypto.random(12);
        byte[] plain = ("TYPE:" + password).getBytes(StandardCharsets.UTF_8);
        byte[] ct = Crypto.gcmEncrypt(sessionKey, nonce, plain, aad.getBytes(StandardCharsets.UTF_8));
        sendLine("C:" + seq + ":" + Crypto.hex(nonce) + ":" + Crypto.hex(ct));
        return true;
    }

    public void close() {
        stopScan();
        state = ST_IDLE;
        connecting = false;
        queue.clear();
        notifyBuffer.reset();
        ntHex = null;
        neHex = null;
        sessionKey = null;
        seq = 0;
        if (gatt != null) {
            try {
                gatt.disconnect();
            } catch (Exception ignored) {
            }
            try {
                gatt.close();
            } catch (Exception ignored) {
            }
            gatt = null;
        }
        rx = null;
        tx = null;
    }

    private void stopScan() {
        if (scanner != null && scanning) {
            try {
                scanner.stopScan(scanCallback);
            } catch (Exception ignored) {
            }
        }
        scanning = false;
    }

    private void status(String text) {
        if (listener != null) {
            listener.onStatus(text);
        }
    }

    private void sendLine(String text) {
        if (gatt == null || rx == null) {
            return;
        }
        queue.clear();
        byte[] line = (text + "\n").getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < line.length; i += 20) {
            int n = Math.min(20, line.length - i);
            byte[] chunk = new byte[n];
            System.arraycopy(line, i, chunk, 0, n);
            queue.add(chunk);
        }
        writeNext();
    }

    private void writeNext() {
        if (gatt == null || rx == null || queue.isEmpty()) {
            return;
        }
        byte[] chunk = queue.removeFirst();
        rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        rx.setValue(chunk);
        try {
            if (!gatt.writeCharacteristic(rx)) {
                status("Не удалось отправить данные");
            }
        } catch (SecurityException e) {
            status("Нет разрешения на отправку BLE");
        }
    }

    private void handleNotification(byte[] value) {
        if (value == null) {
            return;
        }
        notifyBuffer.write(value, 0, value.length);
        byte[] buf = notifyBuffer.toByteArray();
        int start = 0;
        for (int i = 0; i < buf.length; i++) {
            if (buf[i] == '\n') {
                String line = new String(buf, start, i - start, StandardCharsets.UTF_8).trim();
                start = i + 1;
                if (!line.isEmpty()) {
                    processLine(line);
                }
            }
        }
        byte[] rest = new byte[buf.length - start];
        System.arraycopy(buf, start, rest, 0, rest.length);
        notifyBuffer.reset();
        if (rest.length > 0) {
            notifyBuffer.write(rest, 0, rest.length);
        }
        if (notifyBuffer.size() > 256) {
            notifyBuffer.reset();
        }
    }

    private void processLine(String line) {
        if (state == ST_PAIR) {
            state = ST_IDLE;
            if (listener != null) {
                listener.onPaired(line.equals("OK"), line);
            }
            return;
        }

        if (state == ST_HELLO && line.startsWith("CHAL:")) {
            String[] p = line.split(":");
            if (p.length >= 3 && key != null && ntHex != null) {
                String ne = p[1];
                String proof = p[2];
                if (Crypto.equalHex(Crypto.serverProof(key, ntHex, ne), proof)) {
                    neHex = ne;
                    state = ST_AUTH;
                    sendLine("AUTH:" + Crypto.clientProof(key, ntHex, neHex));
                } else {
                    status("Устройство не опознано: неверный ключ или подмена");
                    close();
                }
            } else {
                status("Некорректный ответ устройства");
                close();
            }
            return;
        }

        if (state == ST_AUTH && line.equals("OK")) {
            sessionKey = Crypto.sessionKey(key, ntHex, neHex);
            seq = 0;
            state = ST_READY;
            status("BLE готов: аутентификация пройдена, AES-256-GCM");
            return;
        }

        if (state == ST_HELLO && line.startsWith("NACK")) {
            status("Устройство не привязано (или не тот ключ): нажмите «Привязать»");
            close();
            return;
        }

        if (line.startsWith("NACK")) {
            if (state == ST_AUTH) {
                status("Устройство отвергло аутентификацию");
                close();
                return;
            }
            if (listener != null) {
                listener.onAck(false, line);
            }
            return;
        }

        if (line.startsWith("ACK")) {
            String[] p = line.split(":");
            boolean ok = false;
            if (p.length >= 3 && sessionKey != null) {
                long ackSeq;
                try {
                    ackSeq = Long.parseLong(p[1]);
                } catch (NumberFormatException e) {
                    ackSeq = -1;
                }
                if (ackSeq > 0) {
                    ok = Crypto.equalHex(Crypto.ackProof(sessionKey, ackSeq), p[2]);
                }
            }
            if (listener != null) {
                listener.onAck(ok, ok ? line : "неверная подпись ACK");
            }
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice device = result.getDevice();
            if (device == null) {
                return;
            }
            String name = null;
            try {
                name = device.getName();
            } catch (SecurityException e) {
                return;
            }
            if (name == null && result.getScanRecord() != null) {
                name = result.getScanRecord().getDeviceName();
            }
            if (name != null && name.contains("PasswdStation")) {
                stopScan();
                connecting = true;
                status("Подключение к PasswdStation...");
                try {
                    gatt = device.connectGatt(context, false, gattCallback);
                } catch (SecurityException e) {
                    connecting = false;
                    status("Нет разрешения на подключение BLE");
                }
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            status("Ошибка сканирования BLE: " + errorCode);
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connecting = false;
                status("Обнаружение служб...");
                try {
                    g.discoverServices();
                } catch (SecurityException e) {
                    status("Нет разрешения на работу с BLE");
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                state = ST_IDLE;
                connecting = false;
                sessionKey = null;
                rx = null;
                tx = null;
                status("BLE отключён");
                if (gatt != null) {
                    try {
                        gatt.close();
                    } catch (Exception ignored) {
                    }
                    gatt = null;
                }
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                status("Ошибка обнаружения служб");
                return;
            }
            BluetoothGattService service = g.getService(SERVICE);
            if (service == null) {
                status("Служба PasswdStation не найдена");
                return;
            }
            rx = service.getCharacteristic(RX);
            tx = service.getCharacteristic(TX);
            if (rx == null || tx == null) {
                status("Характеристики BLE не найдены");
                return;
            }
            boolean ok;
            try {
                ok = g.setCharacteristicNotification(tx, true);
            } catch (SecurityException e) {
                ok = false;
            }
            BluetoothGattDescriptor descriptor = tx.getDescriptor(CCCD);
            if (!ok || descriptor == null) {
                status("Не удалось включить уведомления");
                return;
            }
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            try {
                g.writeDescriptor(descriptor);
            } catch (SecurityException e) {
                status("Нет разрешения на уведомления BLE");
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                status("Ошибка включения уведомлений");
                return;
            }
            if (key == null) {
                status("Ключ не задан: нажмите «Привязать» и удерживайте кнопку на устройстве");
                return;
            }
            if (pairing) {
                state = ST_PAIR;
                sendLine("PAIR:" + Crypto.hex(key));
                status("Отправка ключа привязки...");
            } else {
                ntHex = Crypto.hex(Crypto.random(16));
                state = ST_HELLO;
                sendLine("HELLO:" + ntHex);
                status("Аутентификация...");
            }
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                writeNext();
            } else {
                status("Ошибка отправки данных BLE");
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            handleNotification(characteristic.getValue());
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
            handleNotification(value);
        }
    };
}
