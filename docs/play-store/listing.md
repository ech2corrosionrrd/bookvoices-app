# Google Play — тексти listing (BookVoices, `:app`)

Чернетки для Play Console. Скріншоти знімаються вручну на телефоні.

Редакція 16 жовтня 2026: тексти оновлено під 1.14.0 (ZIP, ID3/CUE, нічний таймер, закладка зі шторки, пошук, великий шрифт); скріншоти — нові, у `screenshots/v1.14-en` і `v1.14-uk`.

Редакція 12 жовтня 2026: за порадами звіту Testers Community (лист від 1 жовтня) —
ключові слова в описі, список можливостей, головні сценарії в першому абзаці.
Що з того звіту взято, а що відхилено свідомо — у розділі «Поради тестування» внизу.

Ліміти Play: назва 30, короткий опис 80, повний опис 4000 символів.

## Назва (30 символів)

`BookVoices`; 23 грудня 2026 нові назви 7 мовами надіслано на перевірку — [`listing-1.19-all-languages.md`](listing-1.19-all-languages.md).

Варіант із ключовим словом у назві: `BookVoices: Audiobook Player` (28). Назва впливає
на пошук найсильніше; беріть цей варіант, якщо не заважає впізнаваності бренду.
Назву в Console можна змінити без нового AAB.

## Короткий опис (80 символів)

**UK:** Плеєр аудіокниг для ваших файлів: M4B, MP3, закладки, таймер сну. Без реклами. (78)  
**EN:** Audiobook player for your own files: M4B, MP3, bookmarks, sleep timer. No ads. (78)

## Повний опис

### Українська

BookVoices — **плеєр аудіокниг для вашої власної колекції**. Додайте теку з mp3, m4b, ogg чи flac — і слухайте з того місця, де зупинилися. Без акаунта, без реклами, без підписки; файли лишаються на вашому телефоні.

**Слухання**
• Формати mp3, m4b, ogg, flac, opus; глави з m4b, ID3 і CUE та вкладені теки CD1/CD2
• Продовження з того ж місця, розумне відмотування після паузи
• Швидкість відтворення, перемотування, жести кнопки гарнітури (за бажанням)
• Таймер сну: хвилини, до кінця глави чи книги, струсіть, щоб продовжити; нічний таймер за розкладом вмикається сам
• Закладка одним дотиком зі шторки сповіщень; нотатки до закладок і пошук по них
• Продовження після повернення навушників (за бажанням)
• Черга «далі» для кількох книг поспіль
• Фонове відтворення, віджет на головному екрані, керування зі шторки й екрана блокування

**Бібліотека**
• Полиця з обкладинками, пошуком, тегами, серіями та закріпленням улюблених
• Сітка або компактний список — зручно навіть для сотні книг
• Імпорт теки, окремих файлів чи ZIP-архіву з аудіокнигою
• Розпізнавання «Автор — Назва» з імен тек, екран автора
• Швидкий пошук за кількома словами: незалежно від регістру, діакритики й апострофів
• Автоматично додає нові книги з вказаних вами тек
• Позначає книги, чиї файли зникли

**Статистика й дані**
• Історія прослуховування з графіком за тиждень, місяць або рік
• Резервна копія прогресу в JSON або на ваш сервер WebDAV
• Експорт каталогу й закладок у Markdown

**Зручність**
• Теми «Ніч», «Папір» і справжній чорний OLED
• Великий шрифт і планшети: інтерфейс не ламається
• 7 мов інтерфейсу: українська, English, Polski, Deutsch, Español, Français, Português (Brasil)

**Приватність.** Жодної аналітики, трекерів і реєстрації. Застосунок працює без мережі; мережа потрібна лише якщо ви самі ввімкнете резервну копію WebDAV.

**BookVoices Pro** — одноразова покупка, без підписки: пропуск тиші та пауз, апаратний Volume Boost (+6 dB), голосовий еквалайзер із корекцією тону, автозакладка при розриві Bluetooth, список персонажів книги. Усе інше безкоштовне й без реклами.

BookVoices не продає і не стримить книги: він грає ті, що вже є у вас.

### English

BookVoices is an **audiobook player for your own collection**. Add a folder of mp3, m4b, ogg or flac files and pick up exactly where you left off. No account, no ads, no subscription; your files stay on your phone.

**Listening**
• mp3, m4b, ogg, flac and opus; chapters from m4b, ID3 and CUE, and nested CD1/CD2 folders
• Resume where you stopped, smart rewind after a pause
• Playback speed, skip controls, optional headset button gestures
• Sleep timer: minutes, end of chapter or book, shake to extend; a night schedule starts it for you
• One-tap bookmark from the notification shade; notes on bookmarks and search across them
• Resume after your headphones reconnect (optional)
• Up Next queue for back-to-back books
• Background playback, home-screen widget, lock-screen and notification controls

**Library**
• Shelf with covers, search, tags, series and pinned favorites
• Grid or compact list view, comfortable even with a hundred books
• Import a folder, single files or a ZIP archive with an audiobook
• Parses "Author - Title" from folder names, with an author screen
• Fast multi-word search that ignores case, diacritics and apostrophes
• Automatically picks up new books from folders you choose
• Flags books whose files went missing

**Stats and data**
• Listening history with week, month and year charts
• Progress backup to JSON or to your own WebDAV server
• Export your catalog and bookmarks as Markdown

**Comfort**
• Night, Paper and true-black OLED themes
• Large-font and tablet friendly layouts
• 7 interface languages: English, Українська, Polski, Deutsch, Español, Français, Português (Brasil)

**Privacy.** No analytics, no trackers, no sign-up. The app works offline; the network is used only if you turn on WebDAV backup yourself.

**BookVoices Pro** is a one-time purchase, no subscription: silence and pause skipping, hardware Volume Boost (+6 dB), voice equalizer with pitch correction, auto-bookmark on Bluetooth disconnect, and per-book character lists. Everything else is free, with no ads.

BookVoices doesn't sell or stream books: it plays the ones you already own.

## Категорія

Books & Reference (або Music & Audio)

## Data safety (відповіді)

| Питання | Відповідь |
|---|---|
| Збираєте дані? | Ні (або «No data collected») |
| In-app purchases | Так — одна опційна покупка, BookVoices Pro Lifetime; базове слухання безкоштовне |
| Дані передаються третім сторонам? | Ні |
| Дані шифруються в транзиті? | Лише якщо користувач увімкнув HTTPS WebDAV (опційно) |
| Можна видалити дані? | Так — видалення застосунку або книг у застосунку |

## Скріншоти (мінімум 2, рекомендовано 6–8)

У Play скріншоти теж працюють як опис: на кожному — один короткий підпис
(2–4 слова) зверху, наприклад «Слухайте з того ж місця».

1. Полиця (сітка книг) — «Уся колекція на одній полиці»
2. Плеєр — «Закладки, швидкість, таймер сну»
3. Історія з графіком (тиждень / місяць / рік) — «Скільки ви слухаєте»
4. Закладки + експорт Markdown
5. Налаштування (теми / мови) — «7 мов, тема OLED»
6. Екран циклу (серії) або книги з серією

Розмір: телефон, портрет, без статус-бару з часом 9:41 (не обовʼязково).

## Графічні активи

- Іконка: `app/src/main/res/mipmap-*` (вже в проєкті)
- Feature graphic: `feature-graphic-1024x500.png` у цій теці

## Поради тестування (звіт Testers Community, 1 жовтня 2026)

Звіт загальний, шаблонний, реальних збоїв не знайшов; користь від нього лише в порадах.

| Порада | Рішення |
|---|---|
| ASO: більше тексту й ключових слів | **Зроблено** у цій редакції: слова audiobook player, m4b, mp3, bookmarks, sleep timer, offline, no ads; списки замість суцільного тексту |
| Покроковий вступ для нових користувачів | Відкладено до перших відгуків із production; код, не текст |
| Кнопка «Оцінити застосунок» | У план наступного випуску (відкрити сторінку Play) |
| Кнопка «Поділитися застосунком» | У план, малий пріоритет |
| Вхід через Google | **Відхилено**: суперечить «без акаунта» |
| Аналітика | **Відхилено**: суперечить Data safety («Дані не збираються») |

## Чого в описі свідомо немає

- **Android Auto** — у авто не перевірено, обкладинки й смужка прослуханого в списках
  не малюються (див. `TESTING.md`). Додати згадку, коли перевіримо.
- **Wear OS** — не перевірено на годиннику.
- Ціни Pro в тексті немає: її показує Play, і вона залежить від країни.

## Під 1.16.0 (чернетка, не опубліковано)

Готові повні тексти під 1.16.0 усіма 7 мовами (en-US, uk і нові pl, de, es, fr, pt-BR) разом із
«Що нового» — [`listing-1.16-all-languages.md`](listing-1.16-all-languages.md); довжини перевіряє
`check-listing-lengths.py`.

Підготовлено 8 листопада 2026. Вносити в Console лише разом із випуском 1.16.0 (див.
[`release-notes-1.16.0.md`](release-notes-1.16.0.md)): поки він не вийшов, опис має відповідати 1.14.0.

Чинний опис лишається, зміни такі (рядки замінюють однойменні в розділах «Бібліотека» та «Статистика й дані»):

**UK**
- «Резервна копія прогресу в JSON або на ваш сервер WebDAV» → «Резервна копія прогресу в JSON або на ваш сервер WebDAV; синхронізація між телефоном і планшетом без дублікатів книг»
- «Експорт каталогу й закладок у Markdown» → «Експорт каталогу, закладок і конспекту окремої книги в Markdown»
- «Імпорт теки, окремих файлів чи ZIP-архіву з аудіокнигою» → «Імпорт теки, окремих файлів чи ZIP-архіву (його можна відкрити просто з файлового менеджера); власна обкладинка»

**EN**
- "Progress backup to JSON or to your own WebDAV server" → "Progress backup to JSON or to your own WebDAV server; sync between phone and tablet without duplicate books"
- "Export your catalog and bookmarks as Markdown" → "Export your catalog, bookmarks and a per-book summary as Markdown"
- "Import a folder, single files or a ZIP archive with an audiobook" → "Import a folder, single files or a ZIP archive (open it straight from your file manager); set your own cover"

Рахунок символів: повний опис ≤ 4000 (зараз із запасом). Згадку про Android Auto й далі не додавати, поки він не
перевірений у машині; а в «Що нового» наступного випуску не писати «обкладинки в Android Auto» (у 1.14.0 так
написано, хоча сітка обкладинок в Auto не малюється).
