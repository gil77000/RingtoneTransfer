package fr.ringtonetransfer

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var status: TextView
    private var pendingAction = ""
    private val createFile = 10
    private val openFile = 11
    private val permissionRequest = 20

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        status = TextView(this).apply {
            text = "Transfert des sonneries personnelles\n\n1. Sur le Samsung : exporter le relevé.\n2. Copier le fichier JSON sur le Huawei.\n3. Sur le Huawei : importer le relevé."
            textSize = 17f
        }

        val export = Button(this).apply {
            text = "1 — EXPORTER depuis ce téléphone"
            setOnClickListener { begin("export") }
        }

        val import = Button(this).apply {
            text = "2 — RESTAURER sur ce téléphone"
            setOnClickListener { begin("import") }
        }

        val statusScroll = android.widget.ScrollView(this).apply {
            addView(status)
        }

        layout.addView(
            statusScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        layout.addView(export)
        layout.addView(import)

        setContentView(layout)
    }

    private fun begin(action: String) {
        pendingAction = action

        val needed = mutableListOf(Manifest.permission.READ_CONTACTS)

        if (action == "import") {
            needed.add(Manifest.permission.WRITE_CONTACTS)
        }

        if (Build.VERSION.SDK_INT >= 33) {
            needed.add("android.permission.READ_MEDIA_AUDIO")
        } else {
            needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        val missing = needed.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), permissionRequest)
        } else {
            launchAction()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        results: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, results)

        if (requestCode == permissionRequest) {
            if (results.isNotEmpty() &&
                results.all { it == PackageManager.PERMISSION_GRANTED }
            ) {
                launchAction()
            } else {
                status.text = "Autorisation refusée. Autorise Contacts et Audio, puis réessaie."
            }
        }
    }

    private fun launchAction() {
        if (pendingAction == "export") {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "sonneries_contacts.json")
            }
            startActivityForResult(intent, createFile)
        } else {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, openFile)
        }
    }

    @Deprecated("Legacy result API kept for compatibility with Android 6")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (resultCode != RESULT_OK || data?.data == null) return

        try {
            if (requestCode == createFile) {
                val json = exportJson()

                contentResolver.openOutputStream(data.data!!)
                    ?.bufferedWriter()
                    ?.use { it.write(json.toString(2)) }

                status.text =
                    "Export terminé : ${json.getJSONArray("entries").length()} association(s) relevée(s).\nLe fichier JSON est prêt à être copié sur l'autre téléphone."

            } else if (requestCode == openFile) {
                val text = contentResolver.openInputStream(data.data!!)
                    ?.bufferedReader()
                    ?.use { it.readText() } ?: ""

                val result = restoreJson(JSONObject(text))

                val details =
                    if (result.problems.isEmpty()) {
                        "\nAucun contact en anomalie."
                    } else {
                        "\n\nDétail des anomalies :\n" +
                            result.problems.joinToString("\n")
                    }

                status.text =
                    "Import terminé.\n" +
                        "Restaurations : ${result.restored}\n" +
                        "Contacts absents : ${result.missingContacts}\n" +
                        "Contacts ambigus : ${result.ambiguousContacts}\n" +
                        "Fichiers audio absents : ${result.missingAudio}\n" +
                        "Fichiers audio ambigus : ${result.ambiguousAudio}\n" +
                        "Échecs d'affectation : ${result.failedAssignments}" +
                        details
            }

        } catch (e: Exception) {
            status.text = "Erreur : ${e.message}"
        }
    }

    private fun exportJson(): JSONObject {
        val entries = JSONArray()

        val c = contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME,
                ContactsContract.Contacts.CUSTOM_RINGTONE
            ),
            null, null, null
        )

        c?.use {
            while (it.moveToNext()) {
                val id = it.getLong(0)
                val name = it.getString(1) ?: ""
                val ringtone = it.getString(2) ?: continue

                if (ringtone.isBlank()) continue

                val filename = audioName(Uri.parse(ringtone)) ?: continue
                val numbers = JSONArray()

                val p = contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?",
                    arrayOf(id.toString()),
                    null
                )

                p?.use { pc ->
                    while (pc.moveToNext()) {
                        val n = pc.getString(0) ?: ""
                        val norm = normalize(n)
                        if (norm.isNotEmpty()) numbers.put(norm)
                    }
                }

                if (numbers.length() > 0) {
                    entries.put(
                        JSONObject()
                            .put("name", name)
                            .put("numbers", numbers)
                            .put("audio", filename)
                    )
                }
            }
        }

        return JSONObject()
            .put("format", "ringtone-transfer-v1")
            .put("entries", entries)
    }

    private fun audioName(uri: Uri): String? {
        var name: String? = null

        try {
            contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null, null, null
            )?.use {
                if (it.moveToFirst()) name = it.getString(0)
            }
        } catch (_: Exception) {
        }

        if (name.isNullOrBlank()) {
            try {
                contentResolver.query(
                    uri,
                    arrayOf("_display_name"),
                    null, null, null
                )?.use {
                    if (it.moveToFirst()) name = it.getString(0)
                }
            } catch (_: Exception) {
            }
        }

        return name
    }

    private data class ContactRecord(
        val id: Long,
        val name: String,
        val numbers: Set<String>
    )

    private data class AudioLookup(
        val uri: Uri?,
        val ambiguous: Boolean
    )

    private data class RestoreResult(
        val restored: Int,
        val missingContacts: Int,
        val ambiguousContacts: Int,
        val missingAudio: Int,
        val ambiguousAudio: Int,
        val failedAssignments: Int,
        val problems: List<String>
    )

    private fun restoreJson(root: JSONObject): RestoreResult {
        require(root.optString("format") == "ringtone-transfer-v1") {
            "Format de fichier inconnu"
        }

        val entries = root.getJSONArray("entries")
        val contacts = loadContacts()

        val assignedContactIds = mutableSetOf<Long>()

        var restored = 0
        var missingContacts = 0
        var ambiguousContacts = 0
        var missingAudio = 0
        var ambiguousAudio = 0
        var failedAssignments = 0

        val problems = mutableListOf<String>()

        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val name = entry.optString("name", "(nom inconnu)")
            val filename = entry.getString("audio")

            val audioResult = findAudio(filename)
            val audioUri = audioResult.uri

            if (audioUri == null) {
                if (audioResult.ambiguous) {
                    ambiguousAudio++
                    problems.add(
                        "$name — plusieurs fichiers portent le nom : $filename"
                    )
                } else {
                    missingAudio++
                    problems.add(
                        "$name — fichier audio introuvable : $filename"
                    )
                }
                continue
            }

            val sourceNumbers = mutableSetOf<String>()
            val numbers = entry.getJSONArray("numbers")

            for (j in 0 until numbers.length()) {
                val normalized = normalize(numbers.getString(j))
                if (normalized.isNotEmpty()) {
                    sourceNumbers.add(normalized)
                }
            }

            if (sourceNumbers.isEmpty()) {
                missingContacts++
                problems.add("$name — aucun numéro exploitable dans le relevé")
                continue
            }

            // On compare l'ensemble complet des numéros de chaque fiche.
            // Un numéro partagé avec une autre fiche ne suffit plus à créer
            // une fausse ambiguïté.
            val exactMatches = contacts.filter {
                it.numbers == sourceNumbers
            }

            val selected = when (exactMatches.size) {

                0 -> {
                    val partialMatches = contacts.filter {
                        it.numbers.intersect(sourceNumbers).isNotEmpty()
                    }

                    if (partialMatches.isEmpty()) {
                        missingContacts++
                        problems.add(
                            "$name — aucun contact correspondant aux numéros"
                        )
                    } else {
                        ambiguousContacts++
                        problems.add(
                            "$name — des fiches partagent certains numéros, " +
                                "mais aucune ne possède exactement le même ensemble"
                        )
                    }

                    null
                }

                1 -> exactMatches.first()

                else -> {
                    // Si plusieurs fiches ont exactement les mêmes numéros,
                    // le nom normalisé permet de les départager.
                    val normalizedSourceName = normalizeContactName(name)

                    val nameMatches = exactMatches.filter {
                        normalizeContactName(it.name) == normalizedSourceName
                    }

                    if (nameMatches.size == 1) {
                        nameMatches.first()
                    } else {
                        ambiguousContacts++

                        if (nameMatches.isEmpty()) {
                            problems.add(
                                "$name — plusieurs fiches ont les mêmes numéros, " +
                                    "mais aucune ne correspond exactement au nom"
                            )
                        } else {
                            problems.add(
                                "$name — plusieurs fiches ont les mêmes numéros " +
                                    "et le même nom normalisé"
                            )
                        }

                        null
                    }
                }
            } ?: continue

            // Une même fiche Huawei ne doit pas recevoir deux affectations
            // provenant de deux entrées différentes du fichier Samsung.
            if (selected.id in assignedContactIds) {
                ambiguousContacts++
                problems.add(
                    "$name — cette fiche a déjà été utilisée pour une autre entrée"
                )
                continue
            }

            val values = ContentValues().apply {
                put(
                    ContactsContract.Contacts.CUSTOM_RINGTONE,
                    audioUri.toString()
                )
            }

            val contactUri = ContentUris.withAppendedId(
                ContactsContract.Contacts.CONTENT_URI,
                selected.id
            )

            val changed = contentResolver.update(
                contactUri, values, null, null
            )

            if (changed > 0) {
                restored++
                assignedContactIds.add(selected.id)
            } else {
                failedAssignments++
                problems.add("$name — échec de l'affectation de la sonnerie")
            }
        }

        return RestoreResult(
            restored,
            missingContacts,
            ambiguousContacts,
            missingAudio,
            ambiguousAudio,
            failedAssignments,
            problems
        )
    }

    private fun loadContacts(): List<ContactRecord> {
        val names = linkedMapOf<Long, String>()
        val numbersById = linkedMapOf<Long, MutableSet<String>>()

        // Première lecture : toutes les fiches et leurs identifiants.
        contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME
            ),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                names[id] = cursor.getString(1) ?: ""
                numbersById[id] = mutableSetOf()
            }
        }

        // Deuxième lecture : tous les numéros, regroupés par fiche.
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val number = normalize(cursor.getString(1) ?: "")

                if (number.isNotEmpty()) {
                    numbersById[id]?.add(number)
                }
            }
        }

        return names.mapNotNull { (id, name) ->
            val numbers = numbersById[id] ?: emptySet<String>()

            if (numbers.isEmpty()) {
                null
            } else {
                ContactRecord(id, name, numbers)
            }
        }
    }

    private fun normalizeContactName(raw: String): String {
        val decomposed = Normalizer.normalize(
            raw,
            Normalizer.Form.NFD
        )

        return decomposed
            .replace(Regex("\\p{M}+"), "")
            .toLowerCase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }
    }

    private fun findAudio(filename: String): AudioLookup {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME
        )

        val selection = "${MediaStore.Audio.Media.DISPLAY_NAME}=?"

        contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf(filename),
            null
        )?.use { cursor ->

            val count = cursor.count

            if (count == 0) {
                return AudioLookup(null, false)
            }

            if (count > 1) {
                return AudioLookup(null, true)
            }

            if (cursor.moveToFirst()) {
                val uri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(0)
                )

                return AudioLookup(uri, false)
            }
        }

        return AudioLookup(null, false)
    }

    private fun normalize(raw: String): String {
        var s = raw.trim()
        val plus = s.startsWith("+")
        s = s.filter { it.isDigit() }

        if (s.isEmpty()) return ""

        return (if (plus) "+" else "") + s
    }
}
