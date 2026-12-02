# Agent Android · первая проверяемая реализация в feature-ветке

Ветка `feature/p0-agent` создана от `bbf44f4`. Этот набор изменений предназначен для промежуточного review архитектуры и кода. Полный v0.3.0 проходит все условия AGENT_MODULE.md.

## Что можно проверить в этой ветке

1. Открыть «Агент» в Android. Вход запускает системный браузер и динамическую регистрацию LinkUp. Возврат принимается временным сервером только на `127.0.0.1` по `/auth/callback`. Код связывается с PKCE S256, state, nonce и выданным client ID.
2. Клиент проверяет подпись ID token по OpenAI JWKS, issuer, audience, время и nonce. Профили хранятся зашифрованными Android Keystore и AtomicFile отдельно от Transfer, Supabase и браузерного хранилища. Витрина получает только безопасные поля профиля и модели.
3. Подписочный запрос включается при наличии выданных `chatgpt.tokens.use.direct` и `resource.invoke`. Каталог читается с публичного `/v1/models` и сохраняет порядок. Кнопка использования открывает официальный экран лимитов.
4. Задача вызывает `/v1/responses` с SSE, проверкой `response.completed` и ограничением размера, времени и числа циклов. Инструмент поиска имён может работать только в папке, выбранной через SAF. Разрешение на передачу найденных имён запрашивается для каждой задачи. Модель не получает путь, URI, содержимое файлов, токены или полномочия на запись.
5. Инструмент возвращает результат модели для следующей итерации. Повторный call ID останавливает задачу, недоступная операция возвращает контролируемую ошибку. Отзыв папки и отмена прекращают новые вызовы. Ответ модели отделён от наблюдавшихся локальных шагов.

## Open Source First

| Участок | Решение |
|---|---|
| Авторизация | Использовать публичные [registration and sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) и [profiles and sessions](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions). [OpenAI DevKit](https://github.com/openai/sign-in-with-chatgpt-devkit) проверен как референс поведения. Node.js и его Noncommercial License v1.0 в приложение не добавлены. [AppAuth-Android](https://github.com/openid/AppAuth-Android), Apache-2.0, подтверждает практику системного браузера и PKCE. Контракт LinkUp требует динамического client ID из HTTP callback и проверки подписи, поэтому использованы платформенные JCA, TLS и отдельный минимальный listener. Исходники и зависимости референсов не копировались. |
| Модели и loop | Использовать [SIWC model catalog](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference), [preview limits](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) и [function namespaces](https://developers.openai.com/api/docs/guides/function-calling). URL фиксированы. Hosted tools и удалённый Codex не нужны. |
| Файлы | Использовать [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files) и отменяемые запросы ContentResolver внутри одной выбранной папки. Набор инструментов расширяется через нативную проверку полномочий. |
| Виртуальный дисплей | [ActivityOptions](https://developer.android.com/reference/android/app/ActivityOptions), [DisplayManager](https://developer.android.com/reference/android/hardware/display/DisplayManager) и закреплённый scrcpy из OPEN_SOURCE_FIRST.md. Создание дисплея само по себе не даёт разрешения запускать и управлять чужими окнами. Добавлена проверка `ActivityManager.isActivityStartAllowedOnDisplay` с собственным и системным приложениями на обычном APK. Независимый ввод и матрица реальных устройств пока не подтверждены. [Политика запуска AOSP](https://source.android.com/docs/core/display/multi_display/activity-launch) |
| QuickJS | В закреплённом QuickJS лимиты памяти и interrupt handler подходят как дополнительные меры, а библиотека `quickjs-libc` включает OS API. Для нынешнего продукта остаётся обязательным декларативный runtime. Дополнительный QuickJS потребует доказательства изоляции процесса и внешнего контроля ресурсов. |

## Матрица и Skills applied

- test-driven-development. Сначала добавлен `tests/AgentOAuthTest.java`. До реализации JVM-компиляция упала с отсутствующими классами. Затем тест провёл реальный HTTP callback и проверил штатную регистрацию, отказ, разные контексты и точный redirect URI.
- property-based-testing. 128 сгенерированных чужих state отвергаются. Отдельно проверены дубликаты параметров и подмена выданного client ID.
- differential-review. Проверены OS-границы loopback, системного браузера, Keystore, SAF и WebView. Проверки подписи, ротации credentials и выхода не должны переводить неподтверждённый профиль в активный. Задача не может передать модели содержимое файла или выбить разрешение на новую папку. Решения по платным списаниям остаются в официальном ChatGPT.
- frontend-design и impeccable-text-review. Рассмотрены отдельная страница с постоянной панелью и рабочая область с раскрываемыми аккаунтом/доступом. Выбран второй подход для первого Android PR. Он оставляет одну основную задачу и показывает фактические действия ниже ввода.
- verification-before-completion. Локально выполнены `javac --release 17` для OAuth и Android-источников, сетевой Loopback JVM тест, `node --test tests/*.mjs`, `python3 -m unittest discover -s tests -p 'test_*.py'` и проверка diff. Android instrumentation отдельно проверяет синтетические подписанные ID tokens, Keystore и завершение SSE. Живой SIWC пока требует телефона и разрешения плана.

## Ворота полного релиза

Нужны независимый Linux runtime с Secret Service, инструменты чтения/записи/перемещения и LinkUp, Accessibility с проверкой реальных окон и постусловий, библиотека сценариев, офлайн runtime и расписания, журнал и восстановление задач, A6 OS доказательство, S1–S5 и физический WIP тест. Для живой Android проверки установите проверяемую сборку на тестовый телефон, выключите ПК, откройте «Агент», завершите официальный вход и разрешите план. Создайте тестовую папку с синтетическим именем, выберите её через SAF и разрешите передачу имён на одну задачу. Запросите файл по части имени. Сравните результат с фактическим содержимым папки, затем отзовите доступ и повторите. Проверьте другой аккаунт, обновление токена, лимит, выход и отказ от согласия. В CI передаются только синтетические данные.
