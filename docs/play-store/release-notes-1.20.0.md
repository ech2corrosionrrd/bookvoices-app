# Примітки до випуску 1.20.0

**Підготовлено 23 грудня 2026.** AAB, APK і mapping (12000) — `rel/release-1.20.0/` (зібрано з `-PreleaseTag=v1.20.0`). Випуск 23 грудня — за прямою командою власника, раніше за план (2 січня 2027).

versionName `1.20.0`, versionCode **12000**. Схема Room **13** і формат копії **v5** — ті самі, що в 1.19.0, міграцій немає.
У production зараз 11900 (1.19.0), тож примітки — «зміни з 1.19.0».

## Що змінилося з 1.19.0

Подробиці — у [`CHANGELOG.md`](../../CHANGELOG.md), розділ «1.20.0».

- **Імпорт:** кілька цілих книг в одній теці — окремі книги; нова книга поруч не стає розділом; причина помилки замість «Імпорт не вдався».
- **Перший запуск:** «Вибрати папку» і «Вибрати файли» прямо на порожній полиці; пропозиція шукати нові книги в доданій теці.
- **Вигляд:** заголовок історії й підписи вкладок не обрізаються; німецькі рядки на «Sie».

## Поле «Примітки до випуску» в Play Console ← використовувати

```
<en-US>
Easier start: choose a folder or files right from the empty shelf. Several whole books in one folder, such as m4b files, are now added as separate books instead of one. After adding a folder with several books, the app offers to look for new ones there. If an import fails, you now see why: unsupported format, not enough space or an empty archive. Fixed: clipped titles and tab labels with large text.
</en-US>
<uk>
Простіший початок: папку чи файли можна вибрати просто з порожньої полиці. Кілька цілих книг в одній папці, наприклад m4b, тепер додаються окремо, а не однією книгою. Після додавання папки з кількома книгами застосунок запропонує шукати в ній нові. Якщо імпорт не вдався, видно причину: непідтримуваний формат, замало місця чи порожній архів. Виправлено обрізані заголовки й підписи вкладок із великим шрифтом.
</uk>
<pl-PL>
Łatwiejszy start: folder lub pliki wybierzesz od razu na pustej półce. Kilka całych książek w jednym folderze, np. pliki m4b, jest teraz dodawanych osobno, a nie jako jedna książka. Po dodaniu folderu z kilkoma książkami aplikacja zaproponuje szukanie w nim nowych. Gdy import się nie uda, widać przyczynę: nieobsługiwany format, brak miejsca lub puste archiwum. Naprawiono ucięte tytuły i nazwy kart przy dużej czcionce.
</pl-PL>
<de-DE>
Leichterer Einstieg: Ordner oder Dateien direkt im leeren Regal auswählen. Mehrere ganze Bücher in einem Ordner, etwa m4b-Dateien, werden jetzt getrennt statt als ein Buch hinzugefügt. Nach einem Ordner mit mehreren Büchern bietet die App an, dort nach neuen zu suchen. Schlägt ein Import fehl, sehen Sie den Grund: Format nicht unterstützt, zu wenig Speicher oder leeres Archiv. Behoben: abgeschnittene Titel und Tab-Namen bei großer Schrift.
</de-DE>
<es-ES>
Empezar es más fácil: elige una carpeta o archivos desde la estantería vacía. Varios libros completos en una carpeta, como archivos m4b, ahora se añaden por separado y no como uno solo. Tras añadir una carpeta con varios libros, la app propone buscar allí los nuevos. Si falla la importación, verás el motivo: formato no compatible, falta de espacio o archivo ZIP vacío. Corregidos los títulos y pestañas cortados con letra grande.
</es-ES>
<fr-FR>
Démarrage plus simple : choisissez un dossier ou des fichiers depuis l’étagère vide. Plusieurs livres entiers dans un dossier, comme des m4b, sont ajoutés séparément et non plus en un seul. Après l’ajout d’un dossier de plusieurs livres, l’appli propose d’y chercher les nouveaux. Si l’import échoue, la raison s’affiche : format non pris en charge, espace insuffisant ou archive vide. Corrigé : titres et onglets coupés en grands caractères.
</fr-FR>
<pt-BR>
Começar ficou mais fácil: escolha uma pasta ou arquivos direto na estante vazia. Vários livros inteiros em uma pasta, como arquivos m4b, agora são adicionados separadamente, e não como um só. Depois de adicionar uma pasta com vários livros, o app sugere procurar novos nela. Se a importação falhar, você vê o motivo: formato não compatível, pouco espaço ou arquivo ZIP vazio. Corrigidos títulos e abas cortados com letras grandes.
</pt-BR>
```

## Перевірка

```
python -X utf8 -c "import re;t=open('docs/play-store/release-notes-1.20.0.md',encoding='utf-8').read();[print(l,len(b.strip())) for l,b in re.findall(r'<([a-zA-Z-]+)>
(.*?)
</\1>',t,re.S)]"
```
