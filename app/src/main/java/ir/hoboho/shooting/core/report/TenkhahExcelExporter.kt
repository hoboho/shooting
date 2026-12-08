package ir.hoboho.shooting.core.report

import ir.hoboho.shooting.core.format.DateFormatter
import ir.hoboho.shooting.domain.finance.FinancialExpense
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports the company petty-cash sheet layout.
 * Values are written as Persian text so digit rendering is stable across Excel locales.
 */
object TenkhahExcelExporter {
    fun write(output: File, expenses: List<FinancialExpense>) {
        val items = expenses.sortedWith(compareBy<FinancialExpense> { it.dateEpochDay }.thenBy { it.id })
        val extraRows = (items.size - 31).coerceAtLeast(0)
        val expenseRowCount = 31 + extraRows
        val totalRow = 36 + extraRows
        val lastExpenseRow = 4 + items.size
        val totalRial = items.fold(0L) { total, expense ->
            Math.addExact(total, Math.multiplyExact(expense.amountToman, 10L))
        }

        val data = StringBuilder()
        fun addRow(row: Int, cells: String) {
            data.append("<row r=\"$row\" ht=\"19.5\" customHeight=\"1\">$cells</row>")
        }
        fun textCell(ref: String, value: String, style: Int = 2): String =
            "<c r=\"$ref\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(value.toPersianDigits())}</t></is></c>"
        fun emptyCell(ref: String, style: Int = 2): String = "<c r=\"$ref\" s=\"$style\"/>"

        // The original form reserves A1:B3 for the file number.
        addRow(1, textCell("A1", "2", 1) +
            textCell("C1", "شرکت سرمایه کارکنان ارتباطات و مخابرات(شسکام)", 1) +
            textCell("H1", "تنخواه دار:", 1))
        addRow(2, textCell("C2", "صورت ریز هزینه های قرارداد .شوتینگ فیبرنوری..کد ....................", 1) +
            textCell("H2", "شماره تنخواه:", 1))
        addRow(3, textCell("H3", "استان:", 1))
        addRow(4,
            textCell("A4", "ردیف", 1) +
                textCell("B4", "تاریخ:", 1) +
                textCell("C4", "نام و نام خانوادگی", 1) +
                textCell("E4", "شماره ملی", 1) +
                textCell("F4", "شرح هزینه ها", 1) +
                textCell("H4", "مبلغ (ريال)", 1) +
                textCell("I4", "کارمزد", 1),
        )

        repeat(expenseRowCount) { index ->
            val row = index + 5
            val expense = items.getOrNull(index)
            val cells = if (expense == null) {
                emptyCell("A$row") + emptyCell("B$row") + emptyCell("C$row") + emptyCell("D$row") +
                    emptyCell("E$row") + emptyCell("F$row") + emptyCell("G$row") +
                    emptyCell("H$row", 3) + emptyCell("I$row")
            } else {
                val rial = Math.multiplyExact(expense.amountToman, 10L)
                textCell("A$row", (index + 1).toString()) +
                    textCell("B$row", DateFormatter.format(expense.dateEpochDay)) +
                    emptyCell("C$row") + emptyCell("D$row") + emptyCell("E$row") +
                    textCell("F$row", expense.description) + emptyCell("G$row") +
                    textCell("H$row", persianInteger(rial), 3) + emptyCell("I$row")
            }
            addRow(row, cells)
        }

        addRow(
            totalRow,
            textCell("A$totalRow", "جمع هزینه ها", 1) +
                textCell("H$totalRow", persianInteger(totalRial), 3),
        )
        addRow(totalRow + 1, textCell("A${totalRow + 1}", "مانده موجودی تنخواه :", 1))
        addRow(totalRow + 2, textCell("A${totalRow + 2}", "نام و امضا تنخواه گردان", 1))
        addRow(
            totalRow + 3,
            textCell("A${totalRow + 3}", "نام و امضا تنخواه گردان", 1) +
                textCell("C${totalRow + 3}", "نام و امضا  تاییدکننده2", 1) +
                textCell("F${totalRow + 3}", "نام و امضا تایید کننده2", 1) +
                textCell("H${totalRow + 3}", "نام و امضا مدیرعامل", 1),
        )
        for (row in totalRow + 4..totalRow + 6) addRow(row, "")

        val merges = mutableListOf(
            "A1:B3", "C1:G1", "H1:I1", "C2:G2", "H2:I2", "C3:G3", "H3:I3",
            "C4:D4", "F4:G4",
        )
        for (row in 5..(4 + expenseRowCount)) {
            merges += "C$row:D$row"
            merges += "F$row:G$row"
        }
        merges += listOf(
            "A$totalRow:B$totalRow",
            "C$totalRow:G$totalRow",
            "C${totalRow + 1}:G${totalRow + 1}",
            "A${totalRow + 2}:B${totalRow + 2}",
            "C${totalRow + 2}:G${totalRow + 2}",
            "H${totalRow + 2}:I${totalRow + 2}",
            "A${totalRow + 3}:B${totalRow + 3}",
            "C${totalRow + 3}:E${totalRow + 3}",
            "F${totalRow + 3}:G${totalRow + 3}",
            "H${totalRow + 3}:I${totalRow + 3}",
            "C${totalRow + 4}:E${totalRow + 6}",
            "F${totalRow + 4}:G${totalRow + 6}",
            "H${totalRow + 4}:I${totalRow + 6}",
        )

        val sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<dimension ref="A1:I${totalRow + 6}"/>
<sheetViews><sheetView rightToLeft="1" workbookViewId="0"/></sheetViews>
<sheetFormatPr defaultRowHeight="19.5"/>
<cols>
<col min="1" max="1" width="8" customWidth="1"/>
<col min="2" max="2" width="14" customWidth="1"/>
<col min="3" max="5" width="14" customWidth="1"/>
<col min="6" max="7" width="20" customWidth="1"/>
<col min="8" max="8" width="18" customWidth="1"/>
<col min="9" max="9" width="14" customWidth="1"/>
</cols>
<sheetData>$data</sheetData>
<mergeCells count="${merges.size}">${merges.joinToString("") { "<mergeCell ref=\"$it\"/>" }}</mergeCells>
<pageMargins left="0.25" right="0.25" top="0.5" bottom="0.5" header="0.2" footer="0.2"/>
<pageSetup orientation="landscape" fitToWidth="1" fitToHeight="0"/>
</worksheet>"""

        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<fonts count="2">
<font><sz val="10"/><name val="Arial"/></font>
<font><b/><sz val="10"/><name val="Arial"/></font>
</fonts>
<fills count="2">
<fill><patternFill patternType="none"/></fill>
<fill><patternFill patternType="gray125"/></fill>
</fills>
<borders count="2">
<border><left/><right/><top/><bottom/><diagonal/></border>
<border>
<left style="thin"><color auto="1"/></left>
<right style="thin"><color auto="1"/></right>
<top style="thin"><color auto="1"/></top>
<bottom style="thin"><color auto="1"/></bottom>
<diagonal/>
</border>
</borders>
<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
<cellXfs count="4">
<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
<xf numFmtId="0" fontId="1" fillId="0" borderId="1" xfId="0" applyAlignment="1">
<alignment horizontal="center" vertical="center" readingOrder="2" wrapText="0" shrinkToFit="1"/>
</xf>
<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyAlignment="1">
<alignment horizontal="center" vertical="center" readingOrder="2" wrapText="0" shrinkToFit="1"/>
</xf>
<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyAlignment="1">
<alignment horizontal="center" vertical="center" readingOrder="2" wrapText="0" shrinkToFit="1"/>
</xf>
</cellXfs>
<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
</styleSheet>"""

        ZipOutputStream(FileOutputStream(output)).use { zip ->
            put(zip, "[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>""")
            put(zip, "_rels/.rels", """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""")
            put(zip, "xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
<calcPr calcMode="auto" fullCalcOnLoad="1"/>
</workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>""")
            put(zip, "xl/styles.xml", styles)
            put(zip, "xl/worksheets/sheet1.xml", sheet)
        }
    }

    private fun persianInteger(value: Long): String {
        val grouped = value.toString().reversed().chunked(3).joinToString("٬").reversed()
        return grouped.toPersianDigits()
    }

    private fun String.toPersianDigits(): String = map { char ->
        if (char in '0'..'9') ('۰'.code + (char.code - '0'.code)).toChar() else char
    }.joinToString("")

    private fun xml(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

    private fun put(zip: ZipOutputStream, name: String, value: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(value.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
}
