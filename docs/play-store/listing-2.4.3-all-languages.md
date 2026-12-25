# Сторінка Google Play — 2.4.8, усі 7 мов

Ліміти Play: назва ≤ 30, короткий опис ≤ 80, повний ≤ 4000, «Що нового» ≤ 500 символів.
Перевірка: `python scripts/play-listing.py` (з `--write` — ще й оновлює fastlane).
Ці ж тексти лежать у `fastlane/metadata/android/<мова>/` (генерує `python scripts/play-listing.py --write`).

Звертання: de — «Sie», fr — «vous», es — «usted» (як в інтерфейсі).

## en-US

**Title:** W3ir Notepad: Offline Notes

**Short:** Retro plain-text notepad: instant, offline, encrypted private notes, no ads.

```text
W3ir Notepad is a fast, quiet notepad inspired by the classic feature phones of the 2000s. It opens straight to your notes, keeps everything as plain text and works completely offline.

NO INTERNET, NO ADS, NO TRACKING
The app does not even have the internet permission. No account, no ads, no analytics. Your notes stay on your phone.

WRITE WITHOUT FRICTION
• Instant start, no splash screen
• The first line becomes the title, no separate title field
• Autosave as you type, Undo/Redo, find and replace
• Character and word counter, insert date and time
• Checklists with [ ] / [x] that continue on Enter, plus Uncheck all and Move checked to bottom
• Inline #tag suggestions as you type
• Voice input into text, without the microphone permission
• Paste always arrives as plain text

ORGANIZE SIMPLY
• Pin important notes to the top, duplicate notes as templates
• #tags, color labels and an “☐ Open tasks” checklist filter
• Instant search by text, #tag or date (e.g. 3.12 or 3.12.2026) with highlighted matches
• Multi-select: pin, color, share or delete many notes at once, with Undo
• Trash keeps deleted notes for 30 days

PROTECT WHAT MATTERS
• Private notes encrypted with AES-256-GCM (key in Android Keystore)
• App lock with fingerprint or PIN, auto-lock after a timeout you choose
• Private text never shows in the list, search, widget or notifications
• Screenshots of protected content are blocked

BACK UP WITHOUT A CLOUD
• Encrypted .w3ir backup with your own password (tap a .w3ir file to restore)
• Automatic encrypted backup to a folder you choose, keeping the last 3–20 copies
• Export and import .txt, ZIP and JSON; the format is detected automatically
• A failed backup is never silent: you see the reason in the app

REMINDERS
• One-time or repeating: daily, weekly, monthly, yearly (birthdays, anniversaries); snooze for 15 min, 1 h or tomorrow right from the notification
• 31st becomes the last day of short months, Feb 29 becomes Feb 28; time is kept across daylight saving changes
• Reminders return after a reboot or a time zone change

RETRO LOOK
• Themes: Classic light, Monochrome LCD (green-gray screen), AMOLED Black, or follow the system
• Fonts: pixel retro font, monospace or system
• Optional soft keys at the bottom, like on a classic phone
• Reconfigurable home-screen widget showing a chosen note

MORE
• Share text from any app into a new note or append to an existing one, or pick “To W3ir note” on selected text
• Links, phone numbers and emails are clickable in View mode
• Shortcuts on the app icon: New note, Dictate note
• 7 languages: English, Ukrainian, Polish, German, Spanish, French, Portuguese (Brazil)
• Built-in Help explains every feature and how protection works

Small (about 1.1 MB), Android 8.0 and newer.
```

```text
• Reusable checklists: uncheck all items or move checked items to the bottom in one tap
• Inline #tag suggestions while typing, note duplication, and direct opening of .w3ir backups
• Reconfigurable home-screen widget with ☐/☑ checkboxes and automatic day/night theme
• Smaller APK (locale resource trimming, F-Droid-clean build) and stability refinements
```

## uk

**Title:** Блокнот W3ir: офлайн-нотатки

**Short:** Ретро-блокнот із чистим текстом: миттєвий, офлайн, шифрування, без реклами.

```text
Блокнот W3ir — швидкий і тихий записник у дусі класичних кнопкових телефонів 2000-х. Він відкривається одразу на список нотаток, зберігає все як чистий текст і працює повністю офлайн.

БЕЗ ІНТЕРНЕТУ, РЕКЛАМИ Й СТЕЖЕННЯ
У додатку навіть немає дозволу на інтернет. Ні облікового запису, ні реклами, ні аналітики. Ваші нотатки лишаються на телефоні.

ПИШІТЬ БЕЗ ЗАЙВОГО
• Миттєвий запуск без заставки
• Перший рядок стає заголовком, окреме поле не потрібне
• Автозбереження під час набору, Undo/Redo, пошук і заміна
• Лічильник символів і слів, вставка дати й часу
• Чеклісти [ ] / [x], що продовжуються по Enter, «Зняти всі позначки» та «Виконані пункти вниз»
• Підказка наявних #тегів під час набору
• Голосовий ввід у текст без дозволу на мікрофон
• Вставка завжди без форматування

ПРОСТА ОРГАНІЗАЦІЯ
• Закріплення важливих нотаток угорі, дублювання нотаток-шаблонів
• #теги, кольорові мітки та фільтр чеклістів «☐ Незакриті»
• Миттєвий пошук за текстом, #тегом або датою (3.12, 3.12.2026) із підсвіченими збігами
• Множинний вибір: закріпити, позначити кольором, надіслати чи видалити кілька нотаток разом, з Undo
• Кошик зберігає видалене 30 днів

ЗАХИСТ ВАЖЛИВОГО
• Приватні нотатки зашифровано AES-256-GCM (ключ в Android Keystore)
• Блокування відбитком пальця або PIN, автоблокування після обраного таймауту
• Текст приватних нотаток не видно у списку, пошуку, віджеті й сповіщеннях
• Знімки екрана захищеного вмісту заборонено

БЕКАП БЕЗ ХМАРИ
• Зашифрований бекап .w3ir із вашим паролем (відкривається прямим натисканням файлу)
• Автоматичний зашифрований бекап у вибрану папку з останніми 3–20 копіями
• Експорт та імпорт .txt, ZIP і JSON, формат визначається автоматично
• Збій бекапу ніколи не буває тихим: додаток показує причину

НАГАДУВАННЯ
• Одноразові або повторювані: щодня, щотижня, щомісяця, щороку (дні народження, річниці); відкладення на 15 хв, 1 год або до завтра прямо зі сповіщення
• 31-ше стає останнім днем короткого місяця, 29 лютого — 28 лютого; час не зсувається при переході на літній/зимовий час
• Нагадування відновлюються після перезавантаження й зміни часового поясу

РЕТРО-ВИГЛЯД
• Теми: Класична світла, Монохромна LCD (зеленувато-сірий екран), AMOLED Black або як у системі
• Шрифти: піксельний ретро, моноширинний або системний
• Софт-клавіші внизу за бажанням, як на кнопковому телефоні
• Переналаштовуваний віджет на робочому екрані з обраною нотаткою

А ТАКОЖ
• «Поділитися» в нову чи наявну нотатку, або «У нотатку W3ir» у меню виділеного тексту
• Посилання, номери й email клікабельні в режимі перегляду
• Ярлики на іконці: «Нова нотатка», «Продиктувати нотатку»
• 7 мов: українська, англійська, польська, німецька, іспанська, французька, португальська (Бразилія)
• Вбудована «Довідка» пояснює кожну функцію й те, як працює захист

Невеликий (близько 1,1 МБ), Android 8.0 і новіші.
```

```text
• Багаторазові чеклісти: зняти всі позначки або перемістити виконані пункти вниз в один дотик
• Підказка наявних #тегів при наборі, створення копії нотатки та пряме відкриття бекапів .w3ir
• Віджет із позначками ☐/☑, зміною нотатки по затисканню й автоперемиканням нічної теми
• Менший розмір APK та покращення стабільності й захисту сповіщень
```

## pl-PL

**Title:** Notatnik W3ir: notatki offline

**Short:** Retro notatnik z czystym tekstem: szybki, offline, szyfrowanie, bez reklam.

```text
Notatnik W3ir to szybki, spokojny notatnik inspirowany klasycznymi telefonami komórkowymi z lat 2000. Otwiera się od razu na liście notatek, przechowuje wszystko jako czysty tekst i działa całkowicie offline.

BEZ INTERNETU, REKLAM I ŚLEDZENIA
Aplikacja nie ma nawet uprawnienia do internetu. Bez konta, bez reklam, bez analityki. Twoje notatki zostają w telefonie.

PISZ BEZ PRZESZKÓD
• Błyskawiczny start bez ekranu powitalnego
• Pierwszy wiersz staje się tytułem, bez osobnego pola
• Autozapis podczas pisania, Cofnij/Ponów, znajdź i zamień
• Licznik znaków i słów, wstawianie daty i godziny
• Listy kontrolne [ ] / [x] z kontynuacją po Enter, odznaczaniem wszystkich i przenoszeniem zaznaczonych na dół
• Podpowiedzi istniejących #tagów podczas pisania
• Dyktowanie do tekstu bez uprawnienia do mikrofonu
• Wklejanie zawsze jako czysty tekst

PROSTA ORGANIZACJA
• Przypinanie ważnych notatek na górze i duplikowanie szablonów
• #tagi, kolorowe etykiety i filtr „☐ Otwarte zadania”
• Natychmiastowe wyszukiwanie tekstu, #tagu lub daty (3.12, 3.12.2026) z podświetleniem
• Zaznaczanie wielu: przypnij, oznacz kolorem, udostępnij lub usuń kilka notatek naraz, z Cofnij
• Kosz przechowuje usunięte notatki przez 30 dni

OCHRONA TEGO, CO WAŻNE
• Prywatne notatki szyfrowane AES-256-GCM (klucz w Android Keystore)
• Blokada odciskiem palca lub PIN-em, automatyczna blokada po wybranym czasie
• Tekst prywatnych notatek nie pojawia się na liście, w wyszukiwaniu, widżecie ani powiadomieniach
• Zrzuty ekranu chronionej treści są zablokowane

KOPIA ZAPASOWA BEZ CHMURY
• Szyfrowana kopia .w3ir z Twoim hasłem (otwierana bezpośrednio z menedżera plików)
• Automatyczna szyfrowana kopia do wybranego folderu, z ostatnimi 3–20 kopiami
• Eksport i import .txt, ZIP i JSON, format rozpoznawany automatycznie
• Nieudana kopia nigdy nie przechodzi bez echa: aplikacja pokazuje przyczynę

PRZYPOMNIENIA
• Jednorazowe lub cykliczne: codziennie, co tydzień, co miesiąc, co rok (urodziny, rocznice); odkładanie o 15 min, 1 godz. lub do jutra z powiadomienia
• 31. dzień staje się ostatnim dniem krótszego miesiąca, 29 lutego — 28 lutego; godzina nie przesuwa się przy zmianie czasu
• Przypomnienia wracają po ponownym uruchomieniu i zmianie strefy czasowej

WYGLĄD RETRO
• Motywy: Klasyczny jasny, Monochromatyczny LCD (zielonoszary ekran), AMOLED Black lub jak w systemie
• Czcionki: pikselowa retro, o stałej szerokości lub systemowa
• Opcjonalne klawisze funkcyjne na dole, jak w klasycznym telefonie
• Widżet na ekranie głównym z łatwą zmianą wybranej notatki

A TAKŻE
• Udostępnij tekst do nowej lub istniejącej notatki albo wybierz „Do notatki W3ir” na zaznaczonym tekście
• Linki, numery telefonów i e-maile są klikalne w trybie podglądu
• Skróty na ikonie: Nowa notatka, Podyktuj notatkę
• 7 języków: angielski, ukraiński, polski, niemiecki, hiszpański, francuski, portugalski (Brazylia)
• Wbudowana Pomoc wyjaśnia każdą funkcję i działanie ochrony

Mała (około 1,1 MB), Android 8.0 i nowsze.
```

```text
• Listy wielokrotnego użytku: odznacz wszystkie punkty lub przenieś zaznaczone na dół
• Podpowiedzi #tagów podczas pisania, duplikowanie notatek i otwieranie plików .w3ir dotknięciem
• Widżet ze znakami ☐/☑, zmianą notatki po przytrzymaniu i automatycznym motywem nocnym
• Mniejszy rozmiar APK oraz ulepszenia stabilności i ochrony powiadomień
```

## de-DE

**Title:** W3ir Notizblock: Offline

**Short:** Retro-Notizblock für reinen Text: sofort, offline, verschlüsselt, ohne Werbung.

```text
W3ir Notizblock ist ein schneller, ruhiger Notizblock im Stil klassischer Tastenhandys der 2000er. Er öffnet direkt Ihre Notizenliste, speichert alles als reinen Text und funktioniert komplett offline.

KEIN INTERNET, KEINE WERBUNG, KEIN TRACKING
Die App hat nicht einmal die Internetberechtigung. Kein Konto, keine Werbung, keine Analyse. Ihre Notizen bleiben auf Ihrem Telefon.

SCHREIBEN OHNE UMWEGE
• Sofortiger Start ohne Begrüßungsbildschirm
• Die erste Zeile wird zum Titel, kein eigenes Titelfeld
• Automatisches Speichern beim Tippen, Rückgängig/Wiederholen, Suchen und Ersetzen
• Zeichen- und Wortzähler, Datum und Uhrzeit einfügen
• Checklisten mit [ ] / [x], Fortsetzung per Enter sowie „Alle abwählen“ und „Erledigte nach unten“
• Vorschläge vorhandener #Tags beim Tippen
• Spracheingabe als Text, ohne Mikrofonberechtigung
• Einfügen immer als reiner Text

EINFACH ORGANISIEREN
• Wichtige Notizen oben anheften und Vorlagen duplizieren
• #Tags, Farbmarkierungen und Filter „☐ Offene Aufgaben“
• Sofortsuche nach Text, #Tag oder Datum (3.12, 3.12.2026) mit hervorgehobenen Treffern
• Mehrfachauswahl: mehrere Notizen gemeinsam anheften, markieren, teilen oder löschen, mit Rückgängig
• Der Papierkorb bewahrt Gelöschtes 30 Tage auf

SCHUTZ FÜR WICHTIGES
• Private Notizen mit AES-256-GCM verschlüsselt (Schlüssel im Android Keystore)
• App-Sperre per Fingerabdruck oder PIN, automatische Sperre nach einer Zeit Ihrer Wahl
• Privater Text erscheint nie in Liste, Suche, Widget oder Benachrichtigungen
• Screenshots geschützter Inhalte sind gesperrt

SICHERUNG OHNE CLOUD
• Verschlüsselte .w3ir-Sicherung mit Ihrem Passwort (direkt per Antippen wiederherstellbar)
• Automatische verschlüsselte Sicherung in einen Ordner Ihrer Wahl, die letzten 3–20 Kopien bleiben erhalten
• Export und Import von .txt, ZIP und JSON, das Format wird automatisch erkannt
• Eine fehlgeschlagene Sicherung bleibt nie unbemerkt: die App zeigt den Grund

ERINNERUNGEN
• Einmalig oder wiederkehrend: täglich, wöchentlich, monatlich, jährlich (Geburtstage, Jahrestage); um 15 Min., 1 Std. oder auf morgen verschiebbar
• Der 31. wird zum letzten Tag kürzerer Monate, der 29. Februar zum 28.; die Uhrzeit bleibt bei der Zeitumstellung gleich
• Erinnerungen kehren nach Neustart und Zeitzonenwechsel zurück

RETRO-LOOK
• Designs: Klassisch hell, Monochrom-LCD (grünlich-grauer Bildschirm), AMOLED Black oder wie im System
• Schriften: Pixel-Retro, Monospace oder System
• Optionale Softkeys unten, wie bei einem klassischen Tastenhandy
• Konfigurierbares Startbildschirm-Widget mit einer gewählten Notiz

AUSSERDEM
• Text in eine neue oder vorhandene Notiz teilen oder „In W3ir-Notiz“ im Textauswahlmenü wählen
• Links, Telefonnummern und E-Mails sind in der Ansicht anklickbar
• Verknüpfungen am App-Symbol: Neue Notiz, Notiz diktieren
• 7 Sprachen: Englisch, Ukrainisch, Polnisch, Deutsch, Spanisch, Französisch, Portugiesisch (Brasilien)
• Die integrierte Hilfe erklärt jede Funktion und wie der Schutz funktioniert

Klein (etwa 1,1 MB), ab Android 8.0.
```

```text
• Wiederverwendbare Checklisten: alle Punkte abwählen oder Erledigte nach unten verschieben
• #Tag-Vorschläge beim Tippen, Notizen duplizieren und .w3ir-Sicherungen direkt öffnen
• Widget mit ☐/☑-Kästchen, Notizwechsel per langem Drücken und automatischem Nachtmodus
• Kleinere APK-Größe sowie Verbesserungen bei Stabilität und Benachrichtigungsschutz
```

## es-ES

**Title:** Bloc de notas W3ir: offline

**Short:** Bloc de notas retro de texto plano: rápido, sin conexión, cifrado, sin anuncios.

```text
Bloc de notas W3ir es un bloc rápido y tranquilo inspirado en los teléfonos clásicos de teclas de los años 2000. Se abre directamente en su lista de notas, guarda todo como texto plano y funciona completamente sin conexión.

SIN INTERNET, SIN ANUNCIOS, SIN RASTREO
La aplicación ni siquiera tiene permiso de internet. Sin cuenta, sin anuncios, sin analíticas. Sus notas se quedan en su teléfono.

ESCRIBA SIN OBSTÁCULOS
• Inicio instantáneo, sin pantalla de bienvenida
• La primera línea se convierte en el título, sin campo aparte
• Guardado automático al escribir, Deshacer/Rehacer, buscar y reemplazar
• Contador de caracteres y palabras, insertar fecha y hora
• Listas de verificación [ ] / [x] con Enter, desmarcar todos y mover marcados al final
• Sugerencias de #etiquetas existentes al escribir
• Dictado a texto sin permiso de micrófono
• Al pegar, siempre texto plano

ORGANICE CON SENCILLEZ
• Fije las notas importantes arriba y duplique notas como plantillas
• #etiquetas, marcas de color y filtro «☐ Tareas abiertas»
• Búsqueda instantánea por texto, #etiqueta o fecha (3.12, 3.12.2026) con resaltado
• Selección múltiple: fije, coloree, comparta o elimine varias notas a la vez, con Deshacer
• La papelera guarda lo eliminado durante 30 días

PROTEJA LO IMPORTANTE
• Notas privadas cifradas con AES-256-GCM (clave en Android Keystore)
• Bloqueo con huella o PIN, bloqueo automático tras el tiempo que usted elija
• El texto privado nunca aparece en la lista, la búsqueda, el widget ni las notificaciones
• Las capturas de pantalla del contenido protegido están bloqueadas

COPIAS DE SEGURIDAD SIN NUBE
• Copia cifrada .w3ir con su contraseña (ábrala directamente con un toque)
• Copia cifrada automática en la carpeta que usted elija, conservando las últimas 3–20
• Exportar e importar .txt, ZIP y JSON; el formato se detecta automáticamente
• Un fallo de copia nunca pasa inadvertido: la aplicación muestra el motivo

RECORDATORIOS
• Únicos o periódicos: diarios, semanales, mensuales, anuales (cumpleaños, aniversarios); pospóngalos 15 min, 1 h o hasta mañana desde la notificación
• El día 31 pasa al último día de los meses cortos y el 29 de febrero al 28; la hora se mantiene con el cambio de horario
• Los recordatorios vuelven tras reiniciar o cambiar de zona horaria

ESTILO RETRO
• Temas: Clásico claro, LCD monocromo (pantalla gris verdosa), AMOLED Black o como el sistema
• Fuentes: píxel retro, monoespaciada o del sistema
• Teclas de función opcionales abajo, como en un teléfono clásico
• Widget reconfigurable en la pantalla de inicio con la nota que elija

ADEMÁS
• Comparta texto a una nota nueva o al final de una existente, o elija «A nota de W3ir» al seleccionar texto
• Enlaces, teléfonos y correos son pulsables en modo Ver
• Accesos directos en el icono: Nota nueva, Dictar nota
• 7 idiomas: inglés, ucraniano, polaco, alemán, español, francés, portugués (Brasil)
• La Ayuda integrada explica cada función y cómo funciona la protección

Pequeña (unos 1,1 MB), Android 8.0 o posterior.
```

```text
• Listas reutilizables: desmarcar todos los puntos o mover los marcados al final
• Sugerencias de #etiquetas al escribir, duplicar notas y abrir copias .w3ir con un toque
• Widget con casillas ☐/☑, cambio de nota manteniendo pulsado y modo nocturno automático
• Menor tamaño de APK y mejoras de estabilidad y protección de notificaciones
```

## fr-FR

**Title:** Bloc-notes W3ir hors ligne

**Short:** Bloc-notes rétro en texte brut : instantané, hors ligne, chiffré, sans pub.

```text
Bloc-notes W3ir est un bloc-notes rapide et discret inspiré des téléphones à touches des années 2000. Il s'ouvre directement sur vos notes, enregistre tout en texte brut et fonctionne entièrement hors ligne.

NI INTERNET, NI PUB, NI PISTAGE
L'application n'a même pas l'autorisation Internet. Pas de compte, pas de publicité, pas d'analyse. Vos notes restent sur votre téléphone.

ÉCRIVEZ SANS FRICTION
• Démarrage instantané, sans écran d'accueil
• La première ligne devient le titre, pas de champ séparé
• Enregistrement automatique pendant la saisie, Annuler/Rétablir, rechercher et remplacer
• Compteur de caractères et de mots, insertion de la date et de l'heure
• Listes de contrôle [ ] / [x] avec Entrée, tout décocher et déplacer les cochés en bas
• Suggestions des #tags existants pendant la saisie
• Dictée en texte, sans autorisation du micro
• Le collage arrive toujours en texte brut

ORGANISEZ SIMPLEMENT
• Épinglez les notes importantes en haut et dupliquez vos modèles
• #tags, repères de couleur et filtre « ☐ Tâches ouvertes »
• Recherche instantanée par texte, #tag ou date (3.12, 3.12.2026) avec surlignage
• Sélection multiple : épinglez, colorez, partagez ou supprimez plusieurs notes à la fois, avec Annuler
• La corbeille conserve les notes supprimées 30 jours

PROTÉGEZ L'ESSENTIEL
• Notes privées chiffrées en AES-256-GCM (clé dans Android Keystore)
• Verrouillage par empreinte ou PIN, verrouillage automatique après le délai de votre choix
• Le texte privé n'apparaît jamais dans la liste, la recherche, le widget ou les notifications
• Les captures d'écran du contenu protégé sont bloquées

SAUVEGARDE SANS CLOUD
• Sauvegarde chiffrée .w3ir avec votre mot de passe (ouvrable d'un simple toucher)
• Sauvegarde chiffrée automatique dans le dossier de votre choix, en gardant les 3 à 20 dernières
• Export et import .txt, ZIP et JSON ; le format est détecté automatiquement
• Un échec de sauvegarde n'est jamais silencieux : l'application en affiche la cause

RAPPELS
• Uniques ou récurrents : quotidiens, hebdomadaires, mensuels, annuels (anniversaires) ; report de 15 min, 1 h ou à demain depuis la notification
• Le 31 devient le dernier jour des mois courts, le 29 février le 28 ; l'heure reste la même au changement d'heure
• Les rappels reviennent après un redémarrage ou un changement de fuseau horaire

LOOK RÉTRO
• Thèmes : Classique clair, LCD monochrome (écran gris-vert), AMOLED Black ou comme le système
• Polices : pixel rétro, à chasse fixe ou système
• Touches programmables en bas, au choix, comme sur un téléphone classique
• Widget d'écran d'accueil reconfigurable avec la note de votre choix

ET AUSSI
• Partagez du texte vers une nouvelle note ou à la fin d'une existante, ou choisissez « Vers une note W3ir » sur du texte sélectionné
• Liens, numéros et e-mails sont cliquables en mode Lecture
• Raccourcis sur l'icône : Nouvelle note, Dicter une note
• 7 langues : anglais, ukrainien, polonais, allemand, espagnol, français, portugais (Brésil)
• L'aide intégrée explique chaque fonction et le fonctionnement de la protection

Légère (environ 1,1 Mo), Android 8.0 et versions ultérieures.
```

```text
• Listes réutilisables : tout décocher ou déplacer les éléments cochés en bas
• Suggestions de #tags à la saisie, duplication de note et ouverture directe des sauvegardes .w3ir
• Widget avec cases ☐/☑, changement de note par appui long et thème sombre automatique
• APK plus léger et améliorations de stabilité et de confidentialité des notifications
```

## pt-BR

**Title:** Bloco de notas W3ir offline

**Short:** Bloco de notas retrô de texto puro: rápido, offline, cifrado, sem anúncios.

```text
Bloco de notas W3ir é um bloco de notas rápido e tranquilo inspirado nos celulares clássicos de teclas dos anos 2000. Ele abre direto na sua lista de notas, guarda tudo como texto puro e funciona totalmente offline.

SEM INTERNET, SEM ANÚNCIOS, SEM RASTREAMENTO
O app nem tem permissão de internet. Sem conta, sem anúncios, sem análises. Suas notas ficam no seu celular.

ESCREVA SEM ATRITO
• Início instantâneo, sem tela de abertura
• A primeira linha vira o título, sem campo separado
• Salvamento automático enquanto você digita, Desfazer/Refazer, localizar e substituir
• Contador de caracteres e palavras, inserir data e hora
• Listas de verificação [ ] / [x] com Enter, desmarcar todos e mover marcados para o fim
• Sugestões de #tags existentes ao digitar
• Ditado em texto sem permissão de microfone
• Colar sempre como texto puro

ORGANIZE COM SIMPLICIDADE
• Fixe notas importantes no topo e duplique notas como modelos
• #tags, marcadores de cor e filtro “☐ Tarefas abertas”
• Busca instantânea por texto, #tag ou data (3.12, 3.12.2026) com destaque
• Seleção múltipla: fixe, colora, compartilhe ou exclua várias notas de uma vez, com Desfazer
• A lixeira guarda o que foi excluído por 30 dias

PROTEJA O QUE IMPORTA
• Notas privadas criptografadas com AES-256-GCM (chave no Android Keystore)
• Bloqueio por digital ou PIN, bloqueio automático após o tempo que você escolher
• O texto privado nunca aparece na lista, na busca, no widget ou nas notificações
• Capturas de tela do conteúdo protegido são bloqueadas

BACKUP SEM NUVEM
• Backup criptografado .w3ir com a sua senha (toque em um arquivo .w3ir para restaurar)
• Backup criptografado automático na pasta que você escolher, mantendo as últimas 3–20 cópias
• Exportar e importar .txt, ZIP e JSON; o formato é detectado automaticamente
• Uma falha de backup nunca passa despercebida: o app mostra o motivo

LEMBRETES
• Únicos ou recorrentes: diários, semanais, mensais, anuais (aniversários, datas especiais); adie por 15 min, 1 h ou até amanhã pela notificação
• O dia 31 vira o último dia dos meses curtos e 29 de fevereiro vira 28; o horário se mantém na mudança de horário de verão
• Os lembretes voltam após reiniciar ou mudar de fuso horário

VISUAL RETRÔ
• Temas: Clássico claro, LCD monocromático (tela verde-acinzentada), AMOLED Black ou como o sistema
• Fontes: pixel retrô, monoespaçada ou do sistema
• Teclas de função opcionais embaixo, como em um celular clássico
• Widget reconfigurável na tela inicial com a nota escolhida

E MAIS
• Compartilhe texto em uma nova nota ou no fim de uma existente, ou escolha “Para nota do W3ir” ao selecionar texto
• Links, telefones e e-mails são clicáveis no modo Ver
• Atalhos no ícone: Nova nota, Ditar nota
• 7 idiomas: inglês, ucraniano, polonês, alemão, espanhol, francês, português (Brasil)
• A Ajuda integrada explica cada recurso e como a proteção funciona

Pequeno (cerca de 1,1 MB), Android 8.0 ou superior.
```

```text
• Listas reutilizáveis: desmarcar todos os itens ou mover os marcados para o fim
• Sugestões de #tags ao digitar, duplicar notas e abrir backups .w3ir com um toque
• Widget com caixas ☐/☑, troca de nota com toque longo e tema escuro automático
• APK menor e melhorias de estabilidade e privacidade nas notificações
```
