package com.informeguard.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    PantallaFase2()
                }
            }
        }
    }
}

@Composable
fun PantallaFase2() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var textoExtraido by remember { mutableStateOf("") }
    var cifrasDetectadas by remember { mutableStateOf<List<String>>(emptyList()) }
    var plantillaUri by remember { mutableStateOf<Uri?>(null) }
    var estado by remember { mutableStateOf("Elige una imagen o PDF para extraer texto y cifras.") }
    var procesando by remember { mutableStateOf(false) }

    val selectorImagen = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            procesando = true
            estado = "Leyendo imagen con ML Kit (offline)..."
            textoExtraido = ""
            cifrasDetectadas = emptyList()

            try {
                val image = InputImage.fromFilePath(context, uri)
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val texto = visionText.text
                        textoExtraido = texto
                        cifrasDetectadas = extraerCifras(texto)
                        estado = if (texto.isBlank()) {
                            "No se detectó texto legible en la imagen."
                        } else {
                            "Imagen leída: ${cifrasDetectadas.size} cifras detectadas."
                        }
                        procesando = false
                    }
                    .addOnFailureListener { e ->
                        estado = "Error al leer la imagen: ${e.localizedMessage}"
                        procesando = false
                    }
            } catch (e: Exception) {
                estado = "No se pudo abrir la imagen: ${e.localizedMessage}"
                procesando = false
            }
        }
    }

    val selectorPdf = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            procesando = true
            estado = "Extrayendo texto exacto del PDF..."
            textoExtraido = ""
            cifrasDetectadas = emptyList()

            scope.launch {
                try {
                    val texto = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            PDDocument.load(stream).use { doc ->
                                PDFTextStripper().getText(doc)
                            }
                        } ?: ""
                    }
                    textoExtraido = texto.trim()
                    cifrasDetectadas = extraerCifras(textoExtraido)
                    estado = if (textoExtraido.isBlank()) {
                        "El PDF no contiene texto digital (puede ser escaneado)."
                    } else {
                        "PDF leído: ${cifrasDetectadas.size} cifras detectadas."
                    }
                } catch (e: Exception) {
                    estado = "Error al leer el PDF: ${e.localizedMessage}"
                } finally {
                    procesando = false
                }
            }
        }
    }

    val selectorPlantillaDocx = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            plantillaUri = uri
            estado = "Plantilla .docx cargada. Ya puedes exportar el informe."
        }
    }

    val guardarDocx = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        )
    ) { outputUri: Uri? ->
        val template = plantillaUri
        if (outputUri != null && template != null) {
            procesando = true
            estado = "Generando archivo .docx..."
            scope.launch {
                try {
                    val reemplazos = buildMap {
                        put("{{BLOQUE_RESUMEN}}", textoExtraido.ifBlank { "Sin texto extraído." })
                        cifrasDetectadas.forEachIndexed { index, cifra ->
                            put("{{CIFRA_${index + 1}}}", cifra)
                        }
                    }
                    val total = withContext(Dispatchers.IO) {
                        DocxEngine.generarDesdePlantilla(context, template, outputUri, reemplazos)
                    }
                    estado = "Word generado con éxito ($total etiquetas reemplazadas)."
                } catch (e: Exception) {
                    estado = "Error al generar el Word: ${e.localizedMessage}"
                } finally {
                    procesando = false
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "InformeGuard — Fase 2",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = estado,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { selectorImagen.launch("image/*") },
                enabled = !procesando,
                modifier = Modifier.weight(1f)
            ) {
                Text("Imagen")
            }
            Button(
                onClick = { selectorPdf.launch(arrayOf("application/pdf")) },
                enabled = !procesando,
                modifier = Modifier.weight(1f)
            ) {
                Text("PDF")
            }
        }

        OutlinedButton(
            onClick = {
                selectorPlantillaDocx.launch(
                    arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                )
            },
            enabled = !procesando,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (plantillaUri == null) "1. Seleccionar plantilla .docx"
                else "Plantilla .docx lista (cambiar)"
            )
        }

        Button(
            onClick = { guardarDocx.launch("informe_generado.docx") },
            enabled = !procesando && plantillaUri != null && textoExtraido.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("2. Generar Word (.docx)")
        }

        if (procesando) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (cifrasDetectadas.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Cifras detectadas (${cifrasDetectadas.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    cifrasDetectadas.forEachIndexed { i, cifra ->
                        Text(
                            text = "{{CIFRA_${i + 1}}} → $cifra",
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }

        if (textoExtraido.isNotBlank()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Texto extraído ({{BLOQUE_RESUMEN}})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = textoExtraido,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

fun extraerCifras(texto: String): List<String> {
    val patron = Regex(
        pattern = """(?:\$\s?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?(?:\s?(?:mil|millón|millones|mdp|mxn|usd))?|\b\d+(?:\.\d{1,2})?\s?%|\b\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?\s?(?:km|kms|m|ha|mil|millón|millones|mdp|pesos|dólares|habitantes|beneficiarios|obras|municipios)\b|\b\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?\b)""",
        option = RegexOption.IGNORE_CASE
    )
    return patron.findAll(texto)
        .map { it.value.trim() }
        .distinct()
        .toList()
}
