================================================================
KEYBOROL — PLAN (этапы и как проверять)
================================================================

ОКРУЖЕНИЕ (что есть / чего нет)
  есть:   git 2.56.1 (SSH-ключ агента, push через ~/.ssh/git-ssh.sh), python3
  нет:    java, gradle, adb, sdkmanager (сборка — в GitHub Actions;
          доступа к телефону по adb у агента нет)
  версия: 1.3.8 (последняя)

ЭТАП 1. СБОРКА APK (CI)
  Шаги: правка android/ -> commit -> push main -> workflow Build APK
        -> release vX.Y.Z -> скачать APK -> /storage/emulated/0/Download/Keyborol-13.apk
  Проверка (с телефона, без adb):
    curl -s -m 20 -H "Cache-Control: no-cache" \
      "https://api.github.com/repos/SerSamokin/Keyborol/actions/runs?per_page=1"
      -> status completed, conclusion success, head_sha = наш коммит
    curl -sI "https://github.com/SerSamokin/Keyborol/releases/latest" | grep location
    curl -sL -o kb.apk ".../releases/download/vX.Y.Z/keyborol.apk"; sha256sum
    python3 -c "import zipfile; z=zipfile.ZipFile('kb.apk'); ..." — проверить строки
      версии и новых функций в classes.dex
  Критерий: success + в dex есть новые строки + sha256 совпадает.

ЭТАП 2. BLE-ПРИВЯЗКА
  Действие: на ESP32 удерживать кнопку (BOOT/GPIO0) 3 с (LED мигает) ->
            в приложении «Меню» -> «Привязать».
  Проверка: строка статуса «Устройство привязано», журнал: PAIR ok.
            Иначе в журнале: «Поиск PasswdStation...» / «не найдено» /
            «Привязка не удалась: NACK:PAIR_CLOSED».

ЭТАП 3. ПОДКЛЮЧЕНИЕ И АУТЕНТИФИКАЦИЯ
  Действие: «Меню» -> «Подключить BLE».
  Проверка: «BLE готов: аутентификация пройдена, AES-256-GCM»;
            журнал: HELLO/CHAL/AUTH/OK (через статусы BLE).

ЭТАП 4. ВСТАВКА ПАРОЛЯ
  Действие: выбрать запись в списке -> «Вставить».
  Проверка: «Готово: вставлен пароль ...»; в поле на ПК пароль; журнал:
            «Вставить: ...», ACK ok.
            Если «Ошибка: NACK:...» — смотреть причину в журнале.

ЭТАП 5. ДЛИННЫЕ ПАРОЛИ (>= 64 символов, до ~1600)
  Действие: «Импорт» (txt/xlsx) -> «Длинные» -> выбрать -> «Вставить».
  Проверка: пароль напечатан целиком; время печати десятки секунд —
            ожидание OK на ESP32 должно быть >= 60 с.
            Если NACK:UART после ~2 с — таймаут прошивки.

ТЕКУЩИЙ ЭТАП: 4 (вставка не работает) — диагностика по журналу 1.3.8.

ОГРАНИЧЕНИЕ ИТЕРАЦИЙ
  max_turns = 20 (agent.max_turns в ~/.hermes/config.yaml), stall_guards = true.
  После 20 итераций без закрытия этапа — остановиться, записать причину
  в Status.md и доложить.
