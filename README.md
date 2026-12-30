<!-- header:start -->
<h1 align="center">OpenExplorer</h1>

<p align="center">
  <a href="https://redzikowski.com/portfolio/openexplorer"><img src="docs/readme/icon.png" alt="OpenExplorer" width="128" height="128"></a>
</p>

<p align="center">
  <strong>Szybka przeglądarka z własnym menedżerem haseł, kontenerami kart i blokowaniem reklam.</strong><br>
  <em>A fast browser with its own password manager, tab containers and ad blocking.</em>
</p>

<p align="center">
  <a href="https://redzikowski.com/portfolio/openexplorer"><img alt="download" src="https://img.shields.io/github/v/release/BlackSingularities/OpenExplorer?label=download&color=fe7d37&filter=v*"></a>
  <a href="https://buycoffee.to/adamredzikowski"><img alt="support buycoffee.to" src="https://img.shields.io/badge/support-buycoffee.to-ff5f5f"></a>
  <a href="https://paypal.me/AdamRedzikowski"><img alt="support PayPal" src="https://img.shields.io/badge/support-PayPal-0070ba"></a>
  <img alt="Android 8+" src="https://img.shields.io/badge/Android-8%2B-34A853">
</p>

<p align="center">
  <img src="docs/readme/screenshot-1.webp" alt="Artykuł w Wikipedii w ciemnym motywie" width="260">
  <img src="docs/readme/screenshot-2.webp" alt="OpenExplorer – Przeglądanie (Android)" width="260">
  <img src="docs/readme/screenshot-3.webp" alt="OpenExplorer – Karty (Android)" width="260">
</p>
<!-- header:end -->

Szybka, minimalistyczna i rozbudowana przeglądarka internetowa na Androida (8.0+), napisana w Kotlinie i Jetpack Compose na silniku systemowego WebView (Chromium).

## Funkcje

**Strona startowa**
- Loga stron w siatce dowolnej wielkości (1–10 kolumn, 1–12 wierszy albo wszystkie) – same loga bez teł, obramowań i podpisów albo klasyczne kafelki.
- Duże logo stron, ikona albo litera; własne logo z galerii; przeciąganie kafelków; szybkie dodawanie często odwiedzanych.
- Zaokrąglenie, wielkość logo, odstępy, szerokość, podpisy, szarość, zegar, pole wyszukiwania, tło (w tym obraz z galerii z przyciemnieniem i rozmyciem).
- Gotowe układy (Same loga, Kafelki, Gęsta siatka, Zen) i podgląd na żywo w ustawieniach.

**Przeglądanie**
- Karty z miniaturami, wyszukiwaniem, przypinaniem i grupami; karty incognito w osobnym profilu WebView (osobne ciasteczka i pamięć) z opcjonalną blokadą odciskiem palca; przywracanie sesji razem z „Wstecz”.
- Kontenery kart (np. „Praca”, „Prywatne”) – osobne profile WebView z własnymi ciasteczkami i danymi stron; wybór na liście kart i w menu linku (na WebView z obsługą wielu profili).
- Pasek adresu z podpowiedziami wyszukiwarki, historii i zakładek; pozycja na górze lub na dole, płynne chowanie razem z przewijaną stroną, dopisywanie adresów podczas pisania, link ze schowka, przycisk „do góry”.
- 7 wyszukiwarek i własna, przeciągnij by odświeżyć, wersja desktop, tryb czytania, tłumaczenie strony, wyszukiwanie na stronie, źródło strony, drukowanie / zapis do PDF, skrót strony na ekranie głównym, udostępnianie.
- Menu kontekstowe linków i obrazów, pobieranie plików z wyborem nazwy, wideo na pełnym ekranie, wysyłanie plików, kamera, mikrofon i lokalizacja na żądanie stron.

**Hasła**
- Własny menedżer haseł (bez Google i Edge): zapisywanie po zalogowaniu, uzupełnianie jednym dotknięciem, generator silnych haseł.
- Szyfrowanie AES-256 kluczem z Android Keystore, odblokowanie odciskiem palca lub PIN-em, ochrona przed zrzutami ekranu.
- Import i eksport CSV (Edge, Chrome, Firefox, Bitwarden), wykrywanie słabych i powtórzonych haseł, przycisk z okiem przy polach haseł.

**Prywatność i bezpieczeństwo**
- Blokowanie reklam i śledzenia (lista wbudowana i pełna lista StevenBlack do pobrania).
- Tylko HTTPS, DNT/GPC, bezpieczne przeglądanie, ostrzeżenia o certyfikatach, blokada wyskakujących okien i ciasteczek stron trzecich, uprawnienia dla każdej strony, czyszczenie danych z zakresem czasu.

**Wygląd**: kompaktowy, czarno-biały interfejs jak w OpenPDF (albo akcent / Material You), AMOLED, pasek adresu na górze lub dole, pasek nawigacji, gest zmiany kart.

**Narzędzia**: panel strony z wyjątkami dla domeny i własnym CSS / JavaScriptem, czytanie na głos, strony offline, zrzuty ekranu, kody QR, rozmiar tekstu dla strony, skróty wyszukiwania (!yt, !w, !gh…), ukrywanie banerów cookies, przywracanie zamkniętych kart.

**Pobieranie**: postęp, prędkość i pozostały czas, pauza i wznawianie od miejsca przerwania, ponawianie po zerwaniu sieci, praca w tle z powiadomieniem, „Otwórz” po zakończeniu (Android 10+).

**Ekran główny**: skróty po przytrzymaniu ikony (Szukaj, Nowa karta, Karta incognito) i widżet wyszukiwania z wyszukiwaniem głosowym.

**Tablety**: na szerokich ekranach przyciski nawigacji w górnym pasku, listy w czytelnej kolumnie.

**Inne**: zakładki z folderami oraz importem i eksportem HTML, historia z wyszukiwaniem, kopia zapasowa (zwykła, pełna szyfrowana hasłem i automatyczna), domyślna przeglądarka, automatyczne aktualizacje.

## Wydania i aktualizacje

Każdy wypchnięty tag `vX.Y.Z` buduje podpisany plik APK i publikuje wydanie na GitHub. Numer wersji pochodzi z tagu. Aplikacja sama sprawdza nowe wydania, pobiera APK i otwiera instalator.

Podpis wydań wymaga sekretów repozytorium: `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_PASSWORD`, `SIGNING_KEY_ALIAS`.

## Budowanie

```bash
gradle :app:assembleGithubDebug
```

Wymaga JDK 17 i Android SDK (compileSdk 36).

Warianty dystrybucji:
- `github` – wydania z GitHub z wbudowanym aktualizatorem (domyślny),
- `fdroid` – bez samoaktualizacji i bez uprawnień do instalowania pakietów (`gradle :app:assembleFdroidRelease`).

Build nie wymaga sekretów: bez klucza wydania wariant `github` podpisuje się kluczem debug, a `fdroid` powstaje niepodpisany. Bez parametrów `-PversionCode`/`-PversionName` wersja pochodzi z pliku `VERSION` (1.4.0 → kod 10400). Opisy do sklepów są w `fastlane/metadata/android` (pl-PL, en-US).

## Prywatność

Polityka prywatności: [`docs/privacy.html`](docs/privacy.html) (strona projektu). Aplikacja nie ma kont, reklam ani analityki.

## Licencja

MIT

---

**Projekt i wykonanie: [redzikowski.com](https://redzikowski.com)**

<a href="https://buycoffee.to/adamredzikowski" target="_blank"><img src="https://buycoffee.to/static/img/share/share-button-dark--pl.png" style="width: 351px; height: 92px" width="351" height="92" alt="Postaw kawę dla adamredzikowski na buycoffee.to"></a>
<a href="https://paypal.me/AdamRedzikowski" target="_blank"><img src="https://img.shields.io/badge/PayPal-Wesprzyj%20przez%20PayPal-0070ba?style=for-the-badge&logo=paypal&logoColor=white" height="46" alt="Wesprzyj przez PayPal"></a>

## Plakaty

<!-- posters:start -->
<p align="center">
  <img src="docs/posters/android.png" alt="OpenExplorer – Android" width="460">
</p>

<p align="center"><a href="https://redzikowski.com/portfolio/openexplorer">redzikowski.com/portfolio/openexplorer</a></p>
<!-- posters:end -->
