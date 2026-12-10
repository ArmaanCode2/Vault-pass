package com.example.service

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Debug builds only: saves the shape of each screen autofill is asked about, so a form that doesn't fill can be
 * turned into a test (copy the file to app/src/test/resources/autofill-forms/ and fill in [RecordedForm.expected]).
 *
 * Only what [AutofillFieldDetector] reads is kept: class names, input types, hints, view ids, placeholders, the
 * HTML attributes in [KEPT_ATTRIBUTES] and frame domains. Typed text and autofill values are never recorded.
 * Files go to the app's private files directory (`files/autofill-forms/`; on a debug build:
 * `adb shell run-as <package> cat files/autofill-forms/<file>`), newest [MAX_FILES] kept.
 */
object AutofillFormRecorder {

    const val DIRECTORY = "autofill-forms"
    const val MAX_FILES = 30
    private val sequence = java.util.concurrent.atomic.AtomicInteger()

    /** HTML attributes the detection reads (other attributes, such as `value` or `data-*`, can hold page data). */
    val KEPT_ATTRIBUTES = setOf(
        "name", "type", "id", "label", "placeholder", "aria-label", "autocomplete", "visibility", "maxlength",
        "ua-autofill-hints", "crowdsourcing-autofill-hints", "computed-autofill-hints",
        "crowdsourcing-predictions-autofill-hints"
    )

    /** One node of a recorded form; [id] is a stable name ("n0", "n1"…) or null when the view has no autofill ID. */
    @Serializable
    data class RecordedNode(
        val id: String? = null,
        val className: String? = null,
        val inputType: Int = 0,
        val autofillType: Int = 0,
        val hints: List<String>? = null,
        val idEntry: String? = null,
        val hint: String? = null,
        val webDomain: String? = null,
        val webScheme: String? = null,
        val visibility: Int = 0,
        val focused: Boolean = false,
        val width: Int = -1,
        val height: Int = -1,
        val htmlTag: String? = null,
        val htmlAttributes: Map<String, String>? = null,
        val maxLength: Int = -1,
        val children: List<RecordedNode> = emptyList()
    )

    /** What the detection should find in a recorded form; node names refer to [RecordedNode.id]. */
    @Serializable
    data class Expected(
        val username: String? = null,
        val password: String? = null,
        val webDomain: String? = null,
        val formKind: String? = null,
        val focused: String? = null,
        /** The one-time-code boxes, in order. */
        val otp: List<String>? = null
    )

    @Serializable
    data class RecordedForm(
        val description: String = "",
        val packageName: String? = null,
        val windows: List<RecordedNode>,
        val expected: Expected? = null
    )

    /** Values equal to their default (null, 0, empty) are left out, which keeps the files short. */
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    fun <ID : Any> record(roots: List<AutofillFieldNode<ID>>, packageName: String?): RecordedForm {
        var next = 0
        fun convert(node: AutofillFieldNode<ID>): RecordedNode = RecordedNode(
            id = node.autofillId?.let { "n${next++}" },
            className = node.className,
            inputType = node.inputType,
            autofillType = node.autofillType,
            hints = node.autofillHints?.toList(),
            idEntry = node.idEntry,
            hint = node.hint,
            webDomain = node.webDomain,
            webScheme = node.webScheme,
            visibility = node.visibility,
            focused = node.isFocused,
            width = node.width,
            height = node.height,
            htmlTag = node.htmlTag,
            htmlAttributes = node.htmlAttributes.filterKeys { it.lowercase() in KEPT_ATTRIBUTES }.takeIf { it.isNotEmpty() },
            maxLength = node.maxLength,
            children = (0 until node.childCount).map { convert(node.getChildAt(it)) }
        )
        return RecordedForm(packageName = packageName, windows = roots.map { convert(it) })
    }

    /** Writes [form] to the app's private recorder directory. Call off the main thread. */
    fun save(context: Context, form: RecordedForm): File =
        save(File(context.filesDir, DIRECTORY).apply { mkdirs() }, form)

    /** Writes [form] as a new file in [dir] and deletes the oldest files beyond [MAX_FILES]. */
    fun save(dir: File, form: RecordedForm): File {
        val safePackage = (form.packageName ?: "unknown").replace(Regex("[^A-Za-z0-9._-]"), "_")
        val file = File(dir, "form-${System.currentTimeMillis()}-${sequence.incrementAndGet()}-$safePackage.json")
        file.writeText(json.encodeToString(RecordedForm.serializer(), form))
        dir.listFiles { f -> f.name.endsWith(".json") }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            ?.drop(MAX_FILES)
            ?.forEach { it.delete() }
        return file
    }
}
