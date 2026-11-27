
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
                        "\n\nContacts à examiner :\n" +
                            result.problems.joinToString("\n")
                    }

                status.text =
                    "Import terminé.\nRestaurations : ${result.restored}\nNon trouvées ou ambiguës : ${result.problems.size}" +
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

    private data class RestoreResult(
        val restored: Int,
        val problems: List<String>
    )

    private fun restoreJson(root: JSONObject): RestoreResult {
        require(root.optString("format") == "ringtone-transfer-v1") {
            "Format de fichier inconnu"
        }

        val entries = root.getJSONArray("entries")
        var restored = 0
        val problems = mutableListOf<String>()

        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val name = entry.optString("name", "(nom inconnu)")
            val filename = entry.getString("audio")
            val audioUri = findAudio(filename)

            if (audioUri == null) {
                problems.add("$name — fichier audio absent ou introuvable : $filename")
                continue
            }

            val numbers = entry.getJSONArray("numbers")
            val ids = mutableSetOf<Long>()

            for (j in 0 until numbers.length()) {
                val number = numbers.getString(j)

                val cur = contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null, null, null
                )

                cur?.use {
                    while (it.moveToNext()) {
                        if (normalize(it.getString(1) ?: "") == number) {
                            ids.add(it.getLong(0))
                        }
                    }
                }
            }

            if (ids.size == 0) {
                problems.add("$name — aucun contact correspondant au numéro")
                continue
            }

            if (ids.size > 1) {
                problems.add("$name — plusieurs contacts correspondent au numéro")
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
                ids.first()
            )

            val changed = contentResolver.update(
                contactUri, values, null, null
            )

            if (changed > 0) {
                restored++
            } else {
                problems.add("$name — échec de l'affectation de la sonnerie")
            }
        }

        return RestoreResult(restored, problems)
    }

    private fun findAudio(filename: String): Uri? {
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
        )?.use {
            if (it.count != 1) return null

            if (it.moveToFirst()) {
                return ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    it.getLong(0)
                )
            }
        }

        return null
    }

    private fun normalize(raw: String): String {
        var s = raw.trim()
        val plus = s.startsWith("+")
        s = s.filter { it.isDigit() }

        if (s.isEmpty()) return ""

        return (if (plus) "+" else "") + s
    }
}
