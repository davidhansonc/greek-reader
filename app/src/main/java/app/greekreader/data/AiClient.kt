package app.greekreader.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class AiAction(val label: String) {
    Translate("Translate"),
    Parse("Parse"),
    Define("Define"),
    Explain("Explain"),
}

/** What the reader selected, plus enough of the text around it to read it in context. */
data class AiRequest(
    val action: AiAction,
    val selection: String,
    val context: String,   // nearby passages, with refs
    val source: String,    // e.g. "Homer, Iliad, Book 1"
)

/** API key, model choice and GitHub token. Stored in app-private prefs that are excluded from Android backups. */
class AiSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString("api_key", "") ?: ""
        set(v) = prefs.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v.trim()).apply()

    val hasKey: Boolean get() = apiKey.isNotBlank()

    /** GitHub personal access token and the repo it is for; kept with the API key (see KeysBackup). */
    var githubToken: String
        get() = prefs.getString("gh_token", "") ?: ""
        set(v) = prefs.edit().putString("gh_token", v.trim()).apply()

    var githubRepo: String
        get() = prefs.getString("gh_repo", DEFAULT_REPO) ?: DEFAULT_REPO
        set(v) = prefs.edit().putString("gh_repo", v.trim().ifEmpty { DEFAULT_REPO }).apply()

    companion object {
        const val PREFS = "ai"   // keep in sync with res/xml backup rules
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        const val DEFAULT_REPO = "davidhansonc/greek-reader"
        val MODELS = listOf(
            "claude-sonnet-5-5" to "Sonnet 5.5: good balance (default)",
            "claude-haiku-5-5" to "Haiku 5.5: fastest and cheapest",
            "claude-opus-5-5" to "Opus 5.5: most capable, slower",
        )
    }
}

class AiException(message: String) : IOException(message)

/** Minimal client for the Anthropic Messages API. */
class AiClient(private val apiKey: String, private val model: String) {

    suspend fun run(req: AiRequest): String =
        if (req.action == AiAction.Translate && isEnglish(req.selection)) toGreek(req.selection)   // Translate goes both ways
        else complete(SYSTEM, userPrompt(req), maxTokens = if (req.action == AiAction.Explain) 2000 else 1500)

    private fun isEnglish(t: String) = t.any { it in 'a'..'z' || it in 'A'..'Z' } &&
        t.none { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.GREEK }

    /** English -> Koine Greek (Translate on English text, e.g. the Reference panel's English search). Greek only. */
    suspend fun toGreek(english: String): String = complete(
        "You translate English into first-century Koine Greek, in the idiom and vocabulary of the Septuagint and the " +
            "Greek New Testament, written in polytonic Unicode with accents and breathings. Render the LORD / Jehovah / " +
            "Yahweh (the divine name) as Ιαυε. Reply with the Greek translation only: no transliteration, notes or commentary.",
        english.take(3000), maxTokens = 1024,
    )

    /** Cheap request used by the Settings screen's "Test key" button. */
    suspend fun test(): String = complete("Reply with the single word: ok", "Test", maxTokens = 5)

    private suspend fun complete(system: String, user: String, maxTokens: Int): String {
        val json = messages(
            JSONObject()
                .put("max_tokens", maxTokens)
                .put("system", system)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user))),
        )
        val content = json.optJSONArray("content") ?: JSONArray()
        val out = buildString {
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                if (block.optString("type") == "text") append(block.optString("text"))
            }
        }.trim()
        if (out.isEmpty()) throw AiException("The model returned no text (${json.optString("stop_reason")}).")
        return if (json.optString("stop_reason") == "max_tokens") "$out\n\n[Answer cut off: try a shorter selection.]" else out
    }

    /** One Messages API call; [body] without "model" (this client's model is added). Returns the response JSON. */
    suspend fun messages(body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        body.put("model", model)
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 120_000
            conn.doOutput = true
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("anthropic-version", API_VERSION)
            conn.setRequestProperty("content-type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw AiException(errorMessage(code, text))
            JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val apiMsg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()
        val hint = when (code) {
            401 -> "The API key was rejected. Check it in Settings."
            403 -> "This API key isn't allowed to use that model."
            404 -> "Model not found. Check the model name in Settings."
            429 -> "Rate limit reached. Wait a moment and try again."
            529, 503 -> "The AI service is busy. Try again shortly."
            else -> "Request failed (HTTP $code)."
        }
        return if (apiMsg != null) "$hint\n$apiMsg" else hint
    }

    private fun userPrompt(r: AiRequest) = """
        |Text: ${r.source}
        |
        |Surrounding passage:
        |${r.context}
        |
        |Selected: ${r.selection}
        |
        |Task: ${task(r.action)}
    """.trimMargin()

    private fun task(a: AiAction) = when (a) {
        AiAction.Translate ->
            "Translate the selected Greek into clear English as it is used in this passage. " +
                "For a phrase or sentence, give a natural translation, then a more literal one if it differs noticeably. " +
                "For a single word, give its meaning here in a few words."
        AiAction.Parse ->
            "Parse each word of the selection in order, one line per word: the form as written, then the lemma, " +
                "part of speech and full morphology (tense, voice, mood, person and number for verbs; case, number " +
                "and gender for nouns, adjectives, pronouns and participles; degree where relevant). Choose the parsing " +
                "that fits this passage and note real ambiguities or dialect forms briefly. If the selection has more " +
                "than 15 words, parse only the first 15 and say so."
        AiAction.Define ->
            "For each distinct content word in the selection, give the lemma, a concise dictionary definition in the " +
                "manner of LSJ or BDAG (main senses, briefly), and say which sense applies here. Skip the article and " +
                "common particles unless they are the whole selection. One short paragraph per lemma."
        AiAction.Explain ->
            "Explain the selected Greek in its context for a careful reader of the original: what it says, and how " +
                "the grammar and key words shape the meaning here (word order, tense and aspect, mood, case, particles, " +
                "idiom). Bring in the literary, historical, rhetorical or philosophical background that clarifies it, " +
                "and any allusion or quotation (Homer, the poets, earlier philosophers, Scripture) that it echoes. Point " +
                "out a textual or interpretive question only if it matters. Two or three short paragraphs."
    }

    companion object {
        private const val ENDPOINT = "https://api.anthropic.com/v1/messages"
        private const val API_VERSION = "2026-10-21"
        private val SYSTEM = """
            You are an expert philologist of ancient Greek in every period: Homeric and other epic, Classical Attic
            and Ionic, Hellenistic and Koine (including the Septuagint and New Testament), Patristic and Byzantine.
            A reader of a Greek text has selected some words and wants help understanding them.
            Answer in English, accurately and concisely. Write Greek in polytonic Unicode.
            Use plain text only: no Markdown, asterisks, bullets or headings.
            If the selection looks cut off, corrupt, or is not Greek, say so briefly and do what you can.
        """.trimIndent().replace("\n", " ")
    }
}
