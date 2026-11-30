# AGENTS.md — инструкция для ИИ-агентов (Codex, Claude и др.)

## Что это
Glass Launcher — Android-лаунчер (домашний экран) на **Java**, без сторонних библиотек, весь UI создаётся кодом (без XML-разметки).
Дизайн: Material You (системные цвета Android 12+) + «жидкое стекло» (полупрозрачные панели, размытие фона окна).

## Структура
- `app/src/main/java/dev/dozyfj/glass/`
  - `LauncherActivity.java` — главный экран: часы, рабочий стол, док, поиск, меню приложений (drawer), настройки, перетаскивание, папки, виджеты.
  - `Desktop.java` — модель рабочего стола: страницы, элементы APP / FOLDER / WIDGET, сохранение в SharedPreferences (JSON, ключ `desktop`), поиск свободного места.
  - `CellLayout.java` — одна страница стола (сетка колонки × ряды).
  - `Pager.java` — горизонтальное листание страниц с доводкой.
  - `WidgetView.java` — виджет, перехватывающий долгое нажатие.
  - `Apps.java` — список приложений (LauncherApps), кэш иконок, списки `dock`/`home` в prefs.
  - `Glass.java` — цвета, стеклянные фоны, текст, dp.
- `app/src/main/AndroidManifest.xml` — HOME-активность, разрешения.
- `signing/glass-release.jks` — ключ подписи релиза (пароль `glass-public`, alias `glass`). Публичный ключ проекта, менять нельзя — иначе обновления поверх не встанут.
- `.github/workflows/android.yml` — CI: при пуше в `main` собирает APK и выкладывает в Releases (тег `v<versionName>`).

## Как собрать APK

### Требования
- JDK 17 (`java -version` → 17.x)
- Android SDK: `platforms;android-35` и `build-tools;35.0.0`
- Переменная `ANDROID_HOME` (или файл `local.properties` с `sdk.dir=/путь/к/sdk`)
- Gradle ставить не надо — в репозитории есть wrapper (`./gradlew`, Gradle 8.11.1). AGP 8.9.2.

### Если SDK нет (Linux / sandbox Codex)
```bash
mkdir -p $HOME/android-sdk/cmdline-tools && cd $HOME/android-sdk/cmdline-tools
curl -sLo tools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q tools.zip && mv cmdline-tools latest
export ANDROID_HOME=$HOME/android-sdk
yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses >/dev/null
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "platforms;android-35" "build-tools;35.0.0"
```
В Codex это лучше положить в **setup script** окружения: после setup интернет обычно выключен, и Gradle/SDK уже не скачаются. Туда же добавьте прогрев кэша: `./gradlew --no-daemon :app:assembleRelease`.

### Сборка
```bash
export ANDROID_HOME=$HOME/android-sdk   # если ещё не задан
chmod +x gradlew
./gradlew --no-daemon :app:assembleRelease
```
Готовый подписанный APK: `app/build/outputs/apk/release/app-release.apk`.
Без интернета (после прогрева): добавить `--offline`.

Только проверить, что код компилируется (быстрее):
```bash
./gradlew --no-daemon :app:compileReleaseJavaWithJavac
```

### Проверка APK
```bash
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging app/build/outputs/apk/release/app-release.apk | head -3
$ANDROID_HOME/build-tools/35.0.0/apksigner verify app/build/outputs/apk/release/app-release.apk
```
Должны совпасть `versionCode`/`versionName` из `app/build.gradle.kts`, подпись — `verify` без ошибок.

### Частые ошибки
- `SDK location not found` → не задан `ANDROID_HOME` / нет `local.properties`.
- `Could not resolve com.android.tools.build:gradle` → нет интернета при первой сборке; собрать один раз онлайн (setup script).
- Ошибка лямбды «variable might not have been initialized» в полях-Runnable → обращаться к полям через `ИмяКласса.this.поле`.
- R8 включён (`isMinifyEnabled = true`): классы, создаваемые системой по имени, должны быть в манифесте; рефлексию не использовать.

## Правила
- minSdk 31 (Android 12), targetSdk 35. Java, без Kotlin и без новых зависимостей.
- Все тексты интерфейса — на русском.
- При каждом изменении поднимать `versionCode` (+1) и `versionName` в `app/build.gradle.kts`, коротко дописывать изменения в README.
- Не менять `applicationId` (`dev.dozyfj.glass`) и ключ подписи.
- Не добавлять разрешение `INTERNET` — лаунчер полностью офлайн.
- Перед коммитом обязательно собрать `assembleRelease` без ошибок. Результат для пользователя — готовый APK, а не архив исходников.
- Формат данных стола (`Desktop.Item.toJson`) менять только с обратной совместимостью — иначе у пользователя пропадёт раскладка.
