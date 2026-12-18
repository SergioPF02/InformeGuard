package com.informeguard.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class EjemploInforme(
    val id: Long,
    val titulo: String,
    val categoria: String,
    val contenido: String
)

class RagDatabase(context: Context) :
    SQLiteOpenHelper(context, "informes_ejemplo.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE ejemplos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                titulo TEXT NOT NULL,
                categoria TEXT NOT NULL,
                contenido TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE VIRTUAL TABLE ejemplos_fts USING fts5(
                titulo,
                categoria,
                contenido,
                content='ejemplos',
                content_rowid='id'
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS ejemplos_fts")
        db.execSQL("DROP TABLE IF EXISTS ejemplos")
        onCreate(db)
    }

    fun guardarEjemplo(titulo: String, categoria: String, contenido: String): Long {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("titulo", titulo.trim())
            put("categoria", categoria.trim())
            put("contenido", contenido.trim())
        }
        val id = db.insert("ejemplos", null, values)
        if (id != -1L) {
            db.execSQL(
                "INSERT INTO ejemplos_fts(rowid, titulo, categoria, contenido) VALUES (?, ?, ?, ?)",
                arrayOf(id, titulo.trim(), categoria.trim(), contenido.trim())
            )
        }
        return id
    }

    fun listarEjemplos(): List<EjemploInforme> {
        val lista = mutableListOf<EjemploInforme>()
        val db = readableDatabase
        db.rawQuery(
            "SELECT id, titulo, categoria, contenido FROM ejemplos ORDER BY id DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                lista.add(
                    EjemploInforme(
                        id = cursor.getLong(0),
                        titulo = cursor.getString(1),
                        categoria = cursor.getString(2),
                        contenido = cursor.getString(3)
                    )
                )
            }
        }
        return lista
    }

    fun eliminarEjemplo(id: Long) {
        val db = writableDatabase
        db.delete("ejemplos", "id = ?", arrayOf(id.toString()))
        db.execSQL("DELETE FROM ejemplos_fts WHERE rowid = ?", arrayOf(id))
    }

    /**
     * Busca los 'limite' ejemplos más parecidos al texto de consulta usando FTS5 + bm25.
     */
    fun buscarSimilares(consulta: String, limite: Int = 2): List<EjemploInforme> {
        val tokens = extraerPalabrasClave(consulta)
        if (tokens.isEmpty()) return emptyList()

        // Construye una consulta OR segura para FTS5 (ej. "puente" OR "carretera" OR "drenaje")
        val ftsQuery = tokens.take(12).joinToString(" OR ") { "\"$it\"" }
        val resultados = mutableListOf<EjemploInforme>()
        val db = readableDatabase

        try {
            db.rawQuery(
                """
                SELECT e.id, e.titulo, e.categoria, e.contenido
                FROM ejemplos_fts f
                JOIN ejemplos e ON e.id = f.rowid
                WHERE ejemplos_fts MATCH ?
                ORDER BY bm25(ejemplos_fts)
                LIMIT ?
                """.trimIndent(),
                arrayOf(ftsQuery, limite.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    resultados.add(
                        EjemploInforme(
                            id = cursor.getLong(0),
                            titulo = cursor.getString(1),
                            categoria = cursor.getString(2),
                            contenido = cursor.getString(3)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }

        return resultados
    }

    private fun extraerPalabrasClave(texto: String): List<String> {
        val stopWords = setOf(
            "para", "como", "esta", "este", "estos", "estas", "pero", "sobre",
            "entre", "desde", "hasta", "donde", "cuando", "quien", "cual", "cuales",
            "todos", "todas", "tiene", "tienen", "hacer", "puede", "pueden", "solo",
            "más", "menos", "muy", "también", "porque", "aunque", "según", "haber"
        )
        return Regex("[a-zA-ZáéíóúÁÉÍÓÚñÑ]{4,}")
            .findAll(texto.lowercase())
            .map { it.value }
            .filter { it !in stopWords }
            .distinct()
            .toList()
    }
}
