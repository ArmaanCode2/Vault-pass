package com.example

import android.app.PendingIntent
import android.text.InputType
import android.view.View
import com.example.service.AutofillFieldDetector
import com.example.service.AutofillFieldNode
import com.example.service.LoginFormKind
import com.example.service.VaultAutofillService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F6: the locked-vault authentication must be attached to the detected login fields, never to the root view. */
class AutofillFieldDetectorTest {

    private class FakeNode(
        override val autofillId: String?,
        override val className: String? = null,
        override val autofillHints: Array<String>? = null,
        override val inputType: Int = 0,
        override val isFocused: Boolean = false,
        override val idEntry: String? = null,
        override val hint: String? = null,
        override val webDomain: String? = null,
        override val webScheme: String? = null,
        override val visibility: Int = View.VISIBLE,
        override val autofillType: Int = View.AUTOFILL_TYPE_NONE,
        override val width: Int = -1,
        override val height: Int = -1,
        override val htmlTag: String? = null,
        override val htmlAttributes: Map<String, String> = emptyMap(),
        val maxLengthOverride: Int = -1,
        val children: List<FakeNode> = emptyList()
    ) : AutofillFieldNode<String> {
        override val maxLength: Int get() = maxLengthOverride
        override val isFocusable: Boolean get() = inputType != 0
        override val isClickable: Boolean = false
        override val isEnabled: Boolean = true
        override val childCount: Int get() = children.size
        override fun getChildAt(index: Int): AutofillFieldNode<String> = children[index]
    }

    private val textInput = InputType.TYPE_CLASS_TEXT
    private val passwordInput = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    private fun root(vararg children: FakeNode, focused: Boolean = false, webDomain: String? = null) = FakeNode(
        autofillId = "root",
        className = "com.android.internal.policy.DecorView",
        isFocused = focused,
        webDomain = webDomain,
        children = listOf(FakeNode("container", className = "android.widget.LinearLayout", children = children.toList()))
    )

    private fun usernameField(id: String = "user", focused: Boolean = false, visibility: Int = View.VISIBLE) =
        FakeNode(id, className = "android.widget.EditText", inputType = textInput, idEntry = "username_input",
            isFocused = focused, visibility = visibility)

    private fun passwordField(id: String = "pass", focused: Boolean = false, visibility: Int = View.VISIBLE) =
        FakeNode(id, className = "android.widget.EditText", inputType = passwordInput, idEntry = "pwd",
            isFocused = focused, visibility = visibility)

    private fun frame(id: String, domain: String, vararg children: FakeNode, scheme: String? = null, visibility: Int = View.VISIBLE) =
        FakeNode(id, className = "android.webkit.WebView", webDomain = domain, webScheme = scheme,
            visibility = visibility, children = children.toList())

    @Test
    fun loginForm_selectsUsernameAndPasswordFields_notRoot() {
        val fields = AutofillFieldDetector.detect(listOf(root(usernameField(), passwordField(), focused = true)))

        assertEquals("user", fields.usernameId)
        assertEquals("pass", fields.passwordId)
        assertEquals(listOf("user", "pass"), fields.fieldIds)
        assertFalse(fields.fieldIds.contains("root"))
        assertFalse(fields.fieldIds.contains("container"))
    }

    @Test
    fun usernameAndPasswordViaAutofillHints() {
        val email = FakeNode("email", className = "android.widget.EditText", inputType = textInput,
            autofillHints = arrayOf(View.AUTOFILL_HINT_EMAIL_ADDRESS))
        val secret = FakeNode("secret", className = "android.widget.EditText", inputType = textInput,
            autofillHints = arrayOf(View.AUTOFILL_HINT_PASSWORD))

        val fields = AutofillFieldDetector.detect(listOf(root(email, secret)))

        assertEquals(listOf("email", "secret"), fields.fieldIds)
    }

    @Test
    fun passwordOnlyForm_selectsOnlyPassword() {
        val fields = AutofillFieldDetector.detect(listOf(root(passwordField())))

        assertNull(fields.usernameId)
        assertEquals("pass", fields.passwordId)
        assertEquals(listOf("pass"), fields.fieldIds)
    }

    @Test
    fun usernameOnlyForm_selectsOnlyUsername() {
        val fields = AutofillFieldDetector.detect(listOf(root(usernameField())))

        assertEquals("user", fields.usernameId)
        assertNull(fields.passwordId)
        assertEquals(listOf("user"), fields.fieldIds)
    }

    @Test
    fun noLoginFields_selectsNothing_evenThoughRootHasAnAutofillId() {
        val label = FakeNode("label", className = "android.widget.TextView", hint = "Welcome")
        val search = FakeNode("search", className = "android.widget.EditText", inputType = textInput, idEntry = "search_box")

        val fields = AutofillFieldDetector.detect(listOf(root(label, search, focused = true)))

        assertNull(fields.usernameId)
        assertNull(fields.passwordId)
        assertTrue(fields.fieldIds.isEmpty())
    }

    @Test
    fun nodeWithoutAutofillId_isSkipped_nextCandidateUsed() {
        val noId = FakeNode(null, className = "android.widget.EditText", inputType = passwordInput, idEntry = "password_old")
        val fields = AutofillFieldDetector.detect(listOf(root(noId, passwordField("pass2"))))

        assertEquals("pass2", fields.passwordId)
    }

    @Test
    fun fieldsInSecondWindow_areFound() {
        val firstWindow = FakeNode("root1", className = "com.android.internal.policy.DecorView")
        val fields = AutofillFieldDetector.detect(listOf(firstWindow, root(usernameField(), passwordField())))

        assertEquals(listOf("user", "pass"), fields.fieldIds)
    }

    @Test
    fun webDomain_isReportedFromStructure() {
        val fields = AutofillFieldDetector.detect(listOf(root(usernameField(), passwordField(), webDomain = "example.com")))

        assertEquals("example.com", fields.webDomain)
    }

    @Test
    fun webDomain_iframeAroundLoginField_winsOverPageDomain() {
        val iframe = FakeNode("iframe", className = "android.webkit.WebView", webDomain = "login.idp-example.net",
            children = listOf(usernameField(), passwordField()))
        val fields = AutofillFieldDetector.detect(listOf(root(iframe, webDomain = "shop.example.com")))

        assertEquals(listOf("user", "pass"), fields.fieldIds)
        assertEquals("login.idp-example.net", fields.webDomain)
    }

    @Test
    fun webDomain_earlierAdFrame_doesNotReplaceTheLoginFieldsPageDomain() {
        // BFS meets the ad iframe's domain before the page's own login fields.
        val adFrame = FakeNode("ad", className = "android.webkit.WebView", webDomain = "ads.tracker-example.com")
        val page = FakeNode("page", className = "android.webkit.WebView", webDomain = "bank.example.com",
            children = listOf(FakeNode("form", className = "android.view.View",
                children = listOf(usernameField(), passwordField()))))
        val fields = AutofillFieldDetector.detect(listOf(root(adFrame, page)))

        assertEquals("bank.example.com", fields.webDomain)
    }

    // --- H1: fields are only taken from the chosen frame, and never hidden fields ---

    @Test
    fun crossFrame_passwordInAnotherDomainsIframe_isNeverReturned() {
        // bank.com page with a focused username field; evil.org iframe holds a password field.
        val page = frame("page", "bank.com", usernameField("bankUser", focused = true),
            frame("evil", "evil.org", passwordField("evilPass")))
        val fields = AutofillFieldDetector.detect(listOf(root(page)))

        assertEquals("bank.com", fields.webDomain)
        assertEquals("bankUser", fields.usernameId)
        assertNull("The other frame's password field must not be filled", fields.passwordId)
        assertEquals(listOf("bankUser"), fields.fieldIds)
    }

    @Test
    fun crossFrame_focusedFieldInEvilIframe_getsOnlyItsOwnFrameAndDomain() {
        val page = frame("page", "bank.com", usernameField("bankUser"), passwordField("bankPass"),
            frame("evil", "evil.org", usernameField("evilUser", focused = true)))
        val fields = AutofillFieldDetector.detect(listOf(root(page)))

        assertEquals("evil.org", fields.webDomain)
        assertEquals(listOf("evilUser"), fields.fieldIds)
    }

    @Test
    fun crossFrame_noFocus_passwordFramesFieldsOnly() {
        val userFrame = frame("f1", "accounts.example.com", usernameField("user1"))
        val passFrame = frame("f2", "other.example.org", passwordField("pass2"))
        val fields = AutofillFieldDetector.detect(listOf(root(userFrame, passFrame)))

        assertEquals("other.example.org", fields.webDomain)
        assertNull(fields.usernameId)
        assertEquals("pass2", fields.passwordId)
    }

    @Test
    fun crossFrame_nativeFieldsAreNotMixedWithWebFields() {
        val fields = AutofillFieldDetector.detect(listOf(root(usernameField("nativeUser", focused = true),
            frame("web", "evil.org", passwordField("webPass")))))

        assertNull(fields.webDomain)
        assertEquals(listOf("nativeUser"), fields.fieldIds)
    }

    @Test
    fun sameFrame_usernameAndPassword_stillBothReturned() {
        val page = frame("page", "bank.com", usernameField("u", focused = true), passwordField("p"),
            frame("ad", "ads.example.net"))
        val fields = AutofillFieldDetector.detect(listOf(root(page)))

        assertEquals("bank.com", fields.webDomain)
        assertEquals(listOf("u", "p"), fields.fieldIds)
    }

    @Test
    fun hiddenPasswordField_isNeverReturned() {
        for (hidden in listOf(View.INVISIBLE, View.GONE)) {
            val page = frame("page", "bank.com", usernameField("u", focused = true), passwordField("hiddenPass", visibility = hidden))
            val fields = AutofillFieldDetector.detect(listOf(root(page)))

            assertEquals(listOf("u"), fields.fieldIds)
        }
    }

    @Test
    fun fieldsInsideAHiddenContainerOrFrame_areNeverReturned() {
        val hiddenBox = FakeNode("box", className = "android.view.View", visibility = View.INVISIBLE,
            children = listOf(passwordField("insideHiddenBox")))
        val hiddenFrame = frame("hiddenFrame", "bank.com", usernameField("insideHiddenFrame"), visibility = View.GONE)
        val page = frame("page", "bank.com", hiddenBox, hiddenFrame, passwordField("visiblePass"))
        val fields = AutofillFieldDetector.detect(listOf(root(page)))

        assertEquals(listOf("visiblePass"), fields.fieldIds)
    }

    @Test
    fun hiddenFieldsOnly_selectNothing() {
        val fields = AutofillFieldDetector.detect(listOf(root(
            usernameField(visibility = View.GONE), passwordField(visibility = View.INVISIBLE), focused = true)))

        assertTrue(fields.fieldIds.isEmpty())
        assertNull(fields.webDomain)
    }

    @Test
    fun webScheme_isTheLoginFieldsFrameScheme() {
        val page = frame("page", "example.com",
            frame("login", "login.example.com", usernameField(), passwordField(), scheme = "HTTP"), scheme = "https")
        val fields = AutofillFieldDetector.detect(listOf(root(page)))

        assertEquals("login.example.com", fields.webDomain)
        assertEquals("http", fields.webScheme)
        assertNull("Unknown scheme stays null",
            AutofillFieldDetector.detect(listOf(root(usernameField(), webDomain = "example.com"))).webScheme)
    }

    @Test
    fun webDomain_isNull_whenLoginFieldIsOutsideWebContent() {
        val webView = FakeNode("web", className = "android.webkit.WebView", webDomain = "example.com")
        val fields = AutofillFieldDetector.detect(listOf(root(webView, usernameField(), passwordField())))

        assertEquals(listOf("user", "pass"), fields.fieldIds)
        assertNull(fields.webDomain)
    }

    @Test
    fun webDomain_isNull_whenNoLoginFieldFound() {
        val fields = AutofillFieldDetector.detect(listOf(root(webDomain = "example.com")))

        assertNull(fields.webDomain)
    }

    // --- Phase 1: fields as Chrome reports them, hints, form kinds, boxes that are not login fields ---

    /**
     * A page field as Chrome reports it (Chromium FormData.fillViewStructure): no class name, input type or view id;
     * HTML attributes, the placeholder as hint and the autocomplete attribute as autofill hints.
     */
    private fun chromeField(
        id: String,
        type: String = "text",
        name: String = "",
        placeholder: String? = null,
        autocomplete: String? = null,
        computed: String = "",
        focused: Boolean = false,
        width: Int = 900,
        height: Int = 140,
        extra: Map<String, String> = emptyMap()
    ) = FakeNode(
        id,
        autofillHints = autocomplete?.split(" ")?.toTypedArray(),
        isFocused = focused,
        hint = placeholder,
        autofillType = View.AUTOFILL_TYPE_TEXT,
        width = width,
        height = height,
        htmlTag = "input",
        htmlAttributes = mapOf("name" to name, "type" to type, "label" to "", "id" to "", "computed-autofill-hints" to computed) + extra
    )

    private fun chromeForm(domain: String, vararg fields: FakeNode) = FakeNode(
        "form", className = "android.widget.FrameLayout", webDomain = domain, webScheme = "https",
        width = 1080, height = 2000, htmlTag = "form", children = fields.toList()
    )

    @Test
    fun chrome_unfocusedPasswordBoxWithoutClassOrInputType_isFound() {
        // Before Phase 1 the gatekeeper dropped this password box: Chrome sends no class name and no input type.
        val fields = AutofillFieldDetector.detect(listOf(root(chromeForm("www.example.com",
            chromeField("user", name = "login", placeholder = "Phone number or email", focused = true),
            chromeField("pass", type = "password", name = "pass")))))

        assertEquals("user", fields.usernameId)
        assertEquals("pass", fields.passwordId)
        assertEquals("www.example.com", fields.webDomain)
        assertEquals(LoginFormKind.LOGIN, fields.formKind)
    }

    @Test
    fun webAutocompleteHints_currentPasswordNewPasswordAndEmail_areLoginFields() {
        // A current-password / new-password hint passed the old gatekeeper but was never counted as a password.
        for (hint in listOf("current-password", "new-password")) {
            val box = FakeNode("p", className = "android.widget.EditText", inputType = textInput, autofillHints = arrayOf(hint))
            assertEquals(hint, "p", AutofillFieldDetector.detect(listOf(root(box))).passwordId)
        }
        val email = FakeNode("e", className = "android.widget.EditText", inputType = textInput, autofillHints = arrayOf("email"))
        assertEquals("e", AutofillFieldDetector.detect(listOf(root(email))).usernameId)
    }

    @Test
    fun moreUsernameWords_loginUserIdEmailInputTypeAndHtmlNames() {
        val cases = listOf(
            FakeNode("a", className = "android.widget.EditText", inputType = textInput, idEntry = "login_field"),
            FakeNode("b", className = "android.widget.EditText", inputType = textInput, hint = "User ID"),
            FakeNode("c", className = "android.widget.EditText",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS),
            chromeField("d", type = "email", name = "loginfmt"),
            chromeField("e", name = "identifier"),
            FakeNode("f", className = "android.widget.EditText", inputType = textInput, hint = "Usuario")
        )
        for (box in cases) {
            assertEquals(box.autofillId, AutofillFieldDetector.detect(listOf(root(box))).usernameId)
        }
    }

    @Test
    fun chromeFieldTypePredictions_areUsedWhenThePageGivesNoOtherClue() {
        val fields = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("u", name = "f1", computed = "USERNAME"),
            chromeField("p", name = "f2", computed = "PASSWORD")))))

        assertEquals("u", fields.usernameId)
        assertEquals("p", fields.passwordId)
    }

    @Test
    fun localizedPasswordWord_isFoundWithoutAPasswordInputType() {
        val box = FakeNode("p", className = "android.widget.EditText", inputType = textInput, hint = "Contraseña")
        assertEquals("p", AutofillFieldDetector.detect(listOf(root(box))).passwordId)
    }

    @Test
    fun signupForm_passwordGoesIntoTheFirstNewPasswordBox_neverConfirm() {
        val fields = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("email", type = "email", autocomplete = "email", focused = true),
            chromeField("new", type = "password", autocomplete = "new-password"),
            chromeField("confirm", type = "password", name = "password_confirmation")))))

        assertEquals("email", fields.usernameId)
        assertEquals("new", fields.passwordId)
        assertEquals(LoginFormKind.SIGNUP, fields.formKind)
    }

    @Test
    fun changePasswordForm_passwordGoesIntoTheCurrentBox_evenWithANewBoxFocused() {
        val fields = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("current", type = "password", name = "old_password"),
            chromeField("new", type = "password", name = "new_password", focused = true),
            chromeField("confirm", type = "password", name = "confirm_password")))))

        assertEquals("current", fields.passwordId)
        assertNull(fields.usernameId)
        assertEquals(LoginFormKind.CHANGE_PASSWORD, fields.formKind)
        assertEquals("A save stores the first new password", "new", fields.newPasswordId)
        assertEquals("A generated password fills every new box", listOf("new", "confirm"), fields.newPasswordIds)
    }

    @Test
    fun boxesThatAreNotLoginFields_areIgnored() {
        val notLogin = listOf(
            chromeField("search", type = "search", name = "q", focused = true),
            chromeField("captcha", name = "captcha_answer"),
            chromeField("otp", name = "code", autocomplete = "one-time-code"),
            chromeField("coupon", name = "coupon_code"),
            chromeField("predictedOtp", name = "f9", computed = "ONE_TIME_CODE"),
            FakeNode("maskedOtp", className = "android.widget.EditText",
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, idEntry = "otp_input"),
            chromeField("remember", type = "checkbox", name = "remember_password"),
            FakeNode("toggle", className = "android.widget.EditText", inputType = passwordInput, autofillType = View.AUTOFILL_TYPE_TOGGLE),
            FakeNode("cardName", className = "android.widget.EditText", inputType = textInput, autofillHints = arrayOf("cc-name"))
        )
        for (box in notLogin) {
            val fields = AutofillFieldDetector.detect(listOf(root(box)))
            assertTrue("${box.autofillId} must not be a login field", fields.fieldIds.isEmpty())
        }
        assertEquals("A bank PIN box is still a password", "pin", AutofillFieldDetector.detect(listOf(root(
            FakeNode("pin", className = "android.widget.EditText",
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, idEntry = "et_mpin")))).passwordId)
    }

    @Test
    fun phoneNumberBox_countsAsUsernameOnlyNextToAPassword() {
        val phone = FakeNode("phone", className = "android.widget.EditText", inputType = InputType.TYPE_CLASS_PHONE, hint = "Mobile number")
        assertTrue(AutofillFieldDetector.detect(listOf(root(phone))).fieldIds.isEmpty())

        val withPassword = AutofillFieldDetector.detect(listOf(root(phone, passwordField())))
        assertEquals("phone", withPassword.usernameId)
        assertEquals("pass", withPassword.passwordId)
    }

    @Test
    fun tinyLoginBox_isSkipped_whenTheStructureReportsSizes() {
        val fields = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("email", type = "email", focused = true),
            chromeField("trap", type = "password", width = 1, height = 1)))))

        assertEquals("email", fields.usernameId)
        assertNull(fields.passwordId)

        // An engine that reports no sizes at all (every box 0x0) must not lose its fields.
        val unsized = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("email", type = "email", focused = true, width = 0, height = 0),
            chromeField("pass", type = "password", width = 0, height = 0)))))
        assertEquals(listOf("email", "pass"), unsized.fieldIds)
    }

    @Test
    fun boxMarkedInvisibleByTheBrowser_isSkipped() {
        val fields = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("email", type = "email", focused = true),
            chromeField("hidden", type = "password", extra = mapOf("visibility" to "invisible"))))))

        assertEquals(listOf("email"), fields.fieldIds)
    }

    @Test
    fun focusedTextBox_isReported_forManualRequests() {
        val message = FakeNode("msg", className = "android.widget.EditText", inputType = textInput, idEntry = "chat_message", isFocused = true)
        val fields = AutofillFieldDetector.detect(listOf(root(message)))

        assertTrue(fields.fieldIds.isEmpty())
        assertEquals("msg", fields.focused?.id)
        assertEquals("msg", fields.manualFallback(manualRequest = true)?.id)
        assertNull("Automatic requests never offer an unrecognised box", fields.manualFallback(manualRequest = false))

        val login = AutofillFieldDetector.detect(listOf(root(usernameField(focused = true), passwordField())))
        assertNull("The focused box is a login field: no fallback", login.manualFallback(manualRequest = true))

        // An unrecognised focused box next to a login form still gets "Search VaultPass…" on a manual request.
        val unknownNextToPassword = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("f12", name = "f12", focused = true),
            chromeField("pass", type = "password", name = "pass")))))
        assertEquals(listOf("pass"), unknownNextToPassword.fieldIds)
        assertEquals("f12", unknownNextToPassword.manualFallback(manualRequest = true)?.id)
    }

    @Test
    fun wordsMatchWhole_soPasswordBoxesAreNotDroppedForPartsOfWords() {
        fun masked(idEntry: String? = null, hint: String? = null) = FakeNode("p", className = "android.widget.EditText",
            inputType = passwordInput, idEntry = idEntry, hint = hint)
        assertEquals("\"rootPassword\" contains the letters o-t-p", "p",
            AutofillFieldDetector.detect(listOf(root(masked(idEntry = "rootPassword")))).passwordId)
        assertEquals("A PIN box saying \"Security code\" is still a password", "p",
            AutofillFieldDetector.detect(listOf(root(masked(hint = "Security code")))).passwordId)
        for (code in listOf(masked(idEntry = "enterOTP"), masked(idEntry = "otpCode"), masked(hint = "2FA code"))) {
            assertTrue("${code.idEntry ?: code.hint} is a code box", AutofillFieldDetector.detect(listOf(root(code))).fieldIds.isEmpty())
        }
        val emailOtp = FakeNode("c", className = "android.widget.EditText", inputType = textInput, autofillHints = arrayOf("emailOTPCode"))
        assertTrue(AutofillFieldDetector.detect(listOf(root(emailOtp))).fieldIds.isEmpty())
    }

    @Test
    fun chromePredictions_computedTypeWins_andCardFieldsAreIgnored() {
        val fields = AutofillFieldDetector.detect(listOf(root(chromeForm("example.com",
            chromeField("p", type = "password", name = "f1", computed = "PASSWORD",
                extra = mapOf("crowdsourcing-autofill-hints" to "ACCOUNT_CREATION_PASSWORD"))))))
        assertEquals("p", fields.passwordId)
        assertEquals(LoginFormKind.LOGIN, fields.formKind)

        val cvc = chromeField("cvc", type = "password", name = "f2", computed = "CREDIT_CARD_VERIFICATION_CODE")
        assertTrue(AutofillFieldDetector.detect(listOf(root(chromeForm("shop.example.com", cvc)))).fieldIds.isEmpty())
    }

    @Test
    fun tinyRule_appliesPerFrame_aSizedNativeBoxDoesNotDropUnsizedWebFields() {
        // A browser's own (sized) URL bar next to page fields from an engine that reports no sizes.
        val urlBar = FakeNode("url", className = "android.widget.EditText", inputType = textInput, idEntry = "url_bar",
            width = 900, height = 120)
        val page = frame("page", "example.com",
            chromeField("email", type = "email", width = 0, height = 0),
            chromeField("pass", type = "password", width = 0, height = 0))
        val fields = AutofillFieldDetector.detect(listOf(root(urlBar, page)))

        assertEquals(listOf("email", "pass"), fields.fieldIds)
    }

    @Test
    fun focusedBox_carriesItsFramesDomain_andANonTextViewIsNeverTheFocusedBox() {
        val page = frame("page", "news.example.com", chromeField("q", type = "search", focused = true))
        val fields = AutofillFieldDetector.detect(listOf(root(page)))
        assertEquals("news.example.com", fields.focused?.webDomain)

        val decorFocused = AutofillFieldDetector.detect(listOf(root(FakeNode("label", className = "android.widget.TextView"), focused = true)))
        assertNull(decorFocused.focused)
    }

    // --- Phase 5: one-time-code boxes ---

    @Test
    fun codeBoxes_areFound_andAPageOfThemIsIdentifiedByItsFrame() {
        val page = AutofillFieldDetector.detect(listOf(root(chromeForm("accounts.example.com",
            chromeField("code", name = "otp", autocomplete = "one-time-code", focused = true)))))
        assertTrue(page.fieldIds.isEmpty())
        assertEquals(listOf("code"), page.otpIds)
        assertEquals("accounts.example.com", page.webDomain)
        assertFalse(page.otpSplit)

        val masked = FakeNode("m", className = "android.widget.EditText",
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, idEntry = "otp_input")
        assertEquals(listOf("m"), AutofillFieldDetector.detect(listOf(root(masked))).otpIds)
        val words = FakeNode("w", className = "android.widget.EditText", inputType = InputType.TYPE_CLASS_NUMBER, hint = "6-digit code")
        assertEquals(listOf("w"), AutofillFieldDetector.detect(listOf(root(words))).otpIds)

        // Card security codes and captchas are never one-time codes.
        for (box in listOf(chromeField("cvc", name = "cvc"), chromeField("cap", name = "captcha"))) {
            assertTrue(AutofillFieldDetector.detect(listOf(root(chromeForm("shop.example.com", box)))).otpIds.isEmpty())
        }
        assertTrue("A login page without code boxes has none",
            AutofillFieldDetector.detect(listOf(root(usernameField(), passwordField()))).otpIds.isEmpty())
    }

    @Test
    fun smsAndEmailCodes_areNotAuthenticatorCodes_butPlainCodeBoxesAre() {
        val sms = FakeNode("sms", className = "android.widget.EditText", inputType = InputType.TYPE_CLASS_NUMBER, autofillHints = arrayOf("smsOTPCode"))
        assertTrue(AutofillFieldDetector.detect(listOf(root(sms))).otpIds.isEmpty())
        val email = chromeField("e", name = "email_code", type = "tel")
        assertTrue(AutofillFieldDetector.detect(listOf(root(chromeForm("x.example", email)))).otpIds.isEmpty())

        // Microsoft's code box (name "otc", type tel) and a box labelled just "Code" that takes digits.
        val otc = chromeField("otc", type = "tel", name = "otc")
        assertEquals(listOf("otc"), AutofillFieldDetector.detect(listOf(root(chromeForm("login.live.com", otc)))).otpIds)
        val code = FakeNode("c", className = "android.widget.EditText", inputType = InputType.TYPE_CLASS_NUMBER, hint = "Code")
        assertEquals(listOf("c"), AutofillFieldDetector.detect(listOf(root(code))).otpIds)
        val promo = FakeNode("p", className = "android.widget.EditText", inputType = InputType.TYPE_CLASS_NUMBER, hint = "Promo code")
        assertTrue(AutofillFieldDetector.detect(listOf(root(promo))).otpIds.isEmpty())
    }

    @Test
    fun pinBoxes_stayAPassword_andAOneLetterTextBoxIsNotADigit() {
        fun pinBox(i: Int) = FakeNode("p$i", className = "android.widget.EditText",
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, idEntry = "pin$i", maxLengthOverride = 1)
        val pin = AutofillFieldDetector.detect(listOf(root(*(1..4).map { pinBox(it) }.toTypedArray())))
        assertTrue("An app's PIN boxes are not a code", pin.otpIds.isEmpty())
        assertEquals("p1", pin.passwordId)

        fun digitBox(i: Int) = FakeNode("d$i", className = "android.widget.EditText", inputType = InputType.TYPE_CLASS_NUMBER, maxLengthOverride = 1)
        val initial = FakeNode("mi", className = "android.widget.EditText", inputType = InputType.TYPE_CLASS_TEXT, hint = "Middle initial", maxLengthOverride = 1)
        val code = AutofillFieldDetector.detect(listOf(root(initial, *(1..6).map { digitBox(it) }.toTypedArray())))
        assertEquals((1..6).map { "d$it" }, code.otpIds)
        assertTrue(code.otpSplit)
    }

    @Test
    fun splitCodeBoxes_oneDigitEach() {
        fun digit(i: Int, otpHint: Boolean = false) = chromeField(
            "d$i", type = "tel", name = "digit$i", autocomplete = if (otpHint) "one-time-code" else null,
            focused = i == 1, extra = mapOf("maxlength" to "1")
        ).let { FakeNode(it.autofillId, autofillHints = it.autofillHints, isFocused = it.isFocused, autofillType = it.autofillType,
            width = 120, height = 140, htmlTag = "input", htmlAttributes = it.htmlAttributes, maxLengthOverride = 1) }
        val split = AutofillFieldDetector.detect(listOf(root(chromeForm("login.example-bank.com", *(1..6).map { digit(it, it == 1) }.toTypedArray()))))
        assertEquals((1..6).map { "d$it" }, split.otpIds)
        assertTrue(split.otpSplit)
        assertTrue("Digit boxes are never login fields", split.fieldIds.isEmpty())

        // Three one-character boxes are not a code.
        val three = AutofillFieldDetector.detect(listOf(root(chromeForm("x.example", *(1..3).map { digit(it) }.toTypedArray()))))
        assertTrue(three.otpIds.isEmpty())
    }

    @Test
    fun authPendingIntent_isMutableAndCancelCurrentOnApi31Plus() {
        for (sdk in listOf(31, 34, 36)) {
            val flags = VaultAutofillService.authPendingIntentFlags(sdk)
            assertTrue(flags and PendingIntent.FLAG_MUTABLE != 0)
            assertTrue(flags and PendingIntent.FLAG_CANCEL_CURRENT != 0)
            assertEquals(0, flags and PendingIntent.FLAG_IMMUTABLE)
        }
    }

    @Test
    fun authPendingIntent_isNotImmutableBelowApi31() {
        for (sdk in listOf(24, 28, 30)) {
            val flags = VaultAutofillService.authPendingIntentFlags(sdk)
            assertEquals(PendingIntent.FLAG_CANCEL_CURRENT, flags)
            assertEquals(0, flags and PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
