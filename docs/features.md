# Funktionen

Unter **Überarbeiten** stehen **Verständlicher schreiben** und fünf Zusammenfassungen zur Verfügung. Die Zusammenfassung kann einen Satz, drei Sätze, einen Absatz, eine Seite oder eine Management Summary liefern.

LanguageTool prüft den Text nach einer kurzen Eingabepause. Unter **Prüfen** lassen sich Korrekturen übernehmen, die Textsprache ändern und der Richtlinien-Advisor öffnen. Das persönliche Wörterbuch wird im lokalen Browserspeicher geführt. Verfügbar sind automatische Spracherkennung, Deutsch (Schweiz), Französisch, Italienisch, Englisch (USA) und Englisch (UK).

## Advisor und Diff

Unter **Prüfen → Richtlinien** stehen fünf Demo-Regelwerke mit PDF-Quellen und **BJD – Regierungsratsbeschluss (Entwurf)** zur Wahl. Für eigenen deutschsprachigen RRB-Fliesstext prüft BJD acht Kürzel sowie Prozent- und Promilleabstände lokal. Vier LLM-Regeln ergänzen die Prüfung. **Fachtechnisches Geschäft** und **Rechtsgeschäft** ergänzen je zwei weitere LLM-Regeln. Die Prüfung schützt erkennbare «Zitate» und URLs. Sie erkennt weder ganze Dokumenttypen noch unmarkierte Fremdtexte zuverlässig. Die beiden kantonalen Leitfäden lassen sich separat öffnen.

Der Advisor zeigt den Fortschritt und kennzeichnet unvollständige Prüfungen. Jeder Befund zeigt die exakte Fundstelle, eine Begründung und die Quelle. Demos verlinken die PDF-Seite, BJD nennt die Regel-ID. Wenn bei der Prüfung ein konkreter Ersatz oder eine Löschung vorgeschlagen wurde, lässt sich der Befund für die Vorschau auswählen. Überlappende Alternativen bleiben sichtbar und lassen sich einzeln auswählen, sobald der bisher gewählte Vorschlag abgewählt ist. Eigene Regelwerke lassen sich als [JSON-/PDF-Paare bündeln](advisor-authoring.md).

Der Browser erstellt den Diff für die ausgewählten Advisor-Befunde lokal. Änderungen aus **Überarbeiten** nutzen dieselbe Vorschau. Änderungen lassen sich einzeln oder gesammelt annehmen und ablehnen. Die Übernahme erfolgt in einer rückgängig machbaren Editortransaktion. Fehler, Ablehnung und ein erreichtes Diff-Ressourcenlimit erhalten den Originaltext.

## Dokumente und Statistik

Der Import unterstützt PDF, DOCX, PPTX, XLSX, HTML, Markdown, AsciiDoc, TXT, PNG, JPG/JPEG und TIF/TIFF. Der extrahierte Text ersetzt den Editorinhalt und behält Absatzumbrüche. OCR verwendet die gewählte Textsprache, bei automatischer Erkennung Deutsch. Die Standard-Uploadgrenze beträgt 20 MB.

Für LanguageTool, Advisor und **Überarbeiten** gilt eine eigene Textgrenze von standardmässig 50'000 Zeichen. Längere Texte bleiben vollständig im Editor. Textbuddy zeigt die Grenze an und pausiert die Prüfung, bis der Text wieder innerhalb der Grenze liegt. Bearbeiten, Kopieren, Statistik und DOCX-Export bleiben verfügbar.

Beim Einfügen übernimmt der Editor den verfügbaren Klartext aus der Zwischenablage mitsamt Leerraum und Absatzumbrüchen. Die Werkzeugleiste bietet Undo und Redo, Kopieren, DOCX-Export und Textstatistik. Der Export schreibt jede Textzeile als Word-Absatz. Die Statistik zeigt unter anderem Wörter, Sätze und Silben. Bei **Deutsch (Schweiz)** zeigt sie den Amstad-Flesch-Wert. **Verständlicher schreiben** zeigt dann auch einen Vergleich der formalen Lesbarkeit vor und nach der Überarbeitung.

LanguageTool und Dokumentimport verarbeiten Eingaben lokal. Textbuddy speichert Text und Uploads serverseitig nicht dauerhaft. Bei LLM-Aktionen werden die dafür erforderlichen Inhalte an den konfigurierten Provider gesendet. Auch bei BJD erhält der Provider den Eingabetext. Prüfe Entwurfsvorschläge vor der Übernahme fachlich.
