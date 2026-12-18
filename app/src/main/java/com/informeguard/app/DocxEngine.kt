package com.informeguard.app

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object DocxEngine {

    /**
     * Toma un machote .docx (templateUri), reemplaza las etiquetas {{CLAVE}}
     * dentro de word/document.xml y escribe el archivo resultante en outputUri.
     */
    fun generarDesdePlantilla(
        context: Context,
        templateUri: Uri,
        outputUri: Uri,
        reemplazos: Map<String, String>
    ): Int {
        var totalReemplazos = 0

        context.contentResolver.openInputStream(templateUri)?.use { inputStream ->
            context.contentResolver.openOutputStream(outputUri)?.use { outputStream ->
                ZipInputStream(inputStream).use { zipIn ->
                    ZipOutputStream(outputStream).use { zipOut ->
                        var entry: ZipEntry? = zipIn.nextEntry
                        while (entry != null) {
                            val newEntry = ZipEntry(entry.name)
                            zipOut.putNextEntry(newEntry)

                            if (entry.name == "word/document.xml") {
                                val xmlOriginal = leerBytesComoTexto(zipIn)
                                var xmlModificado = xmlOriginal

                                reemplazos.forEach { (etiqueta, valor) ->
                                    val valorSeguro = escaparXml(valor)
                                    val ocurrencias = contarOcurrencias(xmlModificado, etiqueta)
                                    if (ocurrencias > 0) {
                                        xmlModificado = xmlModificado.replace(etiqueta, valorSeguro)
                                        totalReemplazos += ocurrencias
                                    }
                                }

                                zipOut.write(xmlModificado.toByteArray(StandardCharsets.UTF_8))
                            } else {
                                zipIn.copyTo(zipOut)
                            }

                            zipOut.closeEntry()
                            zipIn.closeEntry()
                            entry = zipIn.nextEntry
                        }
                    }
                }
            } ?: throw IllegalStateException("No se pudo abrir el archivo de salida.")
        } ?: throw IllegalStateException("No se pudo leer la plantilla .docx.")

        return totalReemplazos
    }

    private fun leerBytesComoTexto(zipIn: ZipInputStream): String {
        val buffer = ByteArrayOutputStream()
        zipIn.copyTo(buffer)
        return buffer.toString(StandardCharsets.UTF_8.name())
    }

    private fun escaparXml(texto: String): String {
        return texto
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun contarOcurrencias(texto: String, subcadena: String): Int {
        if (subcadena.isEmpty()) return 0
        var count = 0
        var index = texto.indexOf(subcadena)
        while (index != -1) {
            count++
            index = texto.indexOf(subcadena, index + subcadena.length)
        }
        return count
    }
}
