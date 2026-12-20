# Textbuddy – Projektstand vom 20. Dezember 2026

Dieser Stand bezieht sich auf [`077d00d`](https://github.com/edigonzales/textbuddy/commit/077d00dc8a35d5778222d785c9f46d50ab06a644) auf `main`. **P1 ist in der Webanwendung umgesetzt.** Der BJD Style Guide bleibt ein Entwurf. Die fachliche Abnahme der Vorschläge mit einem produktiven Sprachmodell steht aus.

## Was die Webanwendung kann

- **Schreiben und importieren** – Der Editor übernimmt Klartext aus der Zwischenablage und aus Dokumenten, auch aus Scans mit lokaler OCR. Er bietet Textstatistik, Undo und Redo sowie DOCX-Export. Das ursprüngliche Dokumentlayout geht beim Import verloren.
- **Prüfen** – LanguageTool prüft Rechtschreibung und Stil lokal. Der Richtlinien-Advisor bietet fünf Demo-Regelwerke mit PDF-Quellen oder das BJD-Profil für Regierungsratsbeschlüsse (RRB).
- **Überarbeiten** – Ein Sprachmodell kann Texte verständlicher formulieren oder in fünf Varianten zusammenfassen. Änderungen lassen sich in der Vorschau einzeln oder gesammelt annehmen und ablehnen.

## BJD-Prüfung in P1

Unter **Prüfen → Richtlinien → BJD – Regierungsratsbeschluss (Entwurf)** ist RRB gesetzt. **Fachtechnisches Geschäft** (FACH) und **Rechtsgeschäft** (RECHT) lassen sich unabhängig ergänzen. Eine Regel läuft pro Prüfung höchstens einmal.

| Auswahl | Lokale Regeln | LLM-Regeln | Gesamt |
| --- | ---: | ---: | ---: |
| RRB | 2 | 4 | 6 |
| RRB + FACH | 2 | 6 | 8 |
| RRB + RECHT | 2 | 6 | 8 |
| RRB + FACH + RECHT | 2 | 8 | 10 |

Die [zehn Regeln aus dem BJD-Register 0.3.0](src/main/resources/advisor/rules.yaml) gelten für eigenen deutschsprachigen RRB-Fliesstext. Java prüft acht Mehrwortabkürzungen und die Abstände vor Prozent- und Promillezeichen. Das Sprachmodell prüft unter anderem Ton, Zuständigkeiten und Modalität. Die beiden kantonalen PDFs zum [gendergerechten Schreiben](src/main/resources/advisor/docs/Genderleitfaden.pdf) und zur [Gesetzestechnik](src/main/resources/advisor/docs/Richtl-Gesetzestechn-A5-Stand-Januar_2019.pdf) lassen sich separat nachlesen.

Der Advisor schützt erkennbare «Zitate» und URLs. Die Erkennung juristischer Verweise ist heuristisch. Eine vollständige Dokumenterkennung, die Erkennung unmarkierter Fremdtexte und ein amtlicher Rechtsabgleich sind ausserhalb von P1.

## Textintegrität und Betrieb

Der unveränderte Klartext bestimmt die Fundstellen. Der Server prüft die vom Sprachmodell gemeldeten Stellen auf Eindeutigkeit. Verworfene, widersprüchliche oder abgeschnittene Befunde führen zur Kennzeichnung **Prüfung unvollständig**. Vor Vorschau und Übernahme prüft der Browser den Textstand. Alle übernommenen Änderungen lassen sich gemeinsam rückgängig machen.

Die [Webanwendung](docs/architecture.md) kombiniert Java 25, Spring Boot MVC und JTE mit TypeScript und Tiptap. LanguageTool und Kreuzberg laufen eingebettet. Textbuddy speichert Texte und Uploads serverseitig nicht dauerhaft. Im Provider-Modus erhält der externe LLM-Dienst auch bei der BJD-Prüfung den Eingabetext. Der zentrale Betrieb nutzt OIDC und CSRF-Schutz. Der anmeldefreie Entwicklungsmodus ist auf Loopback beschränkt.

## Separate Office-Prototypen

Die [DOCX- und Word-Versuche](prototypes/rrb/README.md) erproben Kommentare und nachverfolgte Änderungen anhand vorgegebener Befunde. Das [Euro-Office-Plugin](prototypes/rrb/euro-office/README.md) prüft den Haupttext über die lokale LanguageTool-Schnittstelle und markiert Fundstellen, ohne das Dokument zu ändern. Die BJD-Profilwahl gehört zum Webeditor.

## Prüfstand und Kurztest

Am 20. Dezember 2026 lief der [reguläre Prüflauf](README.md#prüfen-und-paketieren) erfolgreich durch. Der Build erzeugte JAR und Installer-ZIP. Alle 154 JUnit-Tests einschliesslich lokaler Bild- und PDF-OCR, 29 Node-Tests und 43 Playwright-Tests in Chromium bestanden. Die LLM-Tests verwendeten den Stub und lokale HTTP-Mocks. Die [manuelle Prüfung der Barrierefreiheit](docs/accessibility.md#manuelle-abnahme-pro-release) bleibt ein eigener Schritt.

1. Mit `./dev.sh` starten und [Textbuddy lokal öffnen](http://127.0.0.1:8080).
2. `Der Anteil beträgt z.B. 25%.` eingeben und die BJD-Prüfung mit RRB starten.
3. Beide Vorschläge in der Vorschau annehmen. Das Ergebnis lautet `Der Anteil beträgt z. B. 25 %.`
4. Einmal Undo ausführen. Der ursprüngliche Satz muss wieder vollständig im Editor stehen.

Weitere Details stehen in [Funktionen](docs/features.md), [Regelpflege](docs/advisor-authoring.md) und [Betrieb einschliesslich OCR](docs/operations.md#lokale-ocr).
