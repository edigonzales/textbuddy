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

Die Java-Prüfung vergleicht die Ausgabebytes im Leerlauf, die entpackten Bytes unbeteiligter Paketbestandteile, die Kommentarverankerung und die XML-Struktur der Revisionen. Sie prüft Text und Formatierung beim simulierten Annehmen und Ablehnen. Der Chromium-Test verwendet das gemeinsame DOCX und simuliert die Office.js-Aufrufe. Er prüft die Fundstellen, die Schutzfälle und die Rückstellung des Überarbeitungsmodus.

### Test in Word im Web

Drei frische Kopien der synthetischen Vorlage öffnen. In jeder Kopie muss der Aufgabenbereich «Word ist verbunden» melden.

| Kopie | Ablauf und erwartetes Ergebnis |
| --- | --- |
| A | `mehrdeutig` lesen. Der Aufgabenbereich meldet «Manuelle Prüfung» und deaktiviert die Schreibaktionen. Beide identischen Absätze bleiben unverändert. Dann `klammer` lesen, die Fundstelle zeigen und einen Kommentar einfügen. Word verankert den Kommentar an `BBl 2099 123`. Der Beleg bleibt unverändert. |
| B | `jahr` lesen, die Fundstelle zeigen und eine Revision einfügen. Word markiert die fett gesetzte Jahreszahl der Musterverordnung. Alle Teile der Revision in Word annehmen. Danach steht dort fett `2022`. |
| C | `jahr` auf einer frischen Kopie wie in B prüfen. Alle Teile der Revision in Word ablehnen. Danach steht dort wieder fett `2021`. |

In B und C muss die Änderungsverfolgung vor und nach dem Einfügen ausgeschaltet sein. Im Tätigkeitsbericht bleibt `2021` stehen. Kopf- und Fusszeile, Nummerierung und Tabelle mit der Vorlage vergleichen.

### Beobachtete Ergebnisse

Am 26. November 2026 öffnete Word im Web die Java-Ausgaben ohne Reparaturmeldung. Word zeigte den nativen Kommentar zum Musterbeleg. Beim Annehmen der Revision erhielt die Musterverordnung in einer Testkopie die Jahreszahl 2022. Beim Ablehnen erschien in der zweiten Kopie wieder 2021. Die Jahreszahl des Tätigkeitsberichts blieb in beiden Kopien 2021.

Das persönliche Microsoft-Konto lud sowohl Microsofts Hello-World-Add-in als auch das Textbuddy-Manifest. Für die Abnahme wurden drei Kopien derselben Vorlage in OneDrive hochgeladen. Firefox erreichte den lokalen Aufgabenbereich über HTTPS. Nach dem Laden des Textbuddy-Manifests in Kopie A fragte Firefox nach der Freigabe für den lokalen Gerätezugriff durch `onedrive.live.com`. Die Fälle A, B und C stehen in Word im Web aus. Die Java-25-Prüfung, die TypeScript-Prüfung und die Add-in-Tests mit simuliertem Office.js liefen erfolgreich.

Die integrierte LanguageTool-Prüfung meldet die fehlende Klammer im synthetischen Satz als `UNPAIRED_BRACKETS`. Sie liefert dafür keinen Ersatztext. Den korrekt geklammerten Beleg und den Listenmarker `a)` beanstandet diese Regel im Test nicht. Das RRB-Prüfprofil und der amtliche Datumsabgleich gehören zur Pilotetappe mit fachlich freigegebener Erlassreferenz.
