# Публікація «Блокнота W3ir» у Google Play

Пакет `com.w3ir.notepad`. Матеріали підготовлено 5 грудня 2026 для версії **2.4.3 (22)**.
Шлях такий самий, як у BookVoices (див. [bookvoices-app/docs/play-store](https://github.com/ech2corrosionrrd/bookvoices-app/tree/main/docs/play-store)).

## Що лежить у цій теці

| Файл | Для чого |
|---|---|
| `listing-2.4.3-all-languages.md` | Назва, короткий і повний опис, «Що нового» — 7 мов. Ліміти перевіряє `python scripts/play-listing.py` |
| `../../fastlane/metadata/android/<мова>/` | Ті самі тексти у форматі fastlane (знадобляться й для F-Droid). Оновлення: `python scripts/play-listing.py --write` |
| `privacy-policy-en.md`, `privacy-policy-uk.md` | Політика конфіденційності, публічно: https://github.com/ech2corrosionrrd/w3ir-notepad-app/blob/main/docs/play-store/privacy-policy-en.md |
| `icon-512.png` | Значок для сторінки |
| `feature-graphic-1024x500.png` | Банер. Перегенерувати: `python scripts/generate_feature_graphic.py` |
| `screenshots/<мова>/` | По 6 кадрів 1080×2160 на кожну з 7 мов |

## Скріншоти

Порядок у Console: `01-list-classic` → `02-checklist-view` → `03-list-lcd` → `04-checklist-lcd` →
`05-list-amoled` → `06-settings`.

Як знято (5.12.2026): емулятор `SF_Shots` (API 35), запущений з `-read-only` (стан AVD для SoundFlow
не змінено), `wm size 1080x2160`, демо-режим статус-бару (9:41, повна батарея, Wi-Fi), debug-збірка 2.4.3,
шрифт «Ретро-піксельний». 8 демо-нотаток мовою кадру засіяно в базу через `run-as … sqlite3`
(закріплені чеклісти, щотижневе й щорічне нагадування, теги, кольорові мітки); тема — через
`shared_prefs/w3ir_prefs.xml`; мова — `cmd locale set-app-locales`; 12h-формат лише для en-US.
Приватних нотаток на кадрах немає (їх не засіяти без ключа Keystore).

Пастка з BookVoices: у Console завантажувати кадри по одному з паузою, інакше порядок плутається.

## Збірка AAB

```powershell
.\gradlew.bat :app:bundleRelease
# app\build\outputs\bundle\release\app-release.aab
```

Перевірено 5.12.2026: AAB 2,1 МБ, підписаний постійним ключем `CN=W3ir Notepad`
(SHA-256 `C7:78:51:16:…:E7:35:0E:69`, той самий, що в APK на GitHub), усередині R8 mapping
(Console підхопить його для деобфускації) і baseline profile.

**Play App Signing:** при створенні додатку вибрати «Використати власний ключ» і завантажити
`w3ir-release.jks` через PEPK (як у BookVoices). Тоді APK з GitHub і версія з Play оновлюються одне
поверх одного. Якщо віддати ключ Google, у Play буде інший підпис і перехід APK ↔ Play
вимагатиме перевстановлення.

## Play Console — чекліст і відповіді

- [ ] Створити додаток: назва «W3ir Notepad», мова за замовчуванням — English (United States),
      «Додаток», «Безкоштовний»
- [ ] Play App Signing — власний ключ (див. вище)
- [ ] Закрите тестування: AAB 22 (2.4.3). **Новий особистий акаунт:** 12 тестувальників
      протягом 14 днів перед доступом до production (як у BookVoices/SoundFlow)
- [ ] **Privacy policy URL** — https://github.com/ech2corrosionrrd/w3ir-notepad-app/blob/main/docs/play-store/privacy-policy-en.md
      (публічне дзеркало; URL приватного `w3ir-notepad` віддає 404)
- [ ] **Сторінка:** тексти з `listing-2.4.3-all-languages.md` для en-US, uk, pl-PL, de-DE, es-ES,
      fr-FR, pt-BR; значок, банер, по 6 скріншотів на мову
- [ ] **Категорія:** «Продуктивність». Теги: Notes, Productivity. Email — контактна пошта автора
- [ ] **Доступ до додатку:** усі функції доступні без входу (облікового запису немає)
- [ ] **Реклама:** не містить
- [ ] **Рейтинг вмісту (IARC):** категорія «Утиліта, продуктивність…»; на всі питання — «Ні»
      (немає насильства, спілкування користувачів, обміну геоданими, покупок, азартних ігор)
- [ ] **Цільова аудиторія:** 18+ (простіше, без вимог Families; так само в BookVoices)
- [ ] **Безпека даних (Data safety):**
      - Чи збирає або передає додаток дані користувачів? — **Ні**
      - (Шифрування під час передавання й видалення даних не питають, якщо відповідь «Ні»)
      - Підстава: немає дозволу `INTERNET`; експорт і «Поділитися» відбуваються лише з дії
        користувача в обраний ним додаток чи файл — Google не вважає це збором
- [ ] **Рекламний ідентифікатор:** не використовується (`AD_ID` у злитому маніфесті немає)
- [ ] **Держустанови / фінансові функції / здоров'я / новини:** ні
- [ ] **Точні будильники:** `SCHEDULE_EXACT_ALARM` декларації не потребує (дозвіл видає користувач);
      `USE_EXACT_ALARM` не використовується
- [ ] Країни: усі

## Дозволи в злитому маніфесті release (5.12.2026)

`POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM`, `USE_BIOMETRIC`,
`USE_FINGERPRINT` (з androidx.biometric) і внутрішній `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
Немає: `INTERNET`, `AD_ID`, сховища, мікрофона, камери, контактів, геолокації. Усе це відображено
в політиці конфіденційності.
