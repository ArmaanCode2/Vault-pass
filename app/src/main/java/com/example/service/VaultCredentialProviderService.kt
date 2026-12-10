package com.example.service

import android.os.Build
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * VaultPass in Android's sign-in sheet (Credential Manager, Android 14+): its passkeys and logins when an app or a
 * browser asks, and "Save in VaultPass" when one creates a passkey or saves a login. The user turns it on under
 * Settings → Passwords, passkeys & accounts. Picking an entry opens [com.example.ui.CredentialProviderActivity].
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class VaultCredentialProviderService : CredentialProviderService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>
    ) {
        val container = (application as com.example.VaultPassApplication).container
        val unlocked = vaultOpen(container)
        val job = serviceScope.launch {
            val response = try {
                val caller = request.callingAppInfo?.let { CredentialProviderSupport.resolveCaller(this@VaultCredentialProviderService, it) }
                when {
                    caller == null || caller is CredentialCaller.Untrusted -> BeginGetCredentialResponse()
                    unlocked -> CredentialProviderSupport.beginGetResponse(this@VaultCredentialProviderService, request, container)
                    else -> CredentialProviderSupport.lockedResponse(this@VaultCredentialProviderService)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                container.autofillDiagnosticsRepository.logError("Sign-in sheet request failed: ${e.message}")
                callback.onError(GetCredentialUnknownException(e.message))
                return@launch
            }
            callback.onResult(response)
        }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>
    ) {
        val container = (application as com.example.VaultPassApplication).container
        val job = serviceScope.launch {
            // Offered also while the vault is locked: the activity unlocks it before saving.
            val response = try {
                CredentialProviderSupport.beginCreateResponse(this@VaultCredentialProviderService, request, container)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                container.autofillDiagnosticsRepository.logError("Sign-in sheet save request failed: ${e.message}")
                callback.onError(CreateCredentialUnknownException(e.message))
                return@launch
            }
            callback.onResult(response)
        }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    /** An app signed the user out: VaultPass keeps no sign-in state for apps, so there is nothing to clear. */
    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>
    ) {
        callback.onResult(null)
    }

    companion object {
        /** An auto-lock deadline that passed while the phone slept locks first (as for autofill). Main thread. */
        fun vaultOpen(container: com.example.di.AppContainer): Boolean {
            container.vaultSessionManager.lockIfExpired()
            val dek = container.cryptoManager.getSoftwareDek() ?: return false
            java.util.Arrays.fill(dek, 0.toByte())
            return true
        }
    }
}
