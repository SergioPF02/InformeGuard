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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    PantallaFase1()
                }
            }
        }
    }
}

@Composable
fun PantallaFase1() {
    val context = LocalContext.current
    var textoExtraido by remember { mutableStateOf("") }
    var cifrasDetectadas by remember { mutableStateOf<List<String>>(emptyList()) }
    var estado by remember { mutableStateOf("Selecciona una imagen o captura de un documento para analizar.") }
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
                            "Análisis listo: ${cifrasDetectadas.size} cifras detectadas."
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "InformeGuard — Fase 1",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = estado,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Button(
            onClick = { selectorImagen.launch("image/*") },
            enabled = !procesando,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (procesando) "Procesando..." else "Seleccionar imagen o captura")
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
                        text = "Cifras y montos detectados (${cifrasDetectadas.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    cifrasDetectadas.forEach { cifra ->
                        Text(
                            text = "• $cifra",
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
                        text = "Texto completo extraído",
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

/**
 * Extrae montos monetarios, porcentajes, cifras con comas/decimales
 * y cantidades acompañadas de unidades de escala (mil, millones, etc.).
 */
fun extraerCifras(texto: String): List<String> {
    val patron = Regex(
        pattern = """(?:\$\s?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?(?:\s?(?:mil|millón|millones|mdp|mxn|usd))?|\b\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?\b|\b\d+(?:\.\d{1,2})?\s?(?:%|mil|millón|millones|mdp|pesos|dólares|habitantes|beneficiarios|obras)\b)""",
        option = RegexOption.IGNORE_CASE
    )
    return patron.findAll(texto)
        .map { it.value.trim() }
        .distinct()
        .toList()
}
