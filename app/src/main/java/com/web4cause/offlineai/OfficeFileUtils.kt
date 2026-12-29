package com.web4cause.offlineai

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin OpenXML reader & writer for Word (.docx) and Excel (.xlsx) files.
 * Zero external dependencies — opens natively in Microsoft Office, Google Docs/Sheets,
 * LibreOffice, and WPS Office.
 */
object OfficeFileUtils {

    private val XML_TAG_REGEX = Regex("<[^>]+>")
    private val DOCX_PARAGRAPH_END_REGEX = Regex("</w:p>", RegexOption.IGNORE_CASE)
    private val DOCX_TEXT_REGEX = Regex("""<w:t(?:\s[^>]*)?>(.*?)</w:t>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val XLSX_SI_REGEX = Regex("""<si(?:\s[^>]*)?>(.*?)</si>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val XLSX_T_REGEX = Regex("""<t(?:\s[^>]*)?>(.*?)</t>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val XLSX_ROW_REGEX = Regex("""<row(?:\s[^>]*)?>(.*?)</row>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val XLSX_CELL_REGEX = Regex("""<c\b([^>]*)>(.*?)</c>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val XLSX_VAL_REGEX = Regex("""<v(?:\s[^>]*)?>(.*?)</v>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val XLSX_REF_ATTR_REGEX = Regex("""\br="([A-Z]+)\d+"""")
    private val XLSX_TYPE_ATTR_REGEX = Regex("""\bt="([^"]+)"""")
    private val NUMERIC_ENTITY_REGEX = Regex("""&#(x?[0-9a-fA-F]+);""")

    // ---------- .DOCX IMPORT ----------

    fun readDocxText(bytes: ByteArray): String {
        val entries = unzipEntries(bytes, setOf("word/document.xml"))
        val xml = entries["word/document.xml"] ?: return ""
        val paragraphs = DOCX_PARAGRAPH_END_REGEX.split(xml)
        return paragraphs.mapNotNull { para ->
            val runs = DOCX_TEXT_REGEX.findAll(para)
                .map { unescapeXml(it.groupValues[1]) }
                .joinToString("")
                .trim()
            runs.takeIf { it.isNotEmpty() }
        }.joinToString("\n")
    }

    // ---------- .XLSX IMPORT ----------

    fun readXlsxAsCsv(bytes: ByteArray, maxRows: Int = 200): String {
        val entries = unzipEntries(bytes, setOf("xl/sharedStrings.xml", "xl/worksheets/sheet1.xml"))
        val sheetXml = entries["xl/worksheets/sheet1.xml"] ?: return ""
        val sharedXml = entries["xl/sharedStrings.xml"].orEmpty()

        val sharedStrings = XLSX_SI_REGEX.findAll(sharedXml).map { si ->
            XLSX_T_REGEX.findAll(si.groupValues[1])
                .joinToString("") { unescapeXml(it.groupValues[1]) }
        }.toList()

        val rowsOut = mutableListOf<String>()
        for (rowMatch in XLSX_ROW_REGEX.findAll(sheetXml)) {
            if (rowsOut.size >= maxRows) break
            val cellsByCol = mutableMapOf<Int, String>()
            var maxCol = -1
            for (cellMatch in XLSX_CELL_REGEX.findAll(rowMatch.groupValues[1])) {
                val attrs = cellMatch.groupValues[1]
                val body = cellMatch.groupValues[2]
                val refLetters = XLSX_REF_ATTR_REGEX.find(attrs)?.groupValues?.get(1)
                val colIdx = if (refLetters != null) columnIndexFromLetters(refLetters) else (maxCol + 1)
                if (colIdx > maxCol) maxCol = colIdx

                val type = XLSX_TYPE_ATTR_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
                val value = when (type) {
                    "s" -> {
                        val idx = XLSX_VAL_REGEX.find(body)?.groupValues?.get(1)?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> {
                        XLSX_T_REGEX.findAll(body)
                            .joinToString("") { unescapeXml(it.groupValues[1]) }
                    }
                    "b" -> if (XLSX_VAL_REGEX.find(body)?.groupValues?.get(1) == "1") "TRUE" else "FALSE"
                    else -> XLSX_VAL_REGEX.find(body)?.groupValues?.get(1)?.let { unescapeXml(it) }.orEmpty()
                }.replace(Regex("\\s+"), " ").trim()

                cellsByCol[colIdx] = value
            }
            if (maxCol >= 0) {
                val line = (0..maxCol).joinToString(" | ") { cellsByCol[it].orEmpty() }
                if (line.any { it != '|' && it != ' ' }) {
                    rowsOut.add(line)
                }
            }
        }
        return rowsOut.joinToString("\n")
    }

    // ---------- .DOCX EXPORT ----------

    fun writeDocx(title: String, bodyText: String, outFile: File): File {
        outFile.parentFile?.mkdirs()
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
</Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
</Relationships>"""

        val coreProps = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/">
  <dc:title>${esc(title)}</dc:title>
  <dc:creator>Offline Ai • web4cause.com</dc:creator>
</cp:coreProperties>"""

        val paragraphsXml = buildString {
            // Document Title
            append("""<w:p><w:pPr><w:spacing w:after="200"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val="36"/><w:color w:val="0F172A"/></w:rPr><w:t xml:space="preserve">${esc(title)}</w:t></w:r></w:p>""")
            // Subtitle / Branding
            append("""<w:p><w:pPr><w:spacing w:after="240"/></w:pPr><w:r><w:rPr><w:sz w:val="18"/><w:color w:val="64748B"/></w:rPr><w:t xml:space="preserve">Generated by Offline Ai • web4cause.com</w:t></w:r></w:p>""")

            for (rawLine in bodyText.lines()) {
                val line = rawLine.trim()
                if (line.isEmpty()) {
                    append("""<w:p/>""")
                    continue
                }
                when {
                    line.startsWith("#") -> {
                        val heading = line.trimStart('#').trim()
                        append("""<w:p><w:pPr><w:spacing w:before="180" w:after="80"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val="26"/><w:color w:val="1D4ED8"/></w:rPr><w:t xml:space="preserve">${esc(heading)}</w:t></w:r></w:p>""")
                    }
                    line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") -> {
                        val bulletText = "• " + line.substring(2).trim()
                        append("""<w:p><w:pPr><w:ind w:left="360"/><w:spacing w:after="80"/></w:pPr><w:r><w:rPr><w:sz w:val="22"/><w:color w:val="1E293B"/></w:rPr><w:t xml:space="preserve">${esc(bulletText)}</w:t></w:r></w:p>""")
                    }
                    else -> {
                        append("""<w:p><w:pPr><w:spacing w:after="100"/></w:pPr><w:r><w:rPr><w:sz w:val="22"/><w:color w:val="1E293B"/></w:rPr><w:t xml:space="preserve">${esc(line)}</w:t></w:r></w:p>""")
                    }
                }
            }
        }

        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    $paragraphsXml
    <w:sectPr><w:pgSz w:w="12240" w:h="15840"/><w:pgMar w:top="1080" w:right="1080" w:bottom="1080" w:left="1080"/></w:sectPr>
  </w:body>
</w:document>"""

        ZipOutputStream(FileOutputStream(outFile)).use { zip ->
            writeEntry(zip, "[Content_Types].xml", contentTypes)
            writeEntry(zip, "_rels/.rels", rootRels)
            writeEntry(zip, "docProps/core.xml", coreProps)
            writeEntry(zip, "word/document.xml", documentXml)
        }
        return outFile
    }

    // ---------- .XLSX EXPORT ----------

    fun parseTableRows(text: String): List<List<String>> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("Sources:") }
        if (lines.isEmpty()) return listOf(listOf("Offline Ai Output"), listOf(text.trim()))

        // 1. Markdown pipe table
        val pipeLines = lines.filter { it.contains('|') }
        if (pipeLines.size >= 2) {
            val rows = pipeLines.mapNotNull { line ->
                val stripped = line.trim('|').trim()
                // Skip separator rows like |---|---|
                if (stripped.all { it == '-' || it == '|' || it == ':' || it == ' ' }) return@mapNotNull null
                stripped.split('|').map { it.trim() }
            }
            if (rows.isNotEmpty()) return rows
        }

        // 2. Comma-separated values
        if (lines.count { it.contains(',') } >= 2) {
            return lines.map { line -> line.split(',').map { it.trim().trim('"') } }
        }

        // 3. Fallback: two-column row list (Row #, Content)
        val out = mutableListOf(listOf("#", "Content"))
        lines.forEachIndexed { idx, line ->
            val cleaned = line.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
            out.add(listOf((idx + 1).toString(), cleaned))
        }
        return out
    }

    fun writeXlsx(sheetName: String, rows: List<List<String>>, outFile: File): File {
        outFile.parentFile?.mkdirs()
        val safeSheetName = sheetName
            .replace(Regex("""[\\/*?:\[\]]"""), " ")
            .trim()
            .take(31)
            .ifEmpty { "Sheet1" }

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

        val workbook = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="${esc(safeSheetName)}" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""

        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Calibri"/><color rgb="FF0F172A"/></font>
    <font><b/><sz val="11"/><name val="Calibri"/><color rgb="FFFFFFFF"/></font>
  </fonts>
  <fills count="3">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF1D4ED8"/></patternFill></fill>
  </fills>
  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="2">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
  </cellXfs>
</styleSheet>"""

        val sheetDataXml = buildString {
            rows.forEachIndexed { rIdx, row ->
                val rowNum = rIdx + 1
                append("""<row r="$rowNum">""")
                row.forEachIndexed { cIdx, cellVal ->
                    val cellRef = "${columnLetters(cIdx)}$rowNum"
                    val styleAttr = if (rIdx == 0) """ s="1"""" else ""
                    val numVal = if (rIdx > 0) cellVal.toDoubleOrNull() else null
                    if (numVal != null && cellVal.matches(Regex("""-?\d+(\.\d+)?"""))) {
                        append("""<c r="$cellRef"$styleAttr><v>${esc(cellVal)}</v></c>""")
                    } else {
                        append("""<c r="$cellRef" t="inlineStr"$styleAttr><is><t xml:space="preserve">${esc(cellVal)}</t></is></c>""")
                    }
                }
                append("""</row>""")
            }
        }

        val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>$sheetDataXml</sheetData>
</worksheet>"""

        ZipOutputStream(FileOutputStream(outFile)).use { zip ->
            writeEntry(zip, "[Content_Types].xml", contentTypes)
            writeEntry(zip, "_rels/.rels", rootRels)
            writeEntry(zip, "xl/workbook.xml", workbook)
            writeEntry(zip, "xl/_rels/workbook.xml.rels", workbookRels)
            writeEntry(zip, "xl/styles.xml", styles)
            writeEntry(zip, "xl/worksheets/sheet1.xml", sheetXml)
        }
        return outFile
    }

    // ---------- HELPERS ----------

    private fun unzipEntries(bytes: ByteArray, wanted: Set<String>, maxEntryBytes: Int = 5 * 1024 * 1024): Map<String, String> {
        val result = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name in wanted) {
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (out.size() < maxEntryBytes) {
                        val r = zis.read(buf, 0, minOf(buf.size, maxEntryBytes - out.size()))
                        if (r <= 0) break
                        out.write(buf, 0, r)
                    }
                    result[entry.name] = out.toString("UTF-8")
                }
                zis.closeEntry()
                if (result.size == wanted.size) break
            }
        }
        return result
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun columnLetters(colIndex: Int): String {
        var n = colIndex + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    private fun columnIndexFromLetters(letters: String): Int {
        var col = 0
        for (ch in letters.uppercase()) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun esc(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\t', '\n', '\r' -> append(' ')
                else -> if (ch.code >= 0x20) append(ch)
            }
        }
    }

    private fun unescapeXml(raw: String): String {
        val base = raw
            .replace(XML_TAG_REGEX, "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
        return NUMERIC_ENTITY_REGEX.replace(base) { match ->
            val v = match.groupValues[1]
            val code = if (v.startsWith("x", true)) v.substring(1).toIntOrNull(16) else v.toIntOrNull(10)
            if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else " "
        }
    }
}
