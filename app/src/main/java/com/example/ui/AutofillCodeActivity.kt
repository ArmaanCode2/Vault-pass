package com.example.ui

/**
 * [AutofillAuthActivity] with a see-through window, for two-factor fills: with the vault open it works out the code,
 * fills and closes without drawing anything; with the vault locked it shows the lock screen as usual.
 */
class AutofillCodeActivity : AutofillAuthActivity()
