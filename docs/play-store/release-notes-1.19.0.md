# Примітки до випуску 1.19.0

**Підготовлено 19 грудня 2026.** AAB, APK і mapping (11900) — `rel/release-1.19.0/` (зібрано з `-PreleaseTag=v1.19.0`). Тег `v1.19.0` ще не створено.

versionName `1.19.0`, versionCode **11900**. Схема Room **13** (у production 1.18 — 12, міграція `MIGRATION_12_13`), формат копії **v5** (v1–v4 читаються).
У production зараз 11800 (1.18.0), тож примітки — «зміни з 1.18.0».

## Що змінилося з 1.18.0

Подробиці — у [`CHANGELOG.md`](../../CHANGELOG.md), розділ «1.19.0-dev».

- **Автоглави за паузами** (Pro, 7-ма функція): довгий файл без глав розбивається за паузами; скидання до початкових глав безкоштовне.
- **Вирівнювання гучності** між главами й книгами.
- **Розділи M4B** з Apple Books / iTunes (QuickTime).
- **Полиця й плеєр:** вкладка «Не почато», «Далі в циклі», «Перейти до часу», повзунок «розділ ↔ книга», дати й час слухання книги.
- **Дзвінок:** «Грати» під час розмови чекає її кінця.
- Резервна копія v5 і виправлення синхронізації назв розділів між пристроями (`chaptersRenamedAt`).

## Поле «Примітки до випуску» в Play Console ← використовувати

```
<en-US>
New: Pro "Auto chapters" splits a long file without chapters at pauses in the audio. Volume leveling between chapters and books. Chapters from Apple Books M4B files. A "Not started" tab, "Next in series", "Go to time", a chapter/whole-book slider, and start and finish dates with listening time per book. Pressing Play during a call now waits until the call ends. Backup format updated; older backups still restore.
</en-US>
<uk>
Нове: Pro «Автоглави» розбивають довгий файл без глав за паузами в звуці. Вирівнювання гучності між главами й книгами. Розділи з M4B з Apple Books. Вкладка «Не почато», «Далі в циклі», «Перейти до часу», повзунок «розділ ↔ уся книга», дати початку й завершення та час слухання книги. «Грати» під час дзвінка тепер чекає кінця розмови. Формат копії оновлено; старі копії відновлюються.
</uk>
<pl-PL>
Nowość: Pro „Autorozdziały” dzielą długi plik bez rozdziałów według pauz w nagraniu. Wyrównanie głośności między rozdziałami i książkami. Rozdziały z plików M4B z Apple Books. Zakładka „Nierozpoczęte”, „Dalej w cyklu”, „Przejdź do czasu”, suwak rozdział/cała książka oraz daty rozpoczęcia i ukończenia z czasem słuchania. „Odtwarzaj” podczas rozmowy czeka na jej koniec. Format kopii zaktualizowany; starsze kopie nadal się wczytają.
</pl-PL>
<de-DE>
Neu: Pro „Auto-Kapitel“ teilt eine lange Datei ohne Kapitel an Pausen im Ton. Lautstärkeangleichung zwischen Kapiteln und Büchern. Kapitel aus M4B-Dateien von Apple Books. Tab „Nicht begonnen“, „Weiter in der Reihe“, „Zu Zeit springen“, Regler Kapitel/ganzes Buch sowie Start- und Enddatum mit Hörzeit pro Buch. „Wiedergabe“ während eines Anrufs wartet bis zum Gesprächsende. Sicherungsformat aktualisiert; ältere Sicherungen lassen sich weiter wiederherstellen.
</de-DE>
<es-ES>
Novedades: Pro «Capítulos automáticos» divide un archivo largo sin capítulos según las pausas del audio. Nivelación de volumen entre capítulos y libros. Capítulos de archivos M4B de Apple Books. Pestaña «Sin empezar», «Siguiente de la serie», «Ir al tiempo», control capítulo/libro entero y fechas de inicio y fin con el tiempo de escucha. «Reproducir» durante una llamada espera a que termine. Formato de copia actualizado; las copias antiguas se restauran.
</es-ES>
<fr-FR>
Nouveau : Pro « Chapitres auto » découpe un long fichier sans chapitres selon les pauses du son. Égalisation du volume entre chapitres et livres. Chapitres des fichiers M4B d'Apple Books. Onglet « Non commencés », « Suite de la série », « Aller à l'heure », curseur chapitre/livre entier, dates de début et de fin avec temps d'écoute. « Lecture » pendant un appel attend la fin de l'appel. Format de sauvegarde mis à jour ; les anciennes sauvegardes se restaurent.
</fr-FR>
<pt-BR>
Novo: o Pro "Capítulos automáticos" divide um arquivo longo sem capítulos nas pausas do áudio. Nivelamento de volume entre capítulos e livros. Capítulos de arquivos M4B do Apple Books. Aba "Não iniciados", "Próximo da série", "Ir para o tempo", controle capítulo/livro inteiro e datas de início e fim com tempo de escuta. "Reproduzir" durante uma chamada espera o fim dela. Formato de backup atualizado; backups antigos continuam restaurando.
</pt-BR>
```

## Перевірка

```
python -X utf8 -c "import re;t=open('docs/play-store/release-notes-1.19.0.md',encoding='utf-8').read();[print(l,len(b.strip())) for l,b in re.findall(r'<([a-zA-Z-]+)>\n(.*?)\n</\1>',t,re.S)]"
```
