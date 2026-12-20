# Dziennik zmian – KTV PLAY

## 0.7.2 – 2026-12-20

- To samo co 0.7.2-test3, sprawdzone na Google TV Streamerze i Mi Boxie S.
- W porównaniu z 0.7.1: timeshift dla Enigmy2 (kafelek w Ustawieniach, domyślnie wyłączony), przewodnik przy braku danych z dekodera, nagrywanie bez dysku z czytelnym komunikatem (szczegóły w wersjach testowych niżej).

## 0.7.2-test3 – 2026-12-20 (wersja testowa; stabilna 0.7.1)

### Timeshift: bezpiecznik
- Dekoder dostaje nagranie timeshiftu na 15 minut, a aplikacja co 10 minut oglądania przedłuża je o kolejne 15. Gdy aplikacja zniknie (padnie, zostanie zamknięta albo urządzenie straci prąd), dekoder sam skończy nagrywanie najpóźniej po 15 minutach. Wcześniej nagrywał wtedy do 3 godzin.
- Na jednym kanale timeshift działa tak długo, jak go oglądasz (bez limitu 3 godzin), tak jak timeshift samej Enigmy.
- Opis kafelka „Timeshift (Enigma2)” bez uwagi o pendrive.

## 0.7.2-test2 – 2026-12-20 (wersja testowa; stabilna 0.7.1)

### Timeshift (tylko Enigma2)
- Nowy kafelek w Ustawieniach: „Timeshift (Enigma2)”, domyślnie wyłączony. Włączy się tylko, gdy w Enigmie jest ustawiona ścieżka timeshiftu na dysku dekodera; inaczej pokazuje, co ustawić w dekoderze (Menu → Ustawienia → Timeshift).
- Gdy włączony: po kilku sekundach na kanale dekoder nagrywa go na swój dysk, do swojego folderu timeshiftu (ścieżkę i opóźnienie startu bierzemy z ustawień Enigmy). Na urządzeniu z aplikacją nic się nie zapisuje.
- Oglądanie zostaje na żywo, dopóki nie cofniesz: ◀ cofa (10 s, przytrzymane szybciej), ▶ przewija, przycisk pauzy na pilocie zatrzymuje obraz, OK pokazuje pasek (ten sam co w nagraniach), WSTECZ wraca na żywo. Przewinięcie do końca też wraca na żywo.
- Przytrzymanie OK dalej otwiera audio i napisy. Kanał −/+ przyciskami CH albo z listy (◀ ▶ przełączają kanały tylko przy wyłączonym timeshifcie).
- Telefon: dotknięcie pokazuje pasek z pauzą, pasek można przeciągać.
- Zmiana kanału: dekoder najpierw kończy nagrywanie, potem przełącza kanał, a plik timeshiftu kasuje kilka sekund później. Przy wyjściu z aplikacji nagrywanie się kończy; pozostałości są usuwane przy następnym otwarciu źródła. Każde urządzenie sprząta tylko swoje nagrania.
- Nagrania timeshiftu nie pojawiają się w „Nagraniach” ani w zaplanowanych nagraniach.

## 0.7.2-test1 – 2026-12-20 (wersja testowa; stabilna 0.7.1)

### Przewodnik bez danych
- Gdy dekoder nie miał jeszcze programu kanału (Enigma zna go zwykle dopiero, gdy tuner był na jego transponderze), przewodnik pokazywał „Brak danych EPG” aż do wyjścia z niego, choć lista kanałów miała już program. Teraz pusta odpowiedź jest pytana ponownie po minucie, a po włączeniu kanału przewodnik dopytuje o jego program po 15 s.
- Gdy dekoder dalej nie ma programu, przewodnik pokazuje „teraz” i „następny” z listy kanałów.
- Telefon: dotknięcie pustego pola („Brak danych EPG”) w zaznaczonym wierszu przełącza na kanał, tak jak OK na pilocie.

### Nagrywanie bez dysku
- Enigma przyjmowała nagranie także bez dysku, a aplikacja pokazywała „● Nagrywanie”. Teraz przed „Nagraj” i REC pytam dekoder o dyski: bez dysku nagranie nie jest zakładane i pojawia się komunikat; przy mniej niż 1 GB wolnego miejsca pytam „Nagraj mimo to / Anuluj”.
- Nagranie tego, co leci teraz: przez minutę sprawdzam, czy dekoder naprawdę zapisuje plik; jeśli nie – komunikat „Dekoder nie nagrywa … Sprawdź dysk”.
- „● Nagrywanie” tylko wtedy, gdy dekoder zapisuje plik; wcześniej „● Nagrywanie – dekoder uruchamia…”.

Odtwarzanie, wybór dekodera i odświeżanie ekranu bez zmian.

## 0.7.1 – 2026-12-19

### Wygląd
- Okienka (menu przewodnika, pytania, aktualizacja, formularze) w kolorach aplikacji: ciemne tło, żółte podświetlenie, zamiast systemowego niebieskiego.

### Informacje o obrazie
- Okno informacji (OK podczas oglądania): kodek, rozdzielczość i dekoder – „dekoder sprzętowy” albo „dekoder programowy”. Przydaje się przy zgłaszaniu problemów.
- Odtwarzacz nagrań: pod tytułem kodek, rozdzielczość i dekoder.

### Nagrania (Enigma2)
- Przytrzymanie OK na nagraniu (na telefonie przytrzymanie palcem): „Odtwórz / Usuń nagranie / Anuluj”. Usunięcie trzeba potwierdzić (podświetlone jest „Anuluj”), usuwa dekoder na swoim dysku; gdy dekoder ma włączony kosz, nagranie trafia najpierw do kosza.
- Panel opisu nagrania podpowiada „OK odtwórz · przytrzymaj OK: usuń”.
- Szybsza lista nagrań: aplikacja pyta dekoder o 3 foldery naraz i pokazuje nagrania od razu, a reszta dochodzi w trakcie (w nagłówku „ładowanie, folder 6 z 40”); zaznaczone nagranie zostaje zaznaczone. Test na udawanej Enigmie z 40 wolnymi folderami: pierwsze nagrania po ok. 6 s zamiast 63 s, cała lista po ok. 25 s zamiast 65 s.
- Lista nagrań zostaje w pamięci, dopóki nie otworzysz innego źródła: powrót do „Nagrań” pokazuje ją od razu, a w tle odświeża się z dekodera. Nic nie zapisuję na dysku urządzenia; najwyżej 3000 nagrań.

### Przewodnik: nagrywanie
- Poprawka: „Dekoder nie przyjął: Nie znaleziono ID wydarzenia”. Gdy aplikacja była długo otwarta, a dekoder w tym czasie odświeżył swój przewodnik, wysyłałem stary numer audycji. Teraz przy „Nagraj” pytam dekoder o audycję na tym kanale o tej godzinie i biorę jej aktualny numer. Gdy audycji już nie ma: czytelny komunikat, żeby otworzyć przewodnik jeszcze raz.
- Przewodnik pobiera od nowa dane starsze niż 30 minut.

Odtwarzanie, wybór dekodera i odświeżanie ekranu bez zmian.

## 0.7.0 – 2026-12-18 (stabilna, pierwsza wersja na GitHubie)

- To samo co 0.7.0-test1, sprawdzone na Google TV Streamerze i Mi Boxie S. Od tej wersji aktualizacje przychodzą z github.com/memektv/KTV-PLAY.
- W porównaniu z poprzednią stabilną (0.6.12-test3): nagrania i planowanie nagrań z dekodera Enigma2, nowe menu przewodnika, poprawki dla Realteka i ratunek po zacięciu obrazu, poprawki wyglądu na telefonie i TV, porządki w podpowiedziach, aktualizacje z GitHuba (szczegóły w wersjach testowych niżej).

## 0.7.0-test1 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Aktualizacje z GitHuba
- Przy włączeniu (w menu startowym, nigdy w trakcie oglądania) aplikacja sprawdza w tle, czy na github.com/memektv/KTV-PLAY jest nowsze wydanie. Jeśli tak: okienko z numerem wersji i opisem zmian, przyciski „Zainstaluj” / „Anuluj”.
- „Zainstaluj” pobiera plik z paskiem postępu, sprawdza, że to KTV PLAY w zapowiedzianej wersji, i otwiera systemowe okno instalacji. Ustawienia zostają. Można przeskoczyć kilka wersji naraz.
- Bez internetu albo gdy GitHub nie odpowiada: cisza, aplikacja działa normalnie.
- Ustawienia → POMOC: kafelek „Sprawdź aktualizacje”. W „O aplikacji” adres repozytorium.
- Wersje testowe (pre-release) nie są proponowane w zwykłej wersji.
- Do GitHuba idzie tylko zwykłe zapytanie o listę wydań, bez żadnych danych z aplikacji.

## 0.6.14-test6 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Podpowiedzi sterowania (porządki)
- Menu startowe i ekran „Dodaj źródło”: bez paska podpowiedzi (zostaje tylko „Zacznij od Ustawień…”, gdy nie ma żadnego źródła).
- Ustawienia: pod kafelkami tylko krótki opis kafelka, bez „OK zmień / otwórz · WSTECZ menu startowe”. Kafelki źródeł, „Dodaj źródło”, „Rozmiar napisów”, „Sterowanie pilotem” i „O aplikacji” bez opisu. Krótsze opisy „Dopasuj odświeżanie ekranu” i „Bufor sieciowy”.
- Pomoc: wiersz przewodnika skrócony („OK: wybór opcji · przytrzymaj OK: pełny opis”), bez wierszy „Info / audio i napisy” i „Zawsze”.
- Formularz źródła: „Nic nie znaleziono. Wpisz adres ręcznie.”

## 0.6.14-test5 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Lista kanałów
- Długie OK (na telefonie przytrzymanie) znowu otwiera przewodnik od podświetlonego kanału, jak przed test4: opis podświetlonego kanału i tak widać w panelu po prawej, a nie każdy pilot ma przycisk EPG. Podpowiedzi i Pomoc mówią teraz „przytrzymaj OK: przewodnik”.
- Z test4 zostaje: okno opisu poza oglądaniem nie podpowiada „przytrzymaj OK: audio i napisy”.

## 0.6.14-test4 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Lista kanałów
- Długie OK (na telefonie przytrzymanie) na kanale otwiera pełny opis programu, który leci na podświetlonym kanale. Oglądany kanał, podgląd i lista zostają bez zmian; OK / WSTECZ zamyka, ▲ ▼ przewija opis.
- Przewodnik otwiera się przyciskiem EPG na pilocie albo ▼ podczas oglądania (na telefonie przesunięcie w dół) – długie OK na liście już go nie otwiera.
- Okno opisu poza oglądaniem nie podpowiada już „przytrzymaj OK: audio i napisy”. Podpowiedzi i Pomoc poprawione.

## 0.6.14-test3 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Przewodnik (profile Enigmy)
- Krótkie OK (na telefonie dotknięcie) na każdej audycji otwiera menu „Przełącz / Info / Nagrywaj” – podświetlone od razu „Przełącz”, więc przełączenie to dwa razy OK. Szybkie przełączanie zostaje na liście kanałów.
- Długie OK (na telefonie przytrzymanie) od razu otwiera pełny opis, jak przed nagraniami.
- REC na pilocie bez zmian. TVHeadend i IPTV: OK w przewodniku przełącza jak dotąd.

## 0.6.14-test2 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Przewodnik: nowe menu
- Krótkie OK (na telefonie dotknięcie) na każdej audycji, trwającej i przyszłej: przełącza na kanał, jak w zwykłym przewodniku.
- Długie OK (na telefonie przytrzymanie) na każdej audycji: małe menu „Przełącz / Info / Nagrywaj”. Info otwiera pełny opis. „Nagrywaj” otwiera drugie menu: „Nagraj do końca audycji” (trwająca) albo „Nagraj tę audycję” (przyszła). Każde nagranie to jedna audycja, z marginesami z ustawień dekodera, w folderze domyślnym dekodera.
- Audycja z timerem: zamiast „Nagrywaj” jest „Usuń zaplanowane nagranie” albo „Zatrzymaj nagrywanie”. Minione audycje nie mają „Nagrywaj”.
- Przycisk nagrywania na pilocie: dalej nagrywa od razu trwającą audycję, bez menu.
- Usunięte „Zaplanuj oglądanie”: przełączał się tylko dekoder, a przy jednym tunerze mógł urwać stream oglądany w aplikacji. Timery przełączenia założone na samym dekoderze dalej widać (niebieska kropka) i można je usunąć.

## 0.6.14-test1 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Nagrania z dekodera Enigma2 (tylko profile Enigmy)
- Wszystko dzieje się na dekoderze: nagrania planuje i zapisuje Enigma, na jej dysku i w jej folderach. Aplikacja nic nie zapisuje na urządzeniu, na którym działa.
- Foldery nagrań odczytuję z Enigmy (OpenWebif: lokalizacje nagrań, ustawienia nagrywania, zamontowane dyski), więc działają też inne ścieżki niż domyślne i foldery zrobione przez użytkownika. W aplikacji nie ma ustawień ścieżek, żeby nie różniły się od dekodera.
- Na końcu panelu bukietów (◀ na pierwszym kanale) dwie nowe pozycje: „Nagrania” i „Zaplanowane nagrania”.
- Nagrania: od najnowszego, z logo kanału, datą, długością i opisem z przewodnika. Szukajka na górze szuka w tytule, kanale i opisie.
- Odtwarzanie nagrania idzie prosto z dysku dekodera (bez tunera, kanał na dekoderze się nie zmienia). Nowy odtwarzacz nagrań: tytuł u góry, pasek postępu, pauza, napisy, ścieżki dźwięku, powiększenie obrazu, „Koniec o” i długość.
  - TV: ◀ ▶ przewija (przytrzymane coraz szybciej), ▲ pasek, ▼ przyciski, OK pauza, WSTECZ chowa przyciski / wraca do listy.
  - Telefon: dotknięcie ekranu pauzuje, pasek przeciąga się palcem, przesunięcie w górę wraca do listy.
- Zaplanowane nagrania: lista timerów z dekodera (nagrania i zaplanowane oglądanie), OK usuwa albo zatrzymuje trwające nagrywanie (nagrana część zostaje na dysku).

### Przewodnik
- OK na przyszłej audycji: okienko „Nagraj / Zaplanuj oglądanie / Anuluj”. Przy audycji z timerem: „Usuń zaplanowane nagranie / Zatrzymaj nagrywanie / Usuń zaplanowane oglądanie”. OK na trwającej audycji przełącza kanał jak dotąd.
- Przytrzymanie OK na trwającej audycji i przycisk nagrywania na pilocie: nagrywanie od razu.
- Marginesy przed i po bierze dekoder ze swoich ustawień, więc nagra też przy wyłączonej aplikacji. Gdy Enigma odmówi (konflikt, brak dysku), pokazuję jej powód po polsku.
- Zaplanowane oglądanie: o czasie dekoder sam przełącza kanał; gdy aplikacja jest otwarta na tym profilu, też przełącza.
- W siatce czerwona kropka przy nagraniu, niebieska przy zaplanowanym oglądaniu. W panelu nad siatką napis „● Nagrywanie zaplanowane”, „● Nagrywanie” albo „◉ Oglądanie zaplanowane”.
- Długi opis w panelu nad siatką kończy się „…” na pełnej linii zamiast urwanej linii.

## 0.6.13-test3 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Telefon
- Nagłówek listy kanałów: szukajka zajmuje wolne miejsce, a gdy wszystko się nie mieści, chowam datę. Zegar i cały napis „Szukaj kanału” zostają.
- Panel po prawej: mniejszy podgląd kanału, wiersz „Następnie” zawsze widoczny, opis wypełnia resztę i kończy się „…”. Gdy nie mieści się nawet jedna pełna linia opisu (duża czcionka), opis się chowa.
- Przesunięcie palcem w lewo/prawo nie przełącza już kanału (przełączało przy wysuwaniu przycisków telefonu). W górę: lista, w dół: przewodnik – bez zmian. Podpowiedzi i Pomoc poprawione.

### TV
- Lista kanałów: długi opis w panelu kończy się „…” na pełnej linii zamiast linii uciętej w połowie. Czcionka bez zmian, okno informacji (OK) pokazuje cały opis jak dotąd.
- Okno informacji (OK): zegar w rogu nie zasłania już długiego tytułu – gdy zegar jest widoczny, tekst zaczyna się pod nim.
- Panel grup / bukietów / tagów (◀ na pierwszym kanale): ▲ na pierwszej i ▼ na ostatniej pozycji zostawia fokus w panelu – wcześniej wyskakiwał na listę za panelem.

## 0.6.13-test2 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Ratunek po zacięciu obrazu na wszystkich urządzeniach
- To, co w test1 było tylko na Realteku, działa teraz wszędzie, ale tylko wtedy, gdy obraz stanie albo dekoder zgłosi błąd. Gdy wszystko gra, dekodery są wybierane tak jak dotąd.
- Na programowy przechodzi tylko kodek, który się zaciął (wcześniej całe wideo, także H.265, i na Androidzie 10+ zostawało to na stałe). H.265 po samym zacięciu nie przechodzi na programowy.
- Gdy programowy nie nadąża, aplikacja wraca na sprzętowy (na Androidzie 9 i starszym z nową powierzchnią obrazu). Gdy nic nie pomaga: jedna ponowna próba, potem komunikat zamiast czarnego ekranu.
- Wybór zapamiętany przez starsze wersje („cały obraz programowo”) zamieniam na H.264 i MPEG-2 programowo; H.265 wraca na sprzętowy.

## 0.6.13-test1 – 2026-12-18 (wersja testowa; stabilna 0.6.12-test3)

### Realtek (np. Strong Leap S3 Pro)
- Na pudełkach z Realtekiem sprzętowy H.264 klatkował z satelity po kilku sekundach, a H.265 grał dobrze. W trybie Automatyczne H.264 i MPEG-2 idą teraz przez dekoder programowy aplikacji (tak jak od dawna na MediaTeku), a H.265 zostaje na sprzętowym.
- Ratunek po zacięciu obrazu na Realteku: na programowy przechodzi tylko kodek, który się zaciął, H.265 nigdy (na programowym Strong go nie uciągnie i zostawał czarny ekran). Gdy programowy nie nadąża, aplikacja wraca na sprzętowy. Gdy nic nie pomaga, raz łączy kanał ponownie, a potem pokazuje komunikat zamiast czarnego ekranu.
- Inne urządzenia (MediaTek, Amlogic, telefony): bez zmian. Sprawdzone na Streamerze i Mi Boxie – te same dekodery co w 0.6.12.
- Wersja debug: w Ustawieniach → TESTY „Udawaj Realteka” i „Symuluj zacięcie obrazu” do sprawdzania tego bez Realteka.

## 0.6.12-test3 – 2026-12-17 (stabilna od 2026-12-18; testerzy: transkodowanie działa na Zgemmie, FireStick 4K z Androidem 7 działa)

### Enigma2: transkodowanie na Zgemmie, ciąg dalszy
- Dźwięk AAC bez znacznika czasu: w trakcie grania nie pomijam już takich kawałków, tylko sam liczę ich czas, więc dźwięk nie przerywa. Na samym początku, zanim przyjdzie pierwszy znacznik, kawałki nadal pomijam.
- Sprawdzone na próbkach i udawanej Zgemmie (emulator z Androidem 7 i Streamer). Na 11 nagraniach prawdziwych kanałów (MP2, AC-3) wynik jest identyczny jak w test2.
- Znane ograniczenie: gdy dźwięk nie ma znaczników wcale, kanał dalej nie ruszy.
- Do sprawdzenia przez testerów: prawdziwa Zgemma.

## 0.6.12-test2 – 2026-12-17 (wersja testowa; stabilna 0.6.11)

### Enigma2: transkodowanie na Zgemmie
- Poprawka: kawałek dźwięku bez znacznika czasu (taki może przyjść, gdy transkoder dopiero rusza) kończył całe odtwarzanie błędem ERROR_CODE_IO_UNSPECIFIED, razem z obrazem, i tak samo przy H.264 i H.265. Teraz pomijam taki kawałek i gram dalej.
- Sprawdzone na udawanej Zgemmie: z nagrania od testera usunąłem znaczniki z początku dźwięku i dostałem ten sam błąd co u testerów, a po poprawce obraz rusza po ok. 1 s.
- Do sprawdzenia przez testerów: prawdziwa Zgemma. Nie mam pewności, że to jest właśnie ich przyczyna, bo nagranie nie obejmuje pierwszej chwili połączenia.

## 0.6.12-test1 – 2026-12-17 (wersja testowa; stabilna 0.6.11)

### Android 7 (np. pierwszy FireStick 4K)
- Poprawka: na Androidzie 7 aplikacja zamykała się po wybraniu kanału z pikoną. Zapisaną pikonę czytałem funkcją, która jest dopiero od Androida 8. Na nowszych Androidach nic się nie zmienia.

## 0.6.11 – 2026-12-17 (stabilna)

### Enigma2: transkodowanie wg ustawień dekodera
- Transkodowanie wg ustawień dekodera: aplikacja bierze z OpenWebif ten sam link co telefon (device=phone) i gra go bez zmian – port (8002 lub 8001), separator (? lub &) i jakość (H.264/H.265, rozdzielczość, bitrate z OpenWebif → Transcoding) wybiera sam dekoder. Zastępuje testowy tryb HiSilicon (profile z nim przechodzą na ten tryb same).
- Gdy dekoder nie ma transkodowania, test profilu zapisuje z ostrzeżeniem i gra zwykły stream. Gdy OpenWebif nie poda linku (stare wersje) – port 8002 jak dawniej.
- Kanały-linki z bukietu grają zawsze prosto z internetu, także w trybie transkodowania.
- Do sprawdzenia przez testerów: prawdziwego transkodowanego H.265 z dekodera na żywo nie sprawdziłem, bo nie mam na czym (mój dekoder nie transkoduje). Przy TVHeadend sprawdziłem H.264 z AAC Main, a dekoder H.265 w aplikacji jest ten sam, który od dawna gra kanały HEVC. Pewność da dopiero test u testera ze Zgemmą, bo jego link ma właśnie vcodec=h265.

### Enigma2 i TVHeadend: bukiety i tagi z boku
- Zamiast paska zakładek, który przy wielu bukietach wychodził poza ekran, jest napis „◀ 8 bukietów” / „◀ 5 tagów” przy tytule i panel z boku, jak grupy w IPTV.
- ◀ na pierwszym kanale otwiera panel (BUKIETY / TAGI), ◀ w środku listy przewija stronę w górę. Na telefonie: dotknięcie tytułu albo napisu.
- Przy jednym bukiecie/tagu nie ma napisu ani panelu.

### Ustawienia: zaznacz wszystkie
- Nad listą bukietów / tagów / grup: „Zaznacz wszystkie”, „Odznacz wszystkie” i licznik „3/8” (Enigma2, TVHeadend, IPTV). Działa na tym, co lista pokazuje: przed pobraniem na wybranych, po pobraniu na pełnej liście. Zapis jak zawsze przez „Testuj i zapisz”.

### Ustawienia: pytanie o zapis
- WSTECZ albo „Anuluj” w ustawieniach profilu przy niezapisanych zmianach pyta „Zapisać zmiany?”: Testuj i zapisz / Wyjdź bez zapisu / Anuluj (domyślnie Anuluj). Bez zmian wychodzi od razu. Enigma2, TVHeadend, IPTV.

## 0.6.10-test3 – 2026-12-16 (wersja testowa)

### Enigma2: zajęty tuner
- Test profilu („Testuj i zapisz”) przy wyłączonym „Przełącz kanał na dekoderze przed streamem” pokazuje teraz czytelny komunikat z listą tunerów dekodera zamiast „Stream nie wygląda na MPEG-TS (28 B)”. Przy jednym tunerze profil się nie zapisuje (bez przełączania i tak by nie działał), przy kilku tunerach zapisuje się z ostrzeżeniem.
- Nowe okienko, gdy tuner dekodera jest zajęty:
  - „Tuner dekodera jest zajęty (Tuner A: telewizor – …)” – ktoś ogląda telewizor przy dekoderze; do wyboru **Przełącz kanał** / **Anuluj**,
  - „Tuner dekodera jest zajęty przez nagrywanie (…)” – dekoder nagrywa; **Przełącz kanał** / **Anuluj**,
  - „Tuner dekodera jest zajęty przez inne urządzenie (…)” – tuner trzyma stream innego urządzenia; tylko informacja (dekoder go nie odda).
- Przy szybkim przełączaniu kanałów bez przełączania na dekoderze: gdy tuner trzyma jeszcze mój poprzedni kanał, aplikacja po cichu ponawia próbę zamiast pokazywać okienko.

**Jak to działa przy jednym tunerze:** opcja „Przełącz kanał na dekoderze przed streamem” musi być włączona (domyślnie jest). Gdy dekoder śpi, przełączanie działa jak dotąd, bez pytań. Pytanie pojawia się tylko, gdy dekoder nagrywa albo ktoś ogląda na nim telewizję.

**Jak to działa przy kilku tunerach:** opcję można wyłączyć – wtedy aplikacja nie zmienia kanału na telewizorze przy dekoderze i korzysta z wolnego tunera. Gdy wolnego tunera nie ma, pyta, czy jednorazowo przełączyć dekoder. Uwaga: tuner podłączony „w pętli” od innego tunera nie odbierze innego pasma ani polaryzacji, więc dla dekodera nie jest wolny.

### Ustawienia: klawiatura
- W polach tekstowych (Enigma2, TVHeadend, IPTV) przycisk klawiatury to teraz „Gotowe”. Po jego naciśnięciu klawiatura znika, a zaznaczenie zostaje na tym samym polu (wcześniej skakało do następnego pola i klawiatura otwierała się ponownie). Między polami przechodzi się strzałkami, OK na polu otwiera klawiaturę.

### Ustawienia: przyciski zapisu po lewej
- W formularzach Enigma2, TVHeadend i IPTV sekcja ZAPIS („Testuj i zapisz”, „Anuluj” i pozostałe) jest teraz w lewej kolumnie, pod polami. Długa lista grup po prawej (np. z dużej listy IPTV) nie spycha już przycisków na sam dół.

### IPTV: szukajka kanałów
- W profilach IPTV w nagłówku listy kanałów jest pole „Szukaj kanału”. ▲ na pierwszym kanale przechodzi do pola, OK otwiera klawiaturę, ▼ wraca do wyników.
- Szuka fragmentu w nazwie, we wszystkich grupach profilu, bez względu na wielkość liter i polskie znaki (np. „anal” znajdzie „Canal+”, „zrodlo” znajdzie „Źródło”). Lista zmienia się w trakcie pisania.
- Skasowanie tekstu albo wybór grupy kończy wyszukiwanie.
- Gdy nic nie znaleziono, WSTECZ w polu szukania kasuje wpis i pokazuje z powrotem całą listę.

### IPTV: kolejność kanałów
- Obok szukajki przycisk „Kolejność: Oryginalna / A–Z / Z–A” (OK zmienia). Z szukajki ▶ przechodzi do przycisku, ▼ wraca do listy.
- Każda grupa pamięta swoją kolejność osobno (wyniki szukania też mają własną). Zapamiętane kolejności kasują się po zapisaniu nowej listy w profilu.
- Alfabet po polsku (Ł po L, Ś po S), liczby według wartości („TVP 2” przed „TVP 10”). Numery kanałów idą po kolei według wybranej kolejności.
- Po zmianie kolejności zaznaczenie wraca na pierwszą pozycję listy.

### IPTV: grupy
- W nagłówku listy napis „◀ 21 grup” pokazuje, że lista ma grupy; na pierwszym kanale robi się żółty (na telefonie „▤ 21 grup”, dotknięcie otwiera grupy).
- ◀ przewija listę o stronę w górę (jak ▶ w dół); grupy otwiera dopiero ◀ na pierwszym kanale, a przytrzymanie ◀ tylko przewija.

### Enigma2: kanały-linki w bukietach
- Kanał dodany do bukietu jako link (DreamEdit, XStreamity, e2m3u2bouquet…; typ 1, 4097, 5001, 5002, 8193) aplikacja odtwarza prosto z linku, jak kanał IPTV: .m3u8, .ts, .mpd, .mp4.
- Dla takiego kanału dekoder nie jest przełączany, tuner nie jest zajmowany, a hasło do dekodera nie jest wysyłane do obcego serwera.
- Zamiast zastępczego logo OpenWebif jest puste pole.

### TVHeadend: profile z transkodowaniem
- „Testuj i zapisz” przyjmuje też strumienie MKV/WebM/MP4 (np. profil „final”), a nie tylko MPEG-TS.
- Przy profilu innym niż „pass” odtwarzacz czyta też MKV/WebM/MP4. Profil „pass” bez zmian.
- Dźwięk AAC Main (tak koduje go profil „final”) odtwarza dekoder FFmpeg zamiast systemowego, który grał go „robotycznie”. Zwykłe AAC, MP2 i AC-3 bez zmian.

### Enigma2: transkodowanie
- Gdy dekoder nie ma nic na porcie 8002, test profilu mówi to wprost: „Dekoder nie przyjmuje połączeń na porcie 8002 – nie ma transkodowania albo jest wyłączone”.
- Transkodowany strumień może być też MKV/MP4, nie tylko MPEG-TS.

## 0.6.9 – 2026-12-15
- Projekt otwarty na licencji GPL-3; w „O aplikacji” sekcja Licencja i użyte biblioteki.
