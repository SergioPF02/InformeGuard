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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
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
                    AppInformeGuard()
                }
            }
        }
    }
}

@Composable
fun AppInformeGuard() {
    val context = LocalContext.current
    val db = remember { RagDatabase(context) }

    var pestanaActual by remember { mutableIntStateOf(0) }
    var textoExtraido by remember { mutableStateOf("") }
    var ejemplosGuardados by remember { mutableStateOf(db.listarEjemplos()) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = pestanaActual) {
            Tab(
                selected = pestanaActual == 0,
                onClick = { pestanaActual = 0 },
                text = { Text("Analizar") }
            )
            Tab(
                selected = pestanaActual == 1,
                onClick = {
                    ejemplosGuardados = db.listarEjemplos()
                    pestanaActual = 1
                },
                text = { Text("Ejemplos (${ejemplosGuardados.size})") }
            )
        }

        if (pestanaActual == 0) {
            PantallaAnalizar(
                db = db,
                textoExtraido = textoExtraido,
                onTextoChange = { textoExtraido = it }
            )
        } else {
            PantallaEjemplos(
                db = db,
                ejemplos = ejemplosGuardados,
                textoActual = textoExtraido,
                onActualizarLista = { ejemplosGuardados = db.listarEjemplos() }
            )
        }
    }
}

@Composable
fun PantallaAnalizar(
    db: RagDatabase,
    textoExtraido: String,
    onTextoChange: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var textoEntrada by remember { mutableStateOf("") }
    var cifrasDetectadas by remember { mutableStateOf<List<String>>(emptyList()) }
    var ejemplosSugeridos by remember { mutableStateOf<List<EjemploInforme>>(emptyList()) }
    var plantillaUri by remember { mutableStateOf<Uri?>(null) }
    var estado by remember { mutableStateOf("Elige una imagen, un PDF o pega tu texto para analizar.") }
    var procesando by remember { mutableStateOf(false) }

    val selectorImagen = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            procesando = true
            estado = "Leyendo imagen con ML Kit (offline)..."
            onTextoChange("")
            cifrasDetectadas = emptyList()
            ejemplosSugeridos = emptyList()

            try {
                val image = InputImage.fromFilePath(context, uri)
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val texto = visionText.text
                        onTextoChange(texto)
                        textoEntrada = texto
                        cifrasDetectadas = extraerCifras(texto)
                        ejemplosSugeridos = if (texto.isNotBlank()) db.buscarSimilares(texto, 2) else emptyList()
                        estado = if (texto.isBlank()) {
                            "No se detectó texto legible en la imagen."
                        } else {
                            "Imagen leída: ${cifrasDetectadas.size} cifras | ${ejemplosSugeridos.size} ejemplos similares."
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
            onTextoChange("")
            cifrasDetectadas = emptyList()
            ejemplosSugeridos = emptyList()

            scope.launch {
                try {
                    val texto = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            PDDocument.load(stream).use { doc ->
                                PDFTextStripper().getText(doc)
                            }
                        } ?: ""
                    }
                    val limpio = texto.trim()
                    onTextoChange(limpio)
                    textoEntrada = limpio
                    cifrasDetectadas = extraerCifras(limpio)
                    ejemplosSugeridos = if (limpio.isNotBlank()) db.buscarSimilares(limpio, 2) else emptyList()
                    estado = if (limpio.isBlank()) {
                        "El PDF no contiene texto digital (puede ser escaneado)."
                    } else {
                        "PDF leído: ${cifrasDetectadas.size} cifras | ${ejemplosSugeridos.size} ejemplos similares."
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
            text = "InformeGuard — Analizar",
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

        OutlinedTextField(
            value = textoEntrada,
            onValueChange = { textoEntrada = it },
            label = { Text("O pega/escribe tu texto aquí") },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val limpio = textoEntrada.trim()
                    if (limpio.isNotBlank()) {
                        onTextoChange(limpio)
                        cifrasDetectadas = extraerCifras(limpio)
                        ejemplosSugeridos = db.buscarSimilares(limpio, 2)
                        estado = "Texto analizado: ${cifrasDetectadas.size} cifras | ${ejemplosSugeridos.size} ejemplos similares."
                    } else {
                        estado = "Primero escribe o pega algún texto."
                    }
                },
                enabled = !procesando,
                modifier = Modifier.weight(1f)
            ) {
                Text("Analizar texto")
            }
            OutlinedButton(
                onClick = {
                    textoEntrada = ""
                    onTextoChange("")
                    cifrasDetectadas = emptyList()
                    ejemplosSugeridos = emptyList()
                    estado = "Campos limpios."
                },
                enabled = !procesando
            ) {
                Text("Limpiar")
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

        if (ejemplosSugeridos.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Ejemplos de estilo sugeridos (RAG)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    ejemplosSugeridos.forEach { ej ->
                        Text(
                            text = "• ${ej.titulo} [${ej.categoria}]",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Texto listo ({{BLOQUE_RESUMEN}})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(textoExtraido))
                                estado = "Resumen copiado al portapapeles."
                            }
                        ) {
                            Text("Copiar")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    SelectionContainer {
                        Text(
                            text = textoExtraido,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PantallaEjemplos(
    db: RagDatabase,
    ejemplos: List<EjemploInforme>,
    textoActual: String,
    onActualizarLista: () -> Unit
) {
    var titulo by remember { mutableStateOf("") }
    var categoria by remember { mutableStateOf("Informe de obra") }
    var contenido by remember { mutableStateOf("") }
    var mensaje by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Biblioteca de Ejemplos (RAG)",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        OutlinedTextField(
            value = titulo,
            onValueChange = { titulo = it },
            label = { Text("Título del ejemplo") },
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = categoria,
            onValueChange = { categoria = it },
            label = { Text("Categoría (ej. Obra, Oficio, Resumen)") },
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = contenido,
            onValueChange = { contenido = it },
            label = { Text("Texto del informe de ejemplo") },
            minLines = 4,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { contenido = textoActual },
                enabled = textoActual.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Usar texto extraído")
            }
            Button(
                onClick = {
                    if (titulo.isNotBlank() && contenido.isNotBlank()) {
                        db.guardarEjemplo(titulo, categoria.ifBlank { "General" }, contenido)
                        titulo = ""
                        contenido = ""
                        mensaje = "Ejemplo guardado en SQLite."
                        onActualizarLista()
                    } else {
                        mensaje = "Escribe título y contenido antes de guardar."
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Guardar ejemplo")
            }
        }

        if (mensaje.isNotBlank()) {
            Text(
                text = mensaje,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        HorizontalDivider()

        Text(
            text = "Guardados (${ejemplos.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        ejemplos.forEach { ej ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = ej.titulo,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = ej.categoria,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = ej.contenido.take(180) + if (ej.contenido.length > 180) "..." else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(
                        onClick = {
                            db.eliminarEjemplo(ej.id)
                            onActualizarLista()
                        }
                    ) {
                        Text("Eliminar")
                    }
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
