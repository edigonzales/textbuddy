# RRB-Prototypen

Zwei eigenständige Versuche bearbeiten dieselbe synthetische [RRB-Datei](fixtures/rrb.docx) anhand der [vorgegebenen Befunde](cases.tsv). Das DOCX-Programm arbeitet auf einer neuen Ausgabedatei. Das Add-in arbeitet in der geöffneten Testkopie. Verwende für jeden Versuch mit Kommentar oder Revision wieder eine frische Kopie.

| Fall | Erwartetes Ergebnis |
| --- | --- |
| `klammer` | Vor `BBl 2099 123` eine öffnende Klammer einfügen oder den Beleg kommentieren. Das geschützte Leerzeichen nach `Fr.` gehört zum Prüftext. |
| `jahr` | Nur die fett gesetzte Jahreszahl im Absatz zur Musterverordnung ersetzen. Die Jahreszahl im Tätigkeitsbericht bleibt erhalten. |
| `mehrdeutig` | Zwei identische Absätze zur manuellen Prüfung melden. |
| `format` | Die gemischt formatierte Fundstelle zur manuellen Prüfung melden. |
| `veraltet` | Den im Testdokument geänderten Absatz zur manuellen Prüfung melden. |

Die TSV-Zeilen bezeichnen einen exakten Haupttextabsatz und einen dort eindeutigen Textausschnitt. Einfügungen erfolgen vor dem Ausschnitt. Der Prüftext und die Fundstelle werden vor jedem Word-Eingriff neu geprüft. Die Prototypen weisen Dokumente mit vorhandenen Kommentar- oder Revisionsmarken im geprüften Bereich als manuell zu prüfen aus.

## DOCX mit Java 25

Befehle ab Repository-Wurzel. Für jeden Lauf einen freien Ausgabepfad verwenden.

```sh
java prototypes/rrb/docx/DocxPrototypeTest.java
java prototypes/rrb/docx/DocxPrototype.java \
  prototypes/rrb/fixtures/rrb.docx prototypes/rrb/cases.tsv \
  jahr revision /tmp/rrb-jahr.docx
java prototypes/rrb/docx/DocxPrototype.java \
  prototypes/rrb/fixtures/rrb.docx prototypes/rrb/cases.tsv \
  klammer comment /tmp/rrb-kommentar.docx
```

Für eine nachverfolgte Einfügung `klammer revision` wählen. `noop revision` kopiert die Datei bytegleich. Das Programm lehnt unsichere Fälle mit einer Meldung ab.

## Add-in in Word im Web

Befehle ab Repository-Wurzel. Der Vite-Server bindet an `localhost:3000` und verwendet ein im Browser vertrauenswürdiges Entwicklungszertifikat. Die Pfade lassen sich mit `RRB_WORD_CERT` und `RRB_WORD_KEY` setzen.

```sh
npm ci --prefix frontend
npm ci --prefix playwright
npx --prefix playwright playwright install chromium
node frontend/node_modules/typescript/bin/tsc -p prototypes/rrb/word-addin/tsconfig.json
node frontend/node_modules/tsx/dist/cli.mjs --test prototypes/rrb/word-addin/cases.test.ts
node frontend/node_modules/vite/bin/vite.js build --config prototypes/rrb/word-addin/vite.config.mjs
node --test prototypes/rrb/word-addin/taskpane.test.mjs
node frontend/node_modules/vite/bin/vite.js --config prototypes/rrb/word-addin/vite.config.mjs
```

[Microsofts Entwicklungszertifikate](https://github.com/OfficeDev/Office-Addin-Scripts/tree/master/packages/office-addin-dev-certs) verwenden standardmässig `~/.office-addin-dev-certs/localhost.crt` und `localhost.key`. Prüfe zuerst `https://localhost:3000/` im selben Browser. In einer offenen synthetischen Testkopie über **Home → Add-ins → More Add-ins → My Add-ins → Manage My Add-ins → Upload My Add-in** das [Manifest](word-addin/manifest.xml) laden. Falls der Browser nach lokalem Gerätezugriff fragt, muss der Word-Host den lokalen Server für den Test erreichen dürfen. Im Aufgabenbereich den Fall wählen und **Prüftext lesen** ausführen. Anschliessend die Fundstelle zeigen, kommentieren oder eine Revision einfügen. [Microsoft-Anleitung zum lokalen Testen](https://learn.microsoft.com/en-us/office/dev/add-ins/testing/debug-add-ins-in-office-online)

## Abnahme

Die Java-Prüfung vergleicht die Ausgabebytes im Leerlauf, die entpackten Bytes unbeteiligter Paketbestandteile, die Kommentarverankerung und die XML-Struktur der Revisionen. Sie prüft Text und Formatierung beim simulierten Annehmen und Ablehnen. Der Chromium-Test verwendet das gemeinsame DOCX und simuliert die Office.js-Aufrufe. Er prüft die Fundstellen, die Schutzfälle und die Rückstellung des Überarbeitungsmodus. In Word die Kommentarverankerung sowie das Annehmen und Ablehnen an separaten Kopien kontrollieren. Dazu die betroffene Jahreszahl, den unveränderten Tätigkeitsbericht, die Kopf- und Fusszeile, die Nummerierung und die Tabelle mit dem Original vergleichen.

Am 26. November 2026 öffnete Word im Web die Java-Ausgaben ohne Reparaturmeldung. Word zeigte den nativen Kommentar zum Musterbeleg. Beim Annehmen der Revision erhielt die Musterverordnung in einer Testkopie die Jahreszahl 2022. Beim Ablehnen erschien in der zweiten Kopie wieder 2021. Die Jahreszahl des Tätigkeitsberichts blieb in beiden Kopien 2021.

Das persönliche Microsoft-Konto lud sowohl Microsofts Hello-World-Add-in als auch das Textbuddy-Manifest. Die native Prüfung der Textbuddy-Aktionen in Word steht aus. Firefox verlangt dafür die Freigabe des lokalen Zugriffs durch OneDrive.

Die integrierte LanguageTool-Prüfung meldet die fehlende Klammer im synthetischen Satz als `UNPAIRED_BRACKETS`. Sie liefert dafür keinen Ersatztext. Den korrekt geklammerten Beleg und den Listenmarker `a)` beanstandet diese Regel im Test nicht. Das RRB-Prüfprofil und der amtliche Datumsabgleich gehören zur Pilotetappe mit fachlich freigegebener Erlassreferenz.
