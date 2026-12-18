package com.informeguard.app

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DocumentExporter {

    /**
     * Genera un PDF sencillo multipágina con el texto del borrador.
     */
    fun exportarPdf(context: Context, outputUri: Uri, texto: String) {
        val pdfDocument = PdfDocument()
        val anchoPagina = 595 // A4 en puntos
        val altoPagina = 842
        val margen = 48f
        val anchoTexto = (anchoPagina - margen * 2).toInt()

        val textPaint = TextPaint().apply {
            color = Color.BLACK
            textSize = 11f
            isAntiAlias = true
        }

        val layout = StaticLayout.Builder
            .obtain(texto, 0, texto.length, textPaint, anchoTexto)
            .setLineSpacing(4f, 1.15f)
            .build()

        val altoUtil = (altoPagina - margen * 2).toInt()
        var lineaActual = 0
        var numeroPagina = 1

        while (lineaActual < layout.lineCount) {
            val pageInfo = PdfDocument.PageInfo.Builder(anchoPagina, altoPagina, numeroPagina).create()
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas

            val yInicio = layout.getLineTop(lineaActual)
            var ultimaLinea = lineaActual
            while (ultimaLinea < layout.lineCount &&
                (layout.getLineBottom(ultimaLinea) - yInicio) <= altoUtil
            ) {
                ultimaLinea++
            }
            if (ultimaLinea == lineaActual) ultimaLinea++

            canvas.save()
            canvas.translate(margen, margen - yInicio)
            canvas.clipRect(0f, yInicio.toFloat(), anchoTexto.toFloat(), layout.getLineBottom(ultimaLinea - 1).toFloat())
            layout.draw(canvas)
            canvas.restore()

            // Pie de página discreto
            val piePaint = Paint().apply {
                color = Color.DKGRAY
                textSize = 9f
                isAntiAlias = true
            }
            canvas.drawText("Página $numeroPagina", anchoPagina - margen - 48f, altoPagina - 24f, piePaint)

            pdfDocument.finishPage(page)
            lineaActual = ultimaLinea
            numeroPagina++
        }

        context.contentResolver.openOutputStream(outputUri)?.use { out ->
            pdfDocument.writeTo(out)
        }
        pdfDocument.close()
    }

    /**
     * Genera un archivo .docx válido desde cero sin necesidad de plantilla previa.
     */
    fun exportarDocx(context: Context, outputUri: Uri, texto: String) {
        val parrafosXml = texto.lines().joinToString("") { linea ->
            val segura = escaparXml(linea)
            "<w:p><w:r><w:t xml:space=\"preserve\">$segura</w:t></w:r></w:p>"
        }

        val contentTypes = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
            append("""<Default ContentType="application/vnd.openxmlformats-package.relationships+xml" Extension="rels"/>""")
            append("""<Default ContentType="application/xml" Extension="xml"/>""")
            append("""<Override ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml" PartName="/word/document.xml"/>""")
            append("""</Types>""")
        }

        val nsRels = "http://schemas.openxmlformats.org/package/2006/relationships"
        val relTypeDoc = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="$nsRels"><Relationship Id="rId1" Target="word/document.xml" Type="$relTypeDoc"/></Relationships>"""

        val nsW = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="$nsW"><w:body>$parrafosXml<w:sectPr/></w:body></w:document>"""

        context.contentResolver.openOutputStream(outputUri)?.use { out ->
            ZipOutputStream(out).use { zip ->
                escribirEntrada(zip, "[Content_Types].xml", contentTypes)
                escribirEntrada(zip, "_rels/.rels", rels)
                escribirEntrada(zip, "word/document.xml", documentXml)
            }
        }
    }

    private fun escribirEntrada(zip: ZipOutputStream, nombre: String, contenido: String) {
        zip.putNextEntry(ZipEntry(nombre))
        zip.write(contenido.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    private fun escaparXml(texto: String): String {
        return texto
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
