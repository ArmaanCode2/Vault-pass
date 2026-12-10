package com.example.service

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId

/** The parts of a view-structure node the field detection needs (abstracted so it can be unit-tested). */
interface AutofillFieldNode<ID : Any> {
    val autofillId: ID?
    val autofillHints: Array<String>?
    val className: String?
    val inputType: Int
    val isFocused: Boolean
    val isFocusable: Boolean
    val isClickable: Boolean
    val isEnabled: Boolean
    val visibility: Int
    val idEntry: String?
    val hint: String?
    val webDomain: String?
    /** Scheme of the page or frame that reports [webDomain] ("http", "https"); API 28+, null when unknown. */
    val webScheme: String? get() = null
    /** `View.AUTOFILL_TYPE_*`; AUTOFILL_TYPE_NONE when the view doesn't say. */
    val autofillType: Int get() = View.AUTOFILL_TYPE_NONE
    /** Size in pixels; -1 when unknown. */
    val width: Int get() = -1
    val height: Int get() = -1
    /**
     * HTML tag and attributes a browser reports for web content (lowercase names). Chrome sends no class name,
     * input type or view id for page fields: only these attributes (name, type, id, label and its own field-type
     * predictions), the placeholder as [hint] and the autocomplete attribute as [autofillHints].
     */
    val htmlTag: String? get() = null
    val htmlAttributes: Map<String, String> get() = emptyMap()
    /** The text in the field. Only read for saving a login (never logged or recorded). */
    val textValue: String? get() = null
    /** The most characters the field accepts; -1 when unknown (a one-digit box of a split code has 1). */
    val maxLength: Int get() = -1
    val childCount: Int
    fun getChildAt(index: Int): AutofillFieldNode<ID>
}

/** What kind of form the detected password fields belong to. */
enum class LoginFormKind {
    /** No login field found. */
    NONE,
    /** Username and/or current password. */
    LOGIN,
    /** Only new-password fields (create password, confirm password). */
    SIGNUP,
    /** A current password next to new-password fields. */
    CHANGE_PASSWORD
}

/** The focused text field, whatever it is for, with its web frame (null outside web content). */
data class FocusedField<ID : Any>(val id: ID, val webDomain: String?, val webScheme: String? = null)

/**
 * Result of the login-field detection. [webDomain] and [webScheme] belong to the web frame of the detected login
 * fields (e.g. an iframe), or are null when no login field was found or the fields are not inside web content.
 * Both IDs always come from that one frame: a field in a frame with another domain is never returned.
 * [focused]: the focused text field even when it is not a login field (used by manual requests).
 * [newPasswordId]: on a change-password form, the first new-password field (what a save stores); else null.
 * [newPasswordIds]: every new-password field of the frame (create and confirm boxes), for a generated password.
 * [otpIds]: the one-time-code boxes of the frame, in screen order; [otpSplit]: they are one box per digit. On a page
 * with code boxes and no login field, [webDomain] and [webScheme] are the code boxes' frame.
 */
data class DetectedLoginFields<ID : Any>(
    val usernameId: ID?,
    val passwordId: ID?,
    val webDomain: String?,
    val webScheme: String? = null,
    val formKind: LoginFormKind = LoginFormKind.NONE,
    val focused: FocusedField<ID>? = null,
    val newPasswordId: ID? = null,
    val newPasswordIds: List<ID> = emptyList(),
    val otpIds: List<ID> = emptyList(),
    val otpSplit: Boolean = false
) {
    /** Distinct username/password IDs; used both for datasets and for attaching the locked-vault authentication. */
    val fieldIds: List<ID> get() = listOfNotNull(usernameId, passwordId).distinct()

    /**
     * The field that gets "Search VaultPass…" (with the username-or-password question) when the user asked for
     * autofill by hand (long-press → Autofill) on a text field that isn't a detected login field. Null for automatic
     * requests, or when the focused field is one of [fieldIds].
     */
    fun manualFallback(manualRequest: Boolean): FocusedField<ID>? =
        focused?.takeIf { manualRequest && it.id !in fieldIds }
}

/** Login-field detection shared by the unlocked fill path and the locked (authentication) path. */
object AutofillFieldDetector {

    fun detect(structure: AssistStructure, log: ((String) -> Unit)? = null): DetectedLoginFields<AutofillId> =
        detect(roots(structure), log)

    /** The window roots of [structure], as nodes the detection (and the debug form recorder) can read. */
    fun roots(structure: AssistStructure): List<AutofillFieldNode<AutofillId>> =
        (0 until structure.windowNodeCount).map { ViewNodeFieldNode(structure.getWindowNodeAt(it).rootViewNode) }

    /** The web frame of a node: its nearest ancestor-or-self with a webDomain. Null outside web content. */
    private data class Frame(val domain: String, val scheme: String?)

    internal enum class FieldKind { USERNAME, WEAK_USERNAME, PASSWORD, NEW_PASSWORD, OTP, IGNORED, UNKNOWN }

    private class Candidate<ID : Any>(
        val node: AutofillFieldNode<ID>,
        val frame: Frame?,
        val kind: FieldKind,
        val tiny: Boolean
    ) {
        /** Set once all candidates are known: a weak username counts only next to a password in its frame. */
        var isUsername = kind == FieldKind.USERNAME
        val isPassword get() = kind == FieldKind.PASSWORD || kind == FieldKind.NEW_PASSWORD
    }

    // Hints are matched after lowercasing and removing everything but letters and digits; a hint containing
    // "otp" or "onetimecode" (one-time-code, smsOTPCode, emailOTPCode…) is a one-time-code box.
    private val NEW_PASSWORD_HINTS = setOf("newpassword")
    private val PASSWORD_HINTS = setOf("password", "currentpassword")
    private val USERNAME_HINTS = setOf("username", "newusername", "email", "emailaddress")
    private val NON_LOGIN_HINT_TERMS = listOf(
        "postal", "address", "street", "country", "bday", "birth", "givenname", "familyname", "additionalname",
        "creditcard", "organization", "search", "giftcard"
    )

    /**
     * Chrome's field types (Chromium field_types.h names) in its `*-autofill-hints` HTML attributes, most reliable
     * first: the combined ("computed") type, then the crowdsourced one, then Chrome's own heuristics.
     */
    private val CHROME_HINT_ATTRIBUTES = listOf("computed-autofill-hints", "crowdsourcing-autofill-hints", "ua-autofill-hints")
    private val CHROME_OTP_TYPES = setOf("ONE_TIME_CODE")
    private val CHROME_NEW_PASSWORD_TYPES = setOf("NEW_PASSWORD", "ACCOUNT_CREATION_PASSWORD", "CONFIRMATION_PASSWORD")
    private val CHROME_PASSWORD_TYPES = setOf("PASSWORD")
    private val CHROME_USERNAME_TYPES = setOf("USERNAME", "SINGLE_USERNAME", "USERNAME_AND_EMAIL_ADDRESS", "EMAIL_ADDRESS")

    private val PASSWORD_TERMS = listOf(
        "password", "passwd", "pwd", "passcode", "passphrase", "passwort", "kennwort", "contraseña", "senha",
        "motdepasse", "wachtwoord", "пароль", "密码", "パスワード", "पासवर्ड"
    )
    private val NEW_PASSWORD_TERMS = listOf("new", "confirm", "repeat", "retype", "reenter", "again", "verify", "create")
    private val USERNAME_TERMS = listOf(
        "username", "userid", "user", "login", "signin", "email", "identifier", "accountname", "usuario", "benutzer",
        "utilisateur", "identifiant", "correo", "courriel"
    )
    /** Count as a username only when the same frame has a password field (phone-number logins). */
    private val WEAK_USERNAME_TERMS = listOf("phone", "mobile", "account", "member", "customer", "msisdn")
    /**
     * Boxes that are never a login username or password, even when they look like one. Words are matched whole
     * (split at separators and camelCase humps: "rootPassword" has no "otp"); a word starting with "otp" counts too.
     */
    private val OTP_WORDS = setOf("otp", "totp", "2fa", "mfa")
    private val OTP_TERMS = listOf("onetime", "verificationcode", "authcode", "digitcode", "authenticator", "twofactor", "2step")
    /** A box named just "code" (or Microsoft's "otc") is a one-time code when it takes digits or 6 to 8 characters. */
    private val PLAIN_CODE_WORDS = setOf("code", "otc")
    /** Code boxes that are not one-time codes (card security codes, captchas). */
    private val OTHER_CODE_WORDS = setOf("cvv", "cvc", "captcha")
    private val CODE_WORDS = OTP_WORDS + OTHER_CODE_WORDS
    private val CODE_TERMS = OTP_TERMS + "captcha"
    private val IGNORE_WORDS = CODE_WORDS + setOf("search", "query", "q", "city")
    private val IGNORE_TERMS = CODE_TERMS + listOf(
        "search", "securitycode", "coupon", "promo", "voucher", "giftcard", "referral", "zipcode", "postalcode",
        "cardnumber", "creditcard", "firstname", "lastname", "fullname", "streetaddress", "addressline", "comment",
        "message", "subject"
    )
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")
    private val CAMEL_HUMP = Regex("(?<=\\p{Ll})(?=\\p{Lu})")

    /** HTML input types that never hold text (or never a credential). */
    private val NON_TEXT_INPUT_TYPES = setOf(
        "hidden", "submit", "button", "reset", "image", "checkbox", "radio", "file", "range", "color",
        "date", "datetime-local", "month", "week", "time"
    )
    /** HTML attributes read as words, in addition to the view id and the hint. */
    private val WORD_ATTRIBUTES = listOf("name", "id", "label", "placeholder", "aria-label")

    private fun normalize(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }

    private fun AutofillFieldNode<*>.htmlType(): String? = htmlAttributes["type"]?.trim()?.lowercase()

    private fun AutofillFieldNode<*>.isHidden(): Boolean =
        visibility != View.VISIBLE || htmlAttributes["visibility"]?.trim()?.lowercase() == "invisible"

    /** A view that can hold typed text: an edit text, a web text input, or a view that says it takes text. */
    private fun AutofillFieldNode<*>.isTextInput(): Boolean {
        val classNameStr = className?.lowercase() ?: ""
        if (classNameStr.contains("layout") && !classNameStr.contains("edittext")) return false
        if (autofillType == View.AUTOFILL_TYPE_TOGGLE || autofillType == View.AUTOFILL_TYPE_LIST ||
            autofillType == View.AUTOFILL_TYPE_DATE) return false
        if (htmlTag.equals("input", ignoreCase = true)) return htmlType() !in NON_TEXT_INPUT_TYPES
        return classNameStr.contains("edittext") || inputType != 0 || autofillType == View.AUTOFILL_TYPE_TEXT
    }

    /** Known to be at most 1 pixel wide or high: a box the user can't see. */
    private fun AutofillFieldNode<*>.isTiny(): Boolean = width in 0..1 || height in 0..1

    /** What a text field is for. Explicit hints first, then Chrome's predictions, the input type, then words. */
    internal fun classify(node: AutofillFieldNode<*>): FieldKind {
        val attributes = node.htmlAttributes
        val hints = (node.autofillHints.orEmpty().toList() + listOfNotNull(attributes["autocomplete"]))
            .flatMap { it.split(' ') }
            .map(::normalize)
            .filter { it.isNotEmpty() }
        when {
            // Codes sent by SMS or e-mail are never an authenticator's code.
            hints.any { (it.contains("otp") || it.contains("onetimecode")) && (it.contains("sms") || it.contains("email")) } ->
                return FieldKind.IGNORED
            hints.any { it.contains("otp") || it.contains("onetimecode") } -> return FieldKind.OTP
            hints.any { it in NEW_PASSWORD_HINTS } -> return FieldKind.NEW_PASSWORD
            hints.any { it in PASSWORD_HINTS } -> return FieldKind.PASSWORD
            hints.any { it in USERNAME_HINTS } -> return FieldKind.USERNAME
            hints.any { hint -> hint == "name" || hint.startsWith("cc") || NON_LOGIN_HINT_TERMS.any { hint.contains(it) } } ->
                return FieldKind.IGNORED
        }

        // The first attribute naming a known type decides.
        for (attribute in CHROME_HINT_ATTRIBUTES) {
            val chromeTypes = attributes[attribute]?.split(',', ' ')?.map { it.trim().uppercase() }.orEmpty()
            when {
                chromeTypes.any { it in CHROME_OTP_TYPES } -> return FieldKind.OTP
                chromeTypes.any { it.startsWith("CREDIT_CARD") } -> return FieldKind.IGNORED
                chromeTypes.any { it in CHROME_NEW_PASSWORD_TYPES } -> return FieldKind.NEW_PASSWORD
                chromeTypes.any { it in CHROME_PASSWORD_TYPES } -> return FieldKind.PASSWORD
                chromeTypes.any { it in CHROME_USERNAME_TYPES } -> return FieldKind.USERNAME
            }
        }

        val texts = listOfNotNull(node.idEntry, node.hint) + WORD_ATTRIBUTES.mapNotNull { attributes[it] }
        val words = texts.map(::normalize).filter { it.isNotEmpty() }
        val wholeWords = texts.flatMap { text -> text.split(SEPARATORS).flatMap { it.split(CAMEL_HUMP) } }
            .map { it.lowercase() }
            .filter { it.isNotEmpty() }
        fun hasTerm(terms: List<String>) = words.any { word -> terms.any { word.contains(it) } }
        fun hasWord(set: Set<String>) = wholeWords.any { it in set || it.startsWith("otp") }
        val ignored = hasWord(IGNORE_WORDS) || hasTerm(IGNORE_TERMS)
        val isSmsCode = hasTerm(listOf("smscode", "smsotp", "emailcode", "emailotp"))
        val plainCode = wholeWords.any { it in PLAIN_CODE_WORDS } && !ignored &&
            (isNumericInput(node) || node.maxLength in 6..8)
        val isOtp = !isSmsCode && (wholeWords.any { it in OTP_WORDS || it.startsWith("otp") } || hasTerm(OTP_TERMS) || plainCode)
        val isOtherCode = wholeWords.any { it in OTHER_CODE_WORDS } || hasTerm(listOf("captcha"))
        val htmlType = node.htmlType()
        val variation = node.inputType and InputType.TYPE_MASK_VARIATION
        val inputClass = node.inputType and InputType.TYPE_MASK_CLASS

        val isPasswordInput = htmlType == "password" ||
            (inputClass == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) ||
            (inputClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        if (isPasswordInput) {
            return when {
                // Masked one-time-code boxes look like passwords. Other words never overrule a password input
                // (a bank PIN box may say "security code").
                isOtherCode -> FieldKind.IGNORED
                isOtp -> FieldKind.OTP
                hasTerm(NEW_PASSWORD_TERMS) -> FieldKind.NEW_PASSWORD
                else -> FieldKind.PASSWORD
            }
        }
        if (isOtp && !isOtherCode) return FieldKind.OTP
        if (ignored || isSmsCode || htmlType == "search") return FieldKind.IGNORED

        val isEmailInput = htmlType == "email" ||
            (inputClass == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS))
        return when {
            isEmailInput -> FieldKind.USERNAME
            hasTerm(PASSWORD_TERMS) -> if (hasTerm(NEW_PASSWORD_TERMS)) FieldKind.NEW_PASSWORD else FieldKind.PASSWORD
            hasTerm(USERNAME_TERMS) -> FieldKind.USERNAME
            htmlType == "tel" || inputClass == InputType.TYPE_CLASS_PHONE || hasTerm(WEAK_USERNAME_TERMS) ->
                FieldKind.WEAK_USERNAME
            else -> FieldKind.UNKNOWN
        }
    }

    fun <ID : Any> detect(
        roots: List<AutofillFieldNode<ID>>,
        log: ((String) -> Unit)? = null
    ): DetectedLoginFields<ID> {
        // Every visible username/password field with an autofill ID, in tree (BFS) order, with its frame.
        val candidates = mutableListOf<Candidate<ID>>()
        // One-time-code boxes, and one-character boxes that may make up a split code (in tree order).
        val otpCandidates = mutableListOf<Candidate<ID>>()
        val singleCharBoxes = mutableListOf<Candidate<ID>>()
        var focused: FocusedField<ID>? = null
        // Frames (null: native views) whose text fields report sizes (some engines leave them 0); only there is a
        // 0 or 1 pixel login field treated as a box the user can't see.
        val sizedFrames = mutableSetOf<Frame?>()

        for (root in roots) {
            val nodes = ArrayDeque<Pair<AutofillFieldNode<ID>, Frame?>>()
            nodes.addLast(root to null)
            while (nodes.isNotEmpty()) {
                val (node, inheritedFrame) = nodes.removeFirst()

                // Hidden views and everything inside them are never filled: a page can hide a login field so
                // the user doesn't see credentials going into it.
                if (node.isHidden()) {
                    log?.invoke("Skipped hidden view (and its children): ${node.idEntry}")
                    continue
                }

                val ownDomain = node.webDomain?.trim()?.takeIf { it.isNotEmpty() }
                val frame = if (ownDomain != null) {
                    Frame(ownDomain.lowercase(), node.webScheme?.trim()?.lowercase()?.takeIf { it.isNotEmpty() })
                } else {
                    inheritedFrame
                }

                val id = node.autofillId
                if (node.isTextInput()) {
                    if (node.width > 1 && node.height > 1) sizedFrames += frame
                    if (node.isFocused && id != null && focused == null) {
                        focused = FocusedField(id, frame?.domain, frame?.scheme)
                    }
                    val kind = classify(node)
                    val isLoginKind = kind != FieldKind.IGNORED && kind != FieldKind.UNKNOWN && kind != FieldKind.OTP
                    if (id != null && kind == FieldKind.OTP) otpCandidates += Candidate(node, frame, kind, node.isTiny())
                    if (id != null && node.maxLength == 1 && kind != FieldKind.IGNORED) singleCharBoxes += Candidate(node, frame, kind, node.isTiny())
                    when {
                        !isLoginKind -> if (kind != FieldKind.UNKNOWN) log?.invoke("Not a login field ($kind): ${node.idEntry}")
                        id == null -> log?.invoke("Login field without AutofillId skipped: ${node.idEntry}")
                        else -> {
                            candidates += Candidate(node, frame, kind, node.isTiny())
                            log?.invoke("Login Field Candidate ($kind):\\nClass: ${node.className}\\nAutofillId: $id\\nInputType: ${node.inputType}\\nHtmlType: ${node.htmlType()}\\nSize: ${node.width}x${node.height}\\nFrame: ${frame?.domain}")
                        }
                    }
                } else if (log != null && node.isFocused) {
                    log("Focused view is not a text field ->\\n" +
                        "ClassName: ${node.className}\\n" +
                        "InputType: ${node.inputType}\\n" +
                        "AutofillType: ${node.autofillType}\\n" +
                        "HtmlTag: ${node.htmlTag}\\n" +
                        "AutofillHints: ${node.autofillHints?.joinToString()}\\n" +
                        "AutofillId: $id")
                }

                for (j in 0 until node.childCount) {
                    nodes.addLast(node.getChildAt(j) to frame)
                }
            }
        }

        // Tiny boxes are skipped like hidden ones (the field the user is typing in never is).
        fun isTinyBox(candidate: Candidate<ID>) = candidate.tiny && !candidate.node.isFocused && candidate.frame in sizedFrames
        val tiny = candidates.filter { isTinyBox(it) }
        if (tiny.isNotEmpty()) log?.invoke("Skipped ${tiny.size} tiny login field(s)")
        candidates.removeAll(tiny)
        otpCandidates.removeAll { isTinyBox(it) }
        singleCharBoxes.removeAll { isTinyBox(it) }

        // A code split into one box per digit: 4 to 8 one-character boxes in a frame that take digits or look like
        // code boxes, when one of them looks like a code box or none of them is a password box (an app's PIN boxes stay
        // a password). They are code boxes, never login fields. One-character text boxes (a middle initial) don't count.
        for ((frame, all) in singleCharBoxes.groupBy { it.frame }) {
            val boxes = all.filter { it.kind == FieldKind.OTP || isNumericInput(it.node) }
            if (boxes.size !in 4..8) continue
            val looksLikeCode = boxes.any { it.kind == FieldKind.OTP }
            val pinBoxes = boxes.any { it.kind == FieldKind.PASSWORD || it.kind == FieldKind.NEW_PASSWORD }
            if (looksLikeCode || !pinBoxes) {
                val ids = boxes.map { it.node.autofillId }.toSet()
                otpCandidates.removeAll { it.frame == frame }
                otpCandidates += boxes
                candidates.removeAll { it.node.autofillId in ids }
            }
        }
        val framesWithPassword = candidates.filter { it.isPassword }.map { it.frame }.toSet()
        for (candidate in candidates) {
            if (candidate.kind == FieldKind.WEAK_USERNAME) candidate.isUsername = candidate.frame in framesWithPassword
        }
        candidates.removeAll { !it.isUsername && !it.isPassword }

        // Choose the frame first: the focused login field's, else the first password field's, else the first
        // username field's. Both fields are then taken from that frame only (same webDomain), so a credential for
        // one site is never put into a field of another frame. Native fields have no frame and are never mixed
        // with web fields either.
        val anchor = candidates.firstOrNull { it.node.isFocused }
            ?: candidates.firstOrNull { it.isPassword }
            ?: candidates.firstOrNull()
        if (anchor == null) {
            // No login field: a page of one-time-code boxes (a two-factor step) is identified by their frame.
            val otpAnchor = otpCandidates.firstOrNull { it.node.isFocused } ?: otpCandidates.firstOrNull()
                ?: return DetectedLoginFields(null, null, null, null, LoginFormKind.NONE, focused)
            val codeBoxes = otpCandidates.filter { it.frame == otpAnchor.frame }
            log?.invoke("One-time-code boxes: ${codeBoxes.size}")
            return DetectedLoginFields(
                null, null, otpAnchor.frame?.domain, otpAnchor.frame?.scheme, LoginFormKind.NONE, focused,
                otpIds = codeBoxes.mapNotNull { it.node.autofillId },
                otpSplit = isSplitCode(codeBoxes)
            )
        }
        val sameFrame = candidates.filter { it.frame == anchor.frame }
        val usernameCandidate = if (anchor.isUsername) anchor else sameFrame.firstOrNull { it.isUsername }
        // The saved password goes into the current-password field. Without one (a sign-up form) it goes into the
        // first new-password field, never into "confirm password".
        val currentPasswords = sameFrame.filter { it.kind == FieldKind.PASSWORD }
        val newPasswords = sameFrame.filter { it.kind == FieldKind.NEW_PASSWORD }
        val passwordCandidate = when {
            anchor.kind == FieldKind.PASSWORD -> anchor
            currentPasswords.isNotEmpty() -> currentPasswords.first()
            else -> newPasswords.firstOrNull()
        }
        val formKind = when {
            currentPasswords.isNotEmpty() && newPasswords.isNotEmpty() -> LoginFormKind.CHANGE_PASSWORD
            newPasswords.isNotEmpty() -> LoginFormKind.SIGNUP
            else -> LoginFormKind.LOGIN
        }
        val ignored = candidates.size - sameFrame.size
        if (ignored > 0) log?.invoke("Ignored $ignored login field(s) outside the login field's frame")
        log?.invoke("Identified Username Field: ${usernameCandidate?.node?.autofillId}; Password Field: ${passwordCandidate?.node?.autofillId}; Form: $formKind")

        val frame = anchor.frame
        if (frame != null) log?.invoke("Detected WebDomain (login field's frame): ${frame.domain}, scheme: ${frame.scheme}")

        return DetectedLoginFields(
            usernameCandidate?.node?.autofillId,
            passwordCandidate?.node?.autofillId,
            frame?.domain,
            frame?.scheme,
            formKind,
            focused,
            if (formKind == LoginFormKind.CHANGE_PASSWORD) newPasswords.first().node.autofillId else null,
            newPasswords.mapNotNull { it.node.autofillId },
            otpCandidates.filter { it.frame == anchor.frame }.mapNotNull { it.node.autofillId },
            isSplitCode(otpCandidates.filter { it.frame == anchor.frame })
        )
    }

    /** Four or more boxes that each take one character: the code goes in one digit per box. */
    private fun <ID : Any> isSplitCode(boxes: List<Candidate<ID>>): Boolean = boxes.size >= 4 && boxes.all { it.node.maxLength == 1 }

    /** A box for digits: a number or phone input type, or HTML type number or tel, or inputmode numeric. */
    private fun isNumericInput(node: AutofillFieldNode<*>): Boolean {
        val inputClass = node.inputType and InputType.TYPE_MASK_CLASS
        val htmlType = node.htmlType()
        return inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE ||
            htmlType == "number" || htmlType == "tel" || node.htmlAttributes["inputmode"]?.trim()?.lowercase() == "numeric"
    }

    private class ViewNodeFieldNode(private val node: AssistStructure.ViewNode) : AutofillFieldNode<AutofillId> {
        override val autofillId: AutofillId? get() = node.autofillId
        override val autofillHints: Array<String>? get() = node.autofillHints
        override val className: String? get() = node.className
        override val inputType: Int get() = node.inputType
        override val isFocused: Boolean get() = node.isFocused
        override val isFocusable: Boolean get() = node.isFocusable
        override val isClickable: Boolean get() = node.isClickable
        override val isEnabled: Boolean get() = node.isEnabled
        override val visibility: Int get() = node.visibility
        override val idEntry: String? get() = node.idEntry
        override val hint: String? get() = node.hint
        override val webDomain: String? get() = node.webDomain
        override val webScheme: String?
            get() = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) node.webScheme else null
        override val autofillType: Int get() = node.autofillType
        override val width: Int get() = node.width
        override val height: Int get() = node.height
        override val htmlTag: String? get() = node.htmlInfo?.tag
        override val htmlAttributes: Map<String, String>
            get() = node.htmlInfo?.attributes.orEmpty()
                .filter { it.first != null }
                .associate { it.first.lowercase() to (it.second ?: "") }
        override val textValue: String?
            get() = node.autofillValue?.takeIf { it.isText }?.textValue?.toString() ?: node.text?.toString()
        override val maxLength: Int
            get() = htmlAttributes["maxlength"]?.trim()?.toIntOrNull()
                ?: if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) node.maxTextLength else -1
        override val childCount: Int get() = node.childCount
        override fun getChildAt(index: Int): AutofillFieldNode<AutofillId> = ViewNodeFieldNode(node.getChildAt(index))
    }
}
