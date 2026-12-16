# Textbuddy in Euro-Office Desktop

Der Versuch ist für eine Kopie des [synthetischen RRB](../fixtures/rrb.docx) auf dem Mac ausgelegt. Erst **Dokument prüfen** sendet den Haupttext in Deutsch (Schweiz) an `http://127.0.0.1:8080/api/text-correction`. Der Server prüft den ganzen Text oder lehnt ihn bei Überschreitung der Textgrenze ab. Die Seitenleiste behält Text und Absatzzuordnung im Arbeitsspeicher. Sie kann Text auswählen und hat keine Schreibfunktionen.

## Bauen und testen

Ab Repository-Wurzel mit den [Entwicklungswerkzeugen](../../../README.md), Bash, curl, shasum und zip ausführen. Nach einem Gradle-`clean` das Plugin neu bauen.

```sh
npm ci --prefix frontend
npm ci --prefix playwright
npx --prefix playwright playwright install chromium
prototypes/rrb/euro-office/build.sh
node frontend/node_modules/tsx/dist/cli.mjs --test prototypes/rrb/euro-office/document.test.ts
node --test prototypes/rrb/euro-office/panel.test.mjs
```

Der Build prüft TypeScript und paketiert die Seitenleiste mit Vite. Er lädt [plugins.js aus Euro-Office](https://github.com/Euro-Office/plugins/blob/886b21ad311e8bde5dd0e5a41011c774c14b620d/sdkjs-plugins/v1/plugins.js) und den Apache-2.0-Lizenztext, prüft beide SHA-256-Summen und legt sie in `build/textbuddy.plugin` ab. Zur Laufzeit sind alle Ressourcen lokal. Der Chromium-Test öffnet das Paket und simuliert die Editor- und HTTP-Schnittstellen.

## Installation auf macOS

Euro-Office einmal starten und wieder beenden. Das Paket im Benutzerprofil in ein eigenes, neues Verzeichnis entpacken. Für ein Update vorher den bisherigen Textbuddy-Ordner aus dem Plugin-Verzeichnis verschieben.

```sh
target="$HOME/Library/Application Support/asc.euro-office.Euro-Office/data/sdkjs-plugins/{477DDD02-03F7-47E1-957A-8B02DD1ED580}"
mkdir "$target" && unzip -q build/textbuddy.plugin -d "$target"
```

Textbuddy mit `./dev.sh` im lokalen Modus mit LLM-Stub starten. Die RRB-Kopie in Euro-Office öffnen und unter **Plugins → Textbuddy** die Seitenleiste aufrufen. Für diese Desktop-Version ist `AscSimpleRequest` verfügbar. Der Prototyp braucht weder einen weiteren Server noch eine CORS-Freigabe. Eine Anmeldung am produktiven Dienst ist nicht vorgesehen.

**Deinstallation** – Euro-Office beenden. Im Finder mit ⇧⌘G den Ordner `~/Library/Application Support/asc.euro-office.Euro-Office/data/sdkjs-plugins/` öffnen. Ausschliesslich den Ordner `{477DDD02-03F7-47E1-957A-8B02DD1ED580}` in den Papierkorb verschieben und Euro-Office neu starten.

## Abnahme vom 16. Dezember 2026

Euro-Office Desktop 9.3.8 (Build 544) auf macOS mit Plugin 0.1.1 und der Browser wurden mit dem lokalen Textbuddy-Server und LanguageTool 6.7 in Deutsch (Schweiz) geprüft.

1. Die Testkopie öffnen und **Dokument prüfen** wählen. Bei unverändert 13 Absätzen und 564 UTF-16-Codeeinheiten blieb eine Tabelle ausgelassen. Die Seitenleiste zeigte genau einen Befund.
2. **Fundstelle zeigen** wählen. Euro-Office markierte ausschliesslich die schliessende Klammer `)` bei `[287, 288)` (`UNPAIRED_BRACKETS`).
3. Den gleichen Haupttext mit Absatzgrenzen im Browser prüfen. Auch dort blieb nur die Klammer markiert. In einer Gegenprobe mit «BBI» (grosses I) blieb die Rechtschreibmeldung erhalten. Bei «Beschluss» und dem Folgeabsatz «Das Archiv prüft Das Dokument.» blieb nur das zweite «Das» beanstandet.

Der Server akzeptiert `BBl` (kleines L) ausschliesslich für die Schweizer Rechtschreibregel. Die API liefert für das RRB noch drei Befunde. Erst die beiden Oberflächen kennen die echten Absatzanfänge und können dort die zwei Vorschläge «Das» → «das» ausblenden. Manuelle Zeilenumbrüche innerhalb eines Absatzes lösen diese Ausnahme nicht aus.

## Frühere Desktop-Abnahme vom 15. Dezember 2026

Getestet auf macOS 15.8.3 (Apple Silicon) mit Euro-Office Desktop 9.3.8 (Build 544), Plugin 0.1.0, Java 25 und eingebettetem LanguageTool 6.7.

1. Ohne laufendes Backend **Dokument prüfen** wählen. Die Seitenleiste meldete den nicht erreichbaren lokalen Server. Mit der testweise auf 123 gesetzten Servergrenze (`--textbuddy.input.max-text-length=123`) meldete sie «Text zu lang».
2. Mit regulärer Servergrenze erneut prüfen. Der übermittelte Text entsprach den 13 Haupttextabsätzen der Vorlage mit 564 UTF-16-Codeeinheiten. Eine Tabelle wurde als ausgelassen ausgewiesen. Kopf- und Fusszeilen blieben ausgeschlossen.
3. Für alle vier Befunde **Fundstelle zeigen** wählen. Die Auswahl traf jeweils genau den angegebenen Ausschnitt, einschliesslich des einzelnen Klammerzeichens und der beiden unterschiedlichen Absätze mit «Das».

| Text | Halb offener UTF-16-Bereich | Regel |
| --- | --- | --- |
| `Das` | `[88, 91)` | `DE_CASE` |
| `BBl` | `[275, 278)` | `SWISS_GERMAN_SPELLER_RULE` |
| `)` | `[287, 288)` | `UNPAIRED_BRACKETS` |
| `Das` | `[410, 413)` | `DE_CASE` |

4. In der Kopie von Hand einen Punkt nach «Beschluss» einfügen und erneut zur Klammer springen. Die Seitenleiste sperrte die Navigation mit «Dokument geändert». Eine neue Prüfung ergab 565 Codeeinheiten und drei Befunde.
5. Die manuelle Eingabe rückgängig machen und erneut prüfen. Wieder erschienen vier Befunde bei 564 Codeeinheiten. Text und Formatierung blieben beim Prüfen und Auswählen visuell unverändert. Nach dem Schliessen ohne Speichern waren Kopie und Vorlage bytegleich. Das Plugin blieb im Benutzerprofil installiert.

## Zuordnung und Folgerung für Word

Der Editor liefert für jeden direkt im Haupttext liegenden Absatz einschliesslich Überschriften und Listen ein abschliessendes CRLF. Wir entfernen genau diesen Abschluss und verbinden die Absätze mit je einem LF. Leerabsätze, manuelle Umbrüche, Tabulatoren und geschützte Leerzeichen bleiben erhalten. Automatische Nummerierung ist abgeschaltet. Tabellen und weitere übersprungene Elemente werden gezählt.

Vor jeder Auswahl liest derselbe Editorbefehl Text und Elementindizes erneut. Formatierungswechsel können die internen Positionen verschieben. Deshalb sucht er den eindeutigen Ausschnitt im ermittelten Absatz und vergleicht den tatsächlichen Bereichstext vor der Auswahl. Leere, mehrdeutige, absatzübergreifende und nicht verifizierbare Bereiche bleiben als «Manuell prüfen» sichtbar.

Der Browser setzt Bereiche synchron im Tiptap-Dokument um. Euro-Office führt Lesen und Auswählen über serialisierte Editorbefehle aus. Beide nutzen [`checkText`](../../../frontend/src/api/text-correction.ts) und den [Filter für Grossschreibung am Absatzanfang](../../../frontend/src/api/paragraph-case.ts). Eine gemeinsame `DocumentHost`-Schnittstelle würde derzeit keinen doppelten Ablauf entfernen. Für Word zuerst die Abbildung des Prüftexts auf Office.js-Bereiche und den erneuten Textvergleich im Word-Host prüfen.
