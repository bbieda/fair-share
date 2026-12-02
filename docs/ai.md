# AI w aplikacji: nazwy pozycji i podsumowanie tygodnia

Poza skanerem (docs/skaner.md) aplikacja używa modeli w dwóch miejscach: porządkuje nazwy pozycji po skanie
i raz w tygodniu pisze podsumowanie wydatków z poradami. Wszystko idzie przez nasz serwer
(`api.php?action=gemini` z polem `purpose`), który dokłada klucz Gemini. Klucza nie ma w APK.

## Modele i limity

Wszystkie modele są z **darmowego planu** klucza serwera (Google AI Studio). Kolejny model z listy odpowiada,
gdy poprzedni jest przeciążony, przekroczył limit albo go nie ma.

| `purpose` | Modele (po kolei) | Limit dzienny: konto / serwer | Kiedy |
|---|---|---|---|
| `scan` | `gemini-3.5-flash-lite`, `gemini-3.1-flash-lite` | 60 / 300 | gdy suma z reguł się nie zgadza (docs/skaner.md) |
| `polish` | `gemma-4-26b-a4b-it`, `gemma-4-31b-it`, zapasowo `gemini-3.5-flash-lite`, `gemini-3.1-flash-lite` | 150 / 3000 | po każdym skanie, tylko linie spoza słownika |
| `insights` | `gemini-4-hydrogen`, `gemini-3.8-flash`, `gemma-4-31b-it`, zapasowo `gemini-3.5-flash-lite` | 12 / 60 | w niedzielę po 18:00 albo *Podsumuj teraz* |

Limity serwera są niższe niż darmowe limity Google dla projektu (Gemma 4: 30 zapytań na minutę, 16 tys. tokenów
na minutę i 14,4 tys. zapytań dziennie; Gemini 4 Hydrogen i 3.8 Flash: 5 na minutę i 20 dziennie). Dzięki temu
serwer odpowiada „spróbuj jutro”, zanim zrobi to Google. Zapytanie, na które Google nie odpowiedział (503
„high demand”, inny błąd 5xx, brak odpowiedzi), nie liczy się do limitów serwera.

**Przeciążenie (HTTP 503).** Wieczorami darmowe modele potrafią odpowiadać „This model is currently experiencing
high demand” — wszystkie naraz, także Gemma. Dlatego na końcu list są modele flash-lite (500 zapytań dziennie
każdy, te same co w skanerze). Gdy żaden nie odpowie, telefon pokazuje krótko „Modele Google są teraz przeciążone”
(szczegóły są w logu), przy pozycjach jest *Spróbuj ponownie*, a podsumowanie tygodnia samo ponawia się po 2 h.

Modele są ustawione w dwóch miejscach, które muszą się zgadzać: w `app/build.gradle.kts` (`POLISH_MODELS`,
`INSIGHTS_MODELS`) i na serwerze (domyślne w `AI_PURPOSES` w `api.php`, zmiana przez `polish_models` /
`insights_models` w `~/fairshare-config.php`). Test wszystkich naraz: `scripts\sprawdz-gemini.bat`.

**Prywatność.** W darmowym planie Google może używać zapytań do ulepszania swoich produktów. Do modeli idą
tylko nazwy produktów z paragonów i nazwa sklepu (porządkowanie) albo zestawienie kwot, kategorii i nazw grup
(podsumowanie). Imiona znajomych, e-maile i dane do spłat nie są wysyłane.

**Lokalizacja serwera.** Google potrafi odrzucić adres serwera: HTTP 400 `FAILED_PRECONDITION`, „User location
is not supported for the API use.” Dotyczy wtedy wszystkich modeli naraz, także skanera (który przechodzi na
ML Kit + reguły). Darmowy plan bywa blokowany dla adresów centrów danych. W listopadzie 2026 dotyczyło to IPv6
alwaysdata, w grudniu także IPv4. Co robi kod:

- serwer przy takiej odpowiedzi (albo gdy pierwszym adresem nie ma połączenia) ponawia zapytanie drugim
  adresem (IPv4 ↔ IPv6) i zapamiętuje ten, który zadziałał, więc kolejne zapytania idą od razu nim
  (plik w katalogu tymczasowym; `gemini_ip` w configu ustala kolejność na stałe). 2 grudnia 2026: IPv4
  odrzucany, IPv6 działa. Każde ponowienie i każdy błąd Google trafia do logu PHP w `~/admin/logs`
  (`FairShare AI <purpose> <model>: …`, bez treści zapytania);
- telefon nie próbuje wtedy kolejnych modeli ani „prostej formy” (`AiClient.locationRefused`), bo każda próba
  skończyłaby się tak samo i zużyła dzienny limit. Pokazuje komunikat „Google nie przyjmuje teraz zapytań
  z serwera FairShare…”. Tak samo kończy łańcuch odmowa naszego serwera (401, 403, 429, 503).

Jeśli oba adresy są odrzucone, zostaje: płatny plan (Tier 1) dla projektu w AI Studio, inny serwer albo
odczekanie. Sprawdzenie: `scripts\sprawdz-gemini.bat`.

## Porządkowanie nazw pozycji

Po skanie formularz od razu dostaje pozycje z nazwami takimi jak na paragonie. W tle `ItemPolisher` wysyła
linie (nazwa, cena, sklep) do Gemmy i dostaje dla każdej:

- czytelną nazwę, np. „PomKoktajl 0,5kg” → „Pomidory koktajlowe 0,5 kg”,
- kategorię produktu z listy `ItemCategory` (pieczywo, nabiał, napoje, alkohol, chemia, kaucja, rabat…).

Zasady:

- **Słownik** (`item_names` w bazie telefonu): linia, którą już raz nazwano w danym sklepie (albo w innym), nie
  idzie do modelu drugi raz. Zmiana nazwy pozycji ręcznie zapisuje się w słowniku i zawsze wygrywa z modelem.
- **Model tylko nazywa.** Ceny, liczba i kolejność pozycji się nie zmieniają. Odpowiedź jest sprawdzana
  (`ItemPolisher.accept`): numer linii musi istnieć, nazwa ma litery i najwyżej 60 znaków, kategoria musi być
  z listy. Gdy coś się nie zgadza albo model nie odpowie, zostaje nazwa z paragonu.
- **Nie blokuje.** Gdy model jeszcze myśli, w *Podziel pozycje* widać „Porządkuję nazwy pozycji…”. Pozycja,
  której nazwę ktoś w tym czasie zmienił, zostaje z jego nazwą.
- *Przywróć z paragonu* wraca do nazw z paragonu. Pod pozycją widać kategorię i, gdy nazwa się zmieniła, tekst
  z paragonu.
- Kategoria zapisuje się przy pozycji (`expense_items.category`) i synchronizuje z serwerem
  (`fs_expense_items.category`, migracja `server/migrations/002_item_categories.sql`).

Kod: `data/ai/ItemPolisher.kt`, `data/ai/AiClient.kt`, `data/model/ItemCategory.kt`,
`ui/viewmodel/AddExpenseViewModel.kt` (`polishItems`).

## Podsumowanie tygodnia

1. `SpendingDigestBuilder` liczy z bazy telefonu ostatnie 7 dni: mój udział razem i w poprzednim tygodniu, kategorie
   wydatków, rodzaje produktów z paragonów, pozycje, na które poszło najwięcej, grupy (cała grupa i mój udział),
   miesiąc do dziś i budżet ze Statystyk. Spłaty się nie liczą.
2. `InsightWriter` wysyła to zestawienie jako tekst i dostaje JSON: tytuł (do powiadomienia), 2–3 zdania i 2–4 porady
   z szacowaną oszczędnością na tydzień. W instrukcji są zasady: tylko kwoty z zestawienia, bez porównywania cen
   między sklepami, bez oceniania znajomych.
3. Odpowiedź jest sprawdzana: porada z kwotą większą niż jakakolwiek w zestawieniu jest odrzucana, a oszczędność
   większa niż wydatki tygodnia nie jest pokazywana.
4. Podsumowanie zapisuje się tylko na telefonie (tabela `insights`).

**Kiedy:**

- Samo: zadanie w tle (`SyncJobService`, co ok. 15 minut) sprawdza `Insights.runWeeklyIfDue`. Po niedzieli 18:00
  pisze podsumowanie raz na tydzień i wysyła powiadomienie (jeśli są włączone w *Profilu*). Nieudaną próbę (za
  mało wydatków, model zajęty) powtarza po 2 godzinach. Świeżo zainstalowana aplikacja czeka na pierwszą niedzielę.
- Na żądanie: *Statystyki → Podsumuj teraz*, najwyżej 3 razy dziennie. Starsze podsumowania są pod
  *Poprzednie*.
- Potrzebne są co najmniej 2 wydatki w ostatnich 7 dniach.

Kod: `data/ai/SpendingDigest.kt`, `data/ai/InsightWriter.kt`, `data/ai/Insights.kt`, karta w
`ui/screens/StatystykiScreen.kt`.

## Testy

- `app/src/test/.../data/ai/AiChecksTest.kt`: sprawdzanie odpowiedzi modeli i termin podsumowania.
- `server/test/scenario.py`: kategorie pozycji w synchronizacji i modele dozwolone dla każdego `purpose`.
- `scripts\sprawdz-gemini.bat`: czy każdy model z listy odpowiada przez serwer.
- Log telefonu: `scripts\uruchom-na-telefonie.bat -SaveLog` albo `scripts\zapisz-log.bat` → `phone-log.txt`
  (filtr `FairShareAI`). Log serwera: `ssh ad-fs "grep -rh 'FairShare AI' admin/logs | tail -20"`.
