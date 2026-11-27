"""Regenerate rrb.docx from the shared cases with python-docx 1.2."""

import csv
from datetime import datetime, timezone
from io import BytesIO
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from docx import Document
from docx.enum.table import WD_CELL_VERTICAL_ALIGNMENT
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor


fixture_dir = Path(__file__).resolve().parent
with (fixture_dir.parent / "cases.tsv").open(encoding="utf-8", newline="") as source:
    cases = {case["id"]: case for case in csv.DictReader(source, delimiter="\t")}

doc = Document()
section = doc.sections[0]
section.page_width = Cm(21)
section.page_height = Cm(29.7)
section.left_margin = section.right_margin = Cm(2.7)
section.top_margin = section.bottom_margin = Cm(2.6)
section.header_distance = section.footer_distance = Cm(1.3)
section.header.paragraphs[0].text = "Musterkanton Linden · Synthetisches Testdokument"
section.footer.paragraphs[0].text = "RRB 2022-004 · Textbuddy"

for name, size in (("Normal", 11), ("Title", 26), ("Heading 1", 14), ("Header", 9), ("Footer", 9)):
    font = doc.styles[name].font
    font.name = "Arial"
    font.size = Pt(size)
    font.color.rgb = RGBColor(0, 0, 0)

title_border = doc.styles["Title"].element.find(".//" + qn("w:pBdr"))
if title_border is not None:
    title_border.getparent().remove(title_border)

metadata = doc.core_properties
metadata.title = "Synthetischer Regierungsratsbeschluss"
metadata.author = metadata.last_modified_by = "Textbuddy"
metadata.comments = ""
metadata.created = metadata.modified = datetime(2022, 5, 18, tzinfo=timezone.utc)

doc.add_paragraph("Regierungsratsbeschluss", "Title")
doc.add_paragraph("RRB 2022-004 vom 18. Mai 2022")
doc.add_heading("Versuch zum digitalen Aktenarchiv", level=1)
doc.add_paragraph("Das Archiv erprobt die Übernahme eines fiktiven Ablieferungsverzeichnisses.")
doc.add_paragraph("Der Tätigkeitsbericht 2021 bleibt Teil der Dokumentation.")
doc.add_paragraph(cases["klammer"]["paragraph"])

for case_id, pieces in (("jahr", ("20", "21")), ("format", ("A", "12"))):
    case = cases[case_id]
    before, after = case["paragraph"].split(case["anchor"])
    paragraph = doc.add_paragraph(before)
    paragraph.add_run(pieces[0]).bold = True
    second_run = paragraph.add_run(pieces[1])
    if case_id == "jahr":
        second_run.bold = True
    else:
        second_run.italic = True
    paragraph.add_run(after)

doc.add_heading("Beschluss", level=1)
doc.add_paragraph("Das Archiv führt den Versuch durch.", "List Number")
doc.add_paragraph(cases["mehrdeutig"]["paragraph"])
doc.add_paragraph(cases["mehrdeutig"]["paragraph"])
doc.add_paragraph("Die Auswertung endet am 31. Juli 2022.")

table = doc.add_table(rows=3, cols=2, style="Table Grid")
for border in table.style.element.find(".//" + qn("w:tblBorders")):
    border.set(qn("w:color"), "D9D9D9")

table_margins = OxmlElement("w:tblCellMar")
for edge in ("top", "bottom"):
    margin = OxmlElement(f"w:{edge}")
    margin.set(qn("w:w"), "80")
    margin.set(qn("w:type"), "dxa")
    table_margins.append(margin)
table._tbl.tblPr.append(table_margins)

for row_index, values in enumerate((("Aufgabe", "Zuständig"), ("Testakten bereitstellen", "Archiv"),
                                   ("Versuch auswerten", "Projektleitung"))):
    for cell, value in zip(table.rows[row_index].cells, values):
        cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER
        cell.paragraphs[0].add_run(value).bold = row_index == 0
        if row_index == 0:
            shading = OxmlElement("w:shd")
            shading.set(qn("w:fill"), "ECECEC")
            cell._tc.get_or_add_tcPr().append(shading)

package = BytesIO()
doc.save(package)
with ZipFile(package) as original, ZipFile(fixture_dir / "rrb.docx", "w") as result:
    for name in original.namelist():
        entry = ZipInfo(name, date_time=(2022, 5, 18, 0, 0, 0))
        result.writestr(entry, original.read(name), compress_type=ZIP_DEFLATED)
