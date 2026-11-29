# Мозаика

Нативный Android-каталог изображений из [Vivo Magazine API](https://github.com/skb8/vivo-lockscreen-api). Рубрики ведут к двухколоночной сетке подборок. Изображения в подборке можно открыть на весь экран, листать и увеличивать. Каталог не требует аккаунта и не запрашивает разрешение на установку обоев.

## APK

В разделе [Actions](https://github.com/skb8/magazineunlockapi-app/actions/workflows/android.yml) откройте успешный запуск **Android APK** и скачайте артефакт **mosaic-debug-apk**. Если хранилище артефактов Actions недоступно, сборка из `main` публикует `app-debug.apk` в [Releases](https://github.com/skb8/magazineunlockapi-app/releases). Установите APK на Android 7.0 или новее. Для загрузки каталога требуется интернет.

Workflow собирает APK и запускает Android Lint при изменениях ветки `main`, в pull request и при ручном запуске. Для локальной сборки понадобятся JDK 17, Gradle 8.9 и Android SDK 35.

```sh
gradle :app:assembleDebug :app:lintDebug
```

## Источник данных

| Вызов | Назначение |
| --- | --- |
| `POST /balance/magazine/collection/queryCategory.do` | Рубрики |
| `POST /balance/magazine/collection/querySelectCollection.do` | Подборки раздела «Избранное» |
| `POST /balance/magazine/collection/queryCollectionByCategory.do` | Подборки выбранной рубрики |
| `POST /balance/magazine/collection/queryCollectionImg.do` | Изображения подборки с учётом пропорции экрана |

Приложение обращается к API и CDN по HTTPS. Запросы к каталогу содержат идентификаторы рубрик, подборок, номер страницы и, для просмотра изображений, пропорцию экрана. Каталог не отправляет идентификаторы устройства. Названия и описания оригинальных подборок показываются на языке API. Видео, действия аккаунта и настройки обоев в интерфейсе отсутствуют.
