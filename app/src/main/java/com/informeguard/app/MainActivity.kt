package com.informeguard.app

import android.net.Uri
import java.io.File
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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

    var pestanaActual by rememberSaveable { mutableIntStateOf(0) }
    var textoManual by rememberSaveable { mutableStateOf("") }
    var textoImagenes by rememberSaveable { mutableStateOf("") }
    var textoPdf by rememberSaveable { mutableStateOf("") }
    var borradorInforme by rememberSaveable { mutableStateOf("") }
    var ejemplosGuardados by remember { mutableStateOf(db.listarEjemplos()) }
    var nCtxIa by rememberSaveable { mutableIntStateOf(2048) }
    var maxTokensIa by rememberSaveable { mutableIntStateOf(512) }
    var temperaturaIa by rememberSaveable { mutableFloatStateOf(0.35f) }
    var hilosCpuIa by rememberSaveable { mutableIntStateOf(4) }
    var usarGpuIa by rememberSaveable { mutableStateOf(false) }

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
            Tab(
                selected = pestanaActual == 2,
                onClick = { pestanaActual = 2 },
                text = { Text("IA") }
            )
        }

        when (pestanaActual) {
            0 -> PantallaAnalizar(
                db = db,
                textoManual = textoManual,
                onTextoManualChange = { textoManual = it },
                textoImagenes = textoImagenes,
                onTextoImagenesChange = { textoImagenes = it },
                textoPdf = textoPdf,
                onTextoPdfChange = { textoPdf = it },
                borradorInforme = borradorInforme,
                onBorradorChange = { borradorInforme = it },
                nCtxIa = nCtxIa,
                maxTokensIa = maxTokensIa,
                temperaturaIa = temperaturaIa,
                hilosCpuIa = hilosCpuIa,
                usarGpuIa = usarGpuIa
            )
            1 -> PantallaEjemplos(
                db = db,
                ejemplos = ejemplosGuardados,
                textoActual = borradorInforme,
                onActualizarLista = { ejemplosGuardados = db.listarEjemplos() }
            )
            else -> PantallaConfigIa(
                nCtx = nCtxIa,
                onNCtxChange = { nCtxIa = it },
                maxTokens = maxTokensIa,
                onMaxTokensChange = { maxTokensIa = it },
                temperatura = temperaturaIa,
                onTemperaturaChange = { temperaturaIa = it },
                hilosCpu = hilosCpuIa,
                onHilosCpuChange = { hilosCpuIa = it },
                usarGpu = usarGpuIa,
                onUsarGpuChange = { usarGpuIa = it }
            )
        }
    }
}

@Composable
fun PantallaAnalizar(
    db: RagDatabase,
    textoManual: String,
    onTextoManualChange: (String) -> Unit,
    textoImagenes: String,
    onTextoImagenesChange: (String) -> Unit,
    textoPdf: String,
    onTextoPdfChange: (String) -> Unit,
    borradorInforme: String,
    onBorradorChange: (String) -> Unit,
    nCtxIa: Int,
    maxTokensIa: Int,
    temperaturaIa: Float,
    hilosCpuIa: Int,
    usarGpuIa: Boolean
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var estado by rememberSaveable {
        mutableStateOf("Agrega texto, varias imágenes y/o PDF. Todo se consolida sin repetir datos.")
    }
    var procesando by rememberSaveable { mutableStateOf(false) }
    var modeloPath by rememberSaveable { mutableStateOf("") }
    var modeloCargado by rememberSaveable { mutableStateOf(false) }

    val cifrasDetectadas = remember(borradorInforme) {
        if (borradorInforme.isBlank()) emptyList() else extraerCifras(borradorInforme)
    }

    val ejemplosSugeridos = remember(borradorInforme) {
        if (borradorInforme.isBlank()) emptyList() else db.buscarSimilares(borradorInforme, 2)
    }

    val selectorModeloGguf = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            procesando = true
            estado = "Copiando y cargando modelo .gguf en memoria..."
            scope.launch {
                try {
                    val destino = withContext(Dispatchers.IO) {
                        val f = File(context.filesDir, "modelo_activo.gguf")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            f.outputStream().use { output -> input.copyTo(output) }
                        }
                        f.absolutePath
                    }
                    val ok = withContext(Dispatchers.IO) {
                        LlamaEngine.cargarModelo(destino, nCtxIa, hilosCpuIa, if (usarGpuIa) 99 else 0)
                    }
                    if (ok) {
                        modeloPath = destino
                        modeloCargado = true
                        estado = "Modelo IA listo 100% offline."
                    } else {
                        modeloCargado = false
                        estado = "No se pudo inicializar el modelo .gguf."
                    }
                } catch (e: Exception) {
                    modeloCargado = false
                    estado = "Error al cargar modelo: ${e.localizedMessage}"
                } finally {
                    procesando = false
                }
            }
        }
    }

    val guardarPdfDirecto = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { outputUri: Uri? ->
        if (outputUri != null && borradorInforme.isNotBlank()) {
            procesando = true
            estado = "Exportando PDF..."
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        DocumentExporter.exportarPdf(context, outputUri, borradorInforme)
                    }
                    estado = "PDF guardado con éxito."
                } catch (e: Exception) {
                    estado = "Error al exportar PDF: ${e.localizedMessage}"
                } finally {
                    procesando = false
                }
            }
        }
    }

    val guardarDocxDirecto = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        )
    ) { outputUri: Uri? ->
        if (outputUri != null && borradorInforme.isNotBlank()) {
            procesando = true
            estado = "Exportando Word (.docx)..."
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        DocumentExporter.exportarDocx(context, outputUri, borradorInforme)
                    }
                    estado = "Word (.docx) guardado con éxito."
                } catch (e: Exception) {
                    estado = "Error al exportar Word: ${e.localizedMessage}"
                } finally {
                    procesando = false
                }
            }
        }
    }

    fun consolidarFuentes(manual: String, imgs: String, pdf: String) {
        val unido = unificarSinDuplicados(manual, imgs, pdf)
        onBorradorChange(unido)
    }

    val selectorMultiImagenes = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            procesando = true
            estado = "Leyendo ${uris.size} imagen(es) con ML Kit..."
            scope.launch {
                try {
                    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    val textos = mutableListOf<String>()
                    for (uri in uris) {
                        val image = InputImage.fromFilePath(context, uri)
                        val result = suspendCancellableCoroutine<String> { cont ->
                            recognizer.process(image)
                                .addOnSuccessListener { cont.resume(it.text) }
                                .addOnFailureListener { cont.resumeWithException(it) }
                        }
                        if (result.isNotBlank()) textos.add(result)
                    }
                    val nuevoImgs = unificarSinDuplicados(textoImagenes, textos.joinToString("\n"))
                    onTextoImagenesChange(nuevoImgs)
                    consolidarFuentes(textoManual, nuevoImgs, textoPdf)
                    estado = "Se procesaron ${uris.size} imagen(es) y se consolidó el borrador."
                } catch (e: Exception) {
                    estado = "Error al leer imágenes: ${e.localizedMessage}"
                } finally {
                    procesando = false
                }
            }
        }
    }

    val selectorPdf = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            procesando = true
            estado = "Extrayendo texto del PDF..."
            scope.launch {
                try {
                    val texto = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            PDDocument.load(stream).use { doc ->
                                PDFTextStripper().getText(doc)
                            }
                        } ?: ""
                    }.trim()
                    val nuevoPdf = unificarSinDuplicados(textoPdf, texto)
                    onTextoPdfChange(nuevoPdf)
                    consolidarFuentes(textoManual, textoImagenes, nuevoPdf)
                    estado = if (texto.isBlank()) {
                        "El PDF no contiene texto digital."
                    } else {
                        "PDF agregado y consolidado en el borrador."
                    }
                } catch (e: Exception) {
                    estado = "Error al leer PDF: ${e.localizedMessage}"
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
            text = "InformeGuard",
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
                onClick = { selectorMultiImagenes.launch("image/*") },
                enabled = !procesando,
                modifier = Modifier.weight(1f)
            ) {
                Text("Imágenes (+)")
            }
            Button(
                onClick = { selectorPdf.launch(arrayOf("application/pdf")) },
                enabled = !procesando,
                modifier = Modifier.weight(1f)
            ) {
                Text("PDF (+)")
            }
        }

        OutlinedTextField(
            value = textoManual,
            onValueChange = { onTextoManualChange(it) },
            label = { Text("Texto plano o notas") },
            minLines = 3,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    consolidarFuentes(textoManual, textoImagenes, textoPdf)
                    estado = "Fuentes combinadas sin repetir líneas."
                },
                enabled = !procesando,
                modifier = Modifier.weight(1f)
            ) {
                Text("Consolidar borrador")
            }
            OutlinedButton(
                onClick = {
                    onTextoManualChange("")
                    onTextoImagenesChange("")
                    onTextoPdfChange("")
                    onBorradorChange("")
                    estado = "Todo limpio."
                },
                enabled = !procesando
            ) {
                Text("Limpiar")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { selectorModeloGguf.launch(arrayOf("*/*")) },
                enabled = !procesando,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (modeloCargado) "IA Lista (.gguf)" else "Cargar .gguf")
            }
            Button(
                onClick = {
                    if (borradorInforme.isBlank()) {
                        estado = "Primero agrega o consolida texto/imágenes/PDF."
                        return@Button
                    }
                    procesando = true
                    estado = "Redactando informe con IA local (puede tardar 1-2 min)..."
                    scope.launch {
                        try {
                            val prompt = buildString {
                                appendLine("Eres un asistente de redacción institucional en Sinaloa, México.")
                                appendLine("Redacta un informe formal en español natural, claro y sin tono computarizado.")
                                appendLine("REGLA ESTRICTA: Conserva TODAS las cifras exactamente como aparecen en la lista de cifras verificadas, sin cambiar 'millones' por 'mil', sin redondear y sin inventar datos.")
                                appendLine()
                                if (ejemplosSugeridos.isNotEmpty()) {
                                    appendLine("### EJEMPLOS DEL ESTILO REAL DE LA OFICINA:")
                                    ejemplosSugeridos.forEach { ej ->
                                        appendLine("- [${ej.categoria}] ${ej.titulo}:")
                                        appendLine(ej.contenido.take(800))
                                        appendLine()
                                    }
                                }
                                if (cifrasDetectadas.isNotEmpty()) {
                                    appendLine("### CIFRAS VERIFICADAS (NO ALTERAR):")
                                    appendLine(cifrasDetectadas.joinToString(", "))
                                    appendLine()
                                }
                                appendLine("### INFORMACIÓN CONSOLIDADA A REDACTAR:")
                                appendLine(borradorInforme)
                                appendLine()
                                appendLine("### INFORME FINAL:")
                            }
                            val resultado = withContext(Dispatchers.IO) {
                                LlamaEngine.generar(prompt, maxTokensIa, temperaturaIa)
                            }
                            if (resultado.startsWith("ERROR:")) {
                                estado = resultado
                            } else {
                                onBorradorChange(resultado.trim())
                                estado = "Informe redactado con IA local. Revisa las cifras antes de exportar."
                            }
                        } catch (e: Exception) {
                            estado = "Error al generar con IA: ${e.localizedMessage}"
                        } finally {
                            procesando = false
                        }
                    }
                },
                enabled = !procesando && modeloCargado && borradorInforme.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Redactar con IA")
            }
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
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Ejemplos de estilo encontrados (RAG)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    ejemplosSugeridos.forEach { ej ->
                        Text(
                            text = "• ${ej.titulo} [${ej.categoria}]",
                            style = MaterialTheme.typography.bodySmall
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
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Cifras detectadas (${cifrasDetectadas.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SelectionContainer {
                        Text(
                            text = cifrasDetectadas.joinToString("  •  "),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }

        if (borradorInforme.isNotBlank()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Borrador del informe (editable)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(borradorInforme))
                                estado = "Borrador copiado al portapapeles."
                            }
                        ) {
                            Text("Copiar")
                        }
                    }
                    OutlinedTextField(
                        value = borradorInforme,
                        onValueChange = { onBorradorChange(it) },
                        minLines = 6,
                        maxLines = 18,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { guardarPdfDirecto.launch("informe.pdf") },
                            enabled = !procesando && borradorInforme.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Exportar PDF")
                        }
                        Button(
                            onClick = { guardarDocxDirecto.launch("informe.docx") },
                            enabled = !procesando && borradorInforme.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Exportar Word")
                        }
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
    var titulo by rememberSaveable { mutableStateOf("") }
    var categoria by rememberSaveable { mutableStateOf("Informe de obra") }
    var contenido by rememberSaveable { mutableStateOf("") }
    var mensaje by rememberSaveable { mutableStateOf("") }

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
            label = { Text("Categoría") },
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
                Text("Usar borrador")
            }
            Button(
                onClick = {
                    if (titulo.isNotBlank() && contenido.isNotBlank()) {
                        val id = db.guardarEjemplo(titulo, categoria.ifBlank { "General" }, contenido)
                        if (id != -1L) {
                            titulo = ""
                            contenido = ""
                            mensaje = "Ejemplo guardado correctamente (#$id)."
                            onActualizarLista()
                        } else {
                            mensaje = "Error al guardar en SQLite."
                        }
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

@Composable
fun PantallaConfigIa(
    nCtx: Int,
    onNCtxChange: (Int) -> Unit,
    maxTokens: Int,
    onMaxTokensChange: (Int) -> Unit,
    temperatura: Float,
    onTemperaturaChange: (Float) -> Unit,
    hilosCpu: Int,
    onHilosCpuChange: (Int) -> Unit,
    usarGpu: Boolean,
    onUsarGpuChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Configuración de IA Local",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "Ajusta estos valores ANTES de cargar el modelo .gguf (contexto, hilos y GPU se aplican al cargar).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text("Contexto (n_ctx): $nCtx tokens", fontWeight = FontWeight.Medium)
        Slider(
            value = nCtx.toFloat(),
            onValueChange = { onNCtxChange((it.toInt() / 512) * 512) },
            valueRange = 1024f..8192f,
            steps = 13
        )

        Text("Máximo de tokens de salida: $maxTokens", fontWeight = FontWeight.Medium)
        Slider(
            value = maxTokens.toFloat(),
            onValueChange = { onMaxTokensChange((it.toInt() / 128) * 128) },
            valueRange = 128f..2048f,
            steps = 14
        )

        Text("Temperatura: ${String.format("%.2f", temperatura)}", fontWeight = FontWeight.Medium)
        Slider(
            value = temperatura,
            onValueChange = { onTemperaturaChange(it) },
            valueRange = 0.0f..1.0f
        )
        Text(
            text = "0.10–0.35 recomendado para conservar cifras exactas; valores altos dan más libertad de redacción.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text("Hilos de CPU (n_threads): $hilosCpu", fontWeight = FontWeight.Medium)
        Slider(
            value = hilosCpu.toFloat(),
            onValueChange = { onHilosCpuChange(it.toInt()) },
            valueRange = 1f..8f,
            steps = 6
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Intentar usar GPU (Vulkan)", fontWeight = FontWeight.Medium)
                Text(
                    text = "Actualmente compilado en modo CPU (-O3). Activar solo si en el futuro agregamos backend Vulkan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = usarGpu,
                onCheckedChange = onUsarGpuChange
            )
        }
    }
}

fun unificarSinDuplicados(vararg fuentes: String): String {
    val vistas = LinkedHashSet<String>()
    val resultado = mutableListOf<String>()

    for (fuente in fuentes) {
        if (fuente.isBlank()) continue
        fuente.lineSequence().forEach { lineaRaw ->
            val linea = lineaRaw.trim()
            if (linea.isEmpty()) return@forEach
            val clave = linea.lowercase().replace(Regex("\\s+"), " ")
            if (vistas.add(clave)) {
                resultado.add(linea)
            }
        }
    }
    return resultado.joinToString("\n")
}

fun extraerCifras(texto: String): List<String> {
    val limpio = texto.replace("\u200B", "")
    val patron = Regex(
        pattern = """(?:\$\s?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?(?:\s?(?:millones|millón|mil|mdp|mxn|usd)\b)?|\b\d+(?:\.\d{1,2})?\s?%|\b\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?\s?(?:millones|millón|mil|mdp|km|kms|m|ha|pesos|dólares|habitantes|beneficiarios|contribuyentes|jubilados|obras|municipios)\b|\b\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?\b)""",
        option = RegexOption.IGNORE_CASE
    )
    return patron.findAll(limpio)
        .map { it.value.trim() }
        .distinct()
        .toList()
}
