# Bomber VPN for Android

Нативный Android-клиент BomberVPN на базе [v2rayNG](https://github.com/2dust/v2rayNG).
Отдельный пакет `cc.bmbrvpn.android`; можно установить рядом с v2rayNG.

- Главная: подключение, выбранный сервер, импорт подписки из буфера или QR.
- Серверы: группы подписок и все редакторы профилей upstream.
- Помощь: обновление подписки, проверка соединения, выбор приложений и поддержка.
- Material 3: фирменные светлая/тёмная темы, опциональные цвета обоев Android 12+, боковая навигация на широком экране.
- Ссылки `bombervpn://install-sub?url=<percent-encoded URL>`; совместимость с `v2rayng://` сохранена.

Аккаунт: [Telegram-бот](https://t.me/openbomber_vpn_bot). Поддержка: [openbomber_support](https://t.me/openbomber_support).
Русский и английский — основные языки новых экранов; для остальных языков новые строки пока используют английский.

## NaiveProxy по HTTPS

В версии 1.0.3 появился экспериментальный режим NaiveProxy. Для него нужен личный профиль от администратора сервера. Пример формата с вымышленными данными

```
naive+https://USER:PASSWORD@proxy.example.org:8445#UK
```

Спецсимволы в логине, пароле и названии кодируйте по правилам URL. Ссылка и QR содержат пароль. Не публикуйте их и не включайте в APK. Для массовой выдачи добавьте персональную ссылку строкой в подписку каждого пользователя.

1. В разделе «Серверы» нажмите «+» и отсканируйте QR или импортируйте ссылку из буфера обмена.
2. Выберите профиль NaiveProxy, подключитесь и разрешите создание VPN.
3. После запуска приложение проверит доступ через туннель. Кнопка «Проверить соединение» повторяет проверку и запрашивает внешний IP. При ошибке проверки туннель остаётся включённым.

Поддерживаются отдельные HTTPS-профили и TCP. DNS-запросы на порт 53 перенаправляются через DNS over HTTPS. QUIC, произвольный UDP, цепочки и редактирование NaiveProxy вручную не поддерживаются. Доступные целевые порты зависят от сервера.

## Сборка

Инициализируйте submodules командой `git submodule update --init --recursive`.
Версии Android SDK/NDK/JDK закреплены в `.github/workflows/bombervpn.yml`.

1. Установите SDK и задайте `ANDROID_HOME`, `NDK_HOME`.
2. Выполните `bash compile-hevtun.sh`, затем скопируйте `libs/.` в `V2rayNG/app/libs/`.
3. Скачайте `libv2ray.aar` из релиза `2dust/AndroidLibXrayLite`, соответствующего **точному** тегу `git -C AndroidLibXrayLite describe --tags --exact-match`, в `V2rayNG/app/libs/`.
4. Выполните `bash scripts/prepare-naive.sh`. Скрипт проверит SHA-256 исходных APK и извлечёт `libnaive.so` для всех четырёх ABI.
5. Из `V2rayNG` выполните `./gradlew :app:testPlaystoreDebugUnitTest :app:lintPlaystoreDebug :app:assemblePlaystoreDebug`.

APK: `V2rayNG/app/build/outputs/apk/playstore/debug/`. Для большинства современных телефонов — `arm64-v8a`; `universal` содержит все четыре ABI.
CI собирает и проверяет Play Store и F-Droid варианты и сохраняет debug APK как артефакты. Debug-сборки предназначены для проверки и не подходят для обновления релизных установок.

## Релиз и подпись

Релизы подписаны ключом Bomber VPN. Отпечаток сертификата (SHA-256):

```
b15d324a8399110b4e8d6805e515360aad88edb21846c078ff1df4d91c2f0c9b
```

- **CI.** Workflow `Bomber VPN signed release` (`.github/workflows/build.yml`) запускается вручную. Он собирает оба варианта под все ABI, сверяет подпись каждого APK с отпечатком выше, пишет `SHA256SUMS.txt` и, если задан `release_tag`, создаёт черновик релиза. Публикует черновик владелец.
- **Локально.** `scripts/build-release.sh` берёт ключ и пароль из macOS Keychain и проверяет подпись так же.
- Каждый релиз содержит `BomberVPN.apk`: копию универсального Play Store APK под постоянным именем. Ссылка для страницы подписки и мини-аппа: `https://github.com/ggAbove/bombervpn-android/releases/latest/download/BomberVPN.apk`.
- Ключ хранится вне репозитория. Его потеря означает, что установленные приложения больше нельзя обновить.
- Тестовая сборка `v1.0.0-preview.1` подписана debug-ключом. Поверх неё подписанный релиз не установится: preview нужно удалить.

## Происхождение и лицензия

Это самостоятельный форк, а не официальный релиз команды v2rayNG. Исходный код и лицензия GPL-3.0 сохранены; распространение изменённых бинарников сопровождается исходниками этого репозитория. Ядро Xray и HEV берутся из закреплённых upstream submodules без изменений. Исполняемый файл [NaiveProxy v154.0.8037.49-5](https://github.com/klzgrad/naiveproxy/releases/tag/v154.0.8037.49-5) поставляется с [лицензией upstream](V2rayNG/app/src/main/assets/NaiveProxy-LICENSE.txt).

---

## Upstream documentation

# v2rayNG

A V2Ray client for Android, support [Xray core](https://github.com/XTLS/Xray-core) and [v2fly core](https://github.com/v2fly/v2ray-core)

[![API](https://img.shields.io/badge/API-24%2B-yellow.svg?style=flat)](https://developer.android.com/about/versions/lollipop)
[![Kotlin Version](https://img.shields.io/badge/Kotlin-2.4.0-blue.svg)](https://kotlinlang.org)
[![GitHub commit activity](https://img.shields.io/github/commit-activity/m/2dust/v2rayNG)](https://github.com/2dust/v2rayNG/commits/master)
[![CodeFactor](https://www.codefactor.io/repository/github/2dust/v2rayng/badge)](https://www.codefactor.io/repository/github/2dust/v2rayng)
[![GitHub Releases](https://img.shields.io/github/downloads/2dust/v2rayNG/latest/total?logo=github)](https://github.com/2dust/v2rayNG/releases)
[![Chat on Telegram](https://img.shields.io/badge/Chat%20on-Telegram-brightgreen.svg)](https://t.me/v2rayn)

---

## Download / 下载

Download the latest release here:

在这里下载最新版本：

[https://github.com/2dust/v2rayNG/releases](https://github.com/2dust/v2rayNG/releases)

> [!TIP]
> v2rayNG is the mobile version. For the desktop version, please visit the v2rayN \
> v2rayNG 是手机版，电脑版请访问 v2rayN
>
> https://github.com/2dust/v2rayN

---

### Geoip and Geosite

- geoip.dat and geosite.dat files are in `Android/data/com.v2ray.ang/files/assets` (path may differ on some Android device)
- download feature will get enhanced version in this [repo](https://github.com/Loyalsoldier/v2ray-rules-dat) (note: it needs a working proxy)
- latest official [domain list](https://github.com/Loyalsoldier/v2ray-rules-dat) and [ip list](https://github.com/Loyalsoldier/geoip) can be imported manually
- possible to use a third-party dat file in the same folder, like [h2y](https://guide.v2fly.org/routing/sitedata.html#%E5%A4%96%E7%BD%AE%E7%9A%84%E5%9F%9F%E5%90%8D%E6%96%87%E4%BB%B6)

More in our [wiki](https://github.com/2dust/v2rayNG/wiki)

### Geoip 与 Geosite

- geoip.dat 和 geosite.dat 文件位于 `Android/data/com.v2ray.ang/files/assets`（部分设备路径可能不同）
- 下载功能将获取该 [仓库](https://github.com/Loyalsoldier/v2ray-rules-dat) 中的增强版本（注意：此功能需要一个可用的代理）
- 最新官方 [域名列表](https://github.com/Loyalsoldier/v2ray-rules-dat) 和 [IP 列表](https://github.com/Loyalsoldier/geoip) 可手动导入
- 也可在同一文件夹中使用第三方 dat 文件，例如 [h2y](https://guide.v2fly.org/routing/sitedata.html#%E5%A4%96%E7%BD%AE%E7%9A%84%E5%9F%9F%E5%90%8D%E6%96%87%E4%BB%B6)

更多内容请见我们的 [wiki](https://github.com/2dust/v2rayNG/wiki)

---

## Development guide / 开发指南

### Note

- Android project under the V2rayNG folder can be compiled directly in Android Studio, or using the Gradle wrapper. But the v2ray core inside the aar is (probably) outdated.
- The aar can be compiled from the Golang project [AndroidLibV2rayLite](https://github.com/2dust/AndroidLibV2rayLite) or [AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite). For a quick start, read the guides for [Go Mobile](https://github.com/golang/go/wiki/Mobile) and [Makefiles for Go Developers](https://tutorialedge.net/golang/makefiles-for-go-developers/).
- v2rayNG can run on Android Emulators. For WSA, VPN permission needs to be granted via `appops set [package name] ACTIVATE_VPN allow`.

### 提示

- V2rayNG 文件夹下的 Android 项目可直接在 Android Studio 中编译，或使用 Gradle wrapper 编译。但 aar 内置的 v2ray core（可能）已过时。
- aar 可由 Golang 项目 [AndroidLibV2rayLite](https://github.com/2dust/AndroidLibV2rayLite) 或 [AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite) 编译而成。快速入门可参考 [Go Mobile](https://github.com/golang/go/wiki/Mobile) 指南和 [Makefiles for Go Developers](https://tutorialedge.net/golang/makefiles-for-go-developers/)。
- v2rayNG 可在 Android 模拟器上运行。对于 WSA，需要通过 `appops set [package name] ACTIVATE_VPN allow` 授予 VPN 权限。

---


## GPG Verification / GPG 签名校验

Release files are signed with GPG to verify authenticity and integrity, helping prevent mirror, ISP, or CDN hijacking.

发布文件已使用 GPG 签名，可用于校验文件真实性与完整性，预防镜像站、运营商或 CDN 劫持。

### Fingerprint / 公钥指纹

```text
7694 5E9F 3E9A 168F 8070 F195 805D 661C
134D FAF6 8903 C199 463C 31E5 AE90 3AE0
```

---

## Community / 社区

Telegram Group / Telegram 群组：

[https://t.me/v2rayN](https://t.me/v2rayN)

Telegram Channel / Telegram 频道：

[https://t.me/github_2dust](https://t.me/github_2dust)
