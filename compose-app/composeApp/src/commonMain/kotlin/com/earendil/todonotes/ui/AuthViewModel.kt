package com.earendil.todonotes.ui

import com.earendil.todonotes.data.sync.AdminUserResponse
import com.earendil.todonotes.data.sync.ApiKey
import com.earendil.todonotes.getPlatform
import com.earendil.todonotes.data.sync.AuthManager
import com.earendil.todonotes.data.sync.AuthResult
import com.earendil.todonotes.data.sync.SessionExpiredException
import com.earendil.todonotes.data.sync.SettingsResponse
import com.earendil.todonotes.data.sync.SetupStatusResponse
import com.earendil.todonotes.data.sync.SyncManager
import com.earendil.todonotes.data.sync.SyncPrefs
import com.earendil.todonotes.data.sync.UserProfileResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * UI-Zustand des Auth-Gate / Login-Flow (M7d-3).
 */
sealed class AuthUiState {
    /** Server-Status wird geladen. */
    data object Loading : AuthUiState()
    /** Keine Server-URL gesetzt → User muss IP eingeben (nur App). */
    data object NeedsServerUrl : AuthUiState()
    /** Noch kein Admin → Setup-Bildschirm. */
    data class NeedsSetup(val openRegistration: Boolean) : AuthUiState()
    /** Admin existiert, User nicht eingeloggt → Login. */
    data class NeedsLogin(val openRegistration: Boolean) : AuthUiState()
    /** Angemeldet, aber der Server antwortet nicht. */
    data class ServerDown(val reason: String) : AuthUiState()
    /** Eingeloggt → App. */
    data object Authenticated : AuthUiState()
}

private const val EXPIRED = "Deine Anmeldung ist abgelaufen. Bitte melde dich neu an."

/**
 * Plain-Kotlin-ViewModel für Auth-Gate + Settings (M7d-3).
 *
 * Prüft beim Start: Token vorhanden? → Profil abrufen → Authenticated.
 * Kein Token → setup-status abrufen → NeedsSetup oder NeedsLogin.
 */
class AuthViewModel(
    private val authManager: AuthManager,
    private val syncManager: SyncManager,
    private val prefs: SyncPrefs,
    scope: CoroutineScope
) {
    private val vmScope = CoroutineScope(scope.coroutineContext + SupervisorJob())

    private val _state = MutableStateFlow<AuthUiState>(AuthUiState.Loading)
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    private val _profile = MutableStateFlow<UserProfileResponse?>(null)
    val profile: StateFlow<UserProfileResponse?> = _profile.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Anmelden, Registrieren oder Einrichten läuft gerade. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Admin-User-Liste (für Admin-Panel). */
    private val _adminUsers = MutableStateFlow<List<AdminUserResponse>>(emptyList())
    val adminUsers: StateFlow<List<AdminUserResponse>> = _adminUsers.asStateFlow()

    private val _settings = MutableStateFlow<SettingsResponse?>(null)
    val settings: StateFlow<SettingsResponse?> = _settings.asStateFlow()

    /** Avatar-Bytes (roh) für die Anzeige. null = kein Avatar. */
    private val _avatarBytes = MutableStateFlow<ByteArray?>(null)
    val avatarBytes: StateFlow<ByteArray?> = _avatarBytes.asStateFlow()

    init {
        syncManager.onUnauthorized = {
            vmScope.launch {
                if (_state.value == AuthUiState.Authenticated) {
                    endSession(keepSyncState = true)
                    _error.value = EXPIRED
                }
            }
        }
    }

    /** Zeigt den Ladebildschirm und fragt den Server erneut. */
    fun retry() {
        _state.value = AuthUiState.Loading
        checkAuth()
    }

    /** Beim Start prüfen: Token + Setup-Status.
     *  Wenn keine serverUrl: NeedsServerUrl (außer Web hat defaultServerUrl).
     *
     *  Selbstheilung auf Wasm: Ist eine gespeicherte serverUrl NICHT erreichbar
     *  (z.B. versehentlich falsch eingegeben, s. Produktions-Test), wird sie
     *  verworfen und durch die defaultServerUrl (window.location.origin) ersetzt.
     *  Der Nutzer einer Web-App soll NIE eine URL eingeben müssen — die App
     *  kommt ja von genau diesem Server. */
    fun checkAuth() {
        _error.value = null
        vmScope.launch {
            // serverUrl pruefen (Web hat defaultServerUrl aus window.location).
            if (prefs.serverUrl.isBlank()) {
                if (getPlatform().defaultServerUrl.isNotBlank()) {
                    prefs.serverUrl = getPlatform().defaultServerUrl
                } else {
                    _state.value = AuthUiState.NeedsServerUrl
                    return@launch
                }
            }
            if (prefs.isLoggedIn) {
                // Token vorhanden → Profil + Avatar + Admin-Daten laden.
                try {
                    loadProfile()
                    _state.value = AuthUiState.Authenticated
                } catch (_: SessionExpiredException) {
                    endSession(keepSyncState = true)
                    _error.value = EXPIRED
                } catch (e: Exception) {
                    // Ein Ausfall des Servers meldet niemanden ab.
                    _state.value = AuthUiState.ServerDown(e.message ?: "Keine Antwort")
                }
                return@launch
            }
            // Kein gueltiges Token → setup-status pruefen.
            try {
                val status = authManager.getSetupStatus()
                if (status.adminExists) {
                    _state.value = AuthUiState.NeedsLogin(status.openRegistration)
                } else {
                    _state.value = AuthUiState.NeedsSetup(status.openRegistration)
                }
            } catch (e: Throwable) {
                // Server UNERREICHBAR: Auf Web mit defaultServerUrl pruefen, ob
                // die Origin der Seite stattdessen funktioniert (Selbstheilung).
                val fallback = getPlatform().defaultServerUrl
                if (fallback.isNotBlank() && fallback != prefs.serverUrl) {
                    try {
                        prefs.serverUrl = fallback
                        val status = authManager.getSetupStatus()
                        if (status.adminExists) {
                            _state.value = AuthUiState.NeedsLogin(status.openRegistration)
                        } else {
                            _state.value = AuthUiState.NeedsSetup(status.openRegistration)
                        }
                        return@launch
                    } catch (_: Throwable) {
                        // Auch die Origin geht nicht → normale Fehlerbehandlung.
                    }
                }
                _error.value = "Server nicht erreichbar: ${e.message}"
                _state.value = AuthUiState.NeedsServerUrl
            }
        }
    }

    /** Server-URL normalisieren: "localhost:8001" → "http://localhost:8001"
     *  (sonst interpretiert der Browser https — der Nutzer tippt das Schema
     *  erfahrungsgemäß nicht mit). */
    private fun normalizeUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed
        else "http://$trimmed"
    }

    /** Server-URL setzen (ohne checkAuth — fuer Login/Setup-Flow). */
    fun setServerUrl(url: String) {
        prefs.serverUrl = normalizeUrl(url)
    }

    /** Gespeicherte Server-URL verwerfen → URL-Eingabe erscheint wieder.
     *  (Logout laesst die URL sonst stehen — Server-Wechsel war so unmöglich.) */
    fun resetServerUrl() {
        prefs.serverUrl = ""
        _state.value = AuthUiState.NeedsServerUrl
    }

    /** Server-URL setzen + setup-status pruefen → NeedsSetup oder NeedsLogin. */
    fun connectToServer(url: String) {
        _error.value = null
        prefs.serverUrl = normalizeUrl(url)
        _state.value = AuthUiState.Loading
        vmScope.launch {
            try {
                val status = authManager.getSetupStatus()
                if (status.adminExists) {
                    _state.value = AuthUiState.NeedsLogin(status.openRegistration)
                } else {
                    _state.value = AuthUiState.NeedsSetup(status.openRegistration)
                }
            } catch (e: Throwable) {
                _error.value = "Server nicht erreichbar: ${e.message}"
                _state.value = AuthUiState.NeedsServerUrl
            }
        }
    }

    // --- Setup (erster Admin) ---

    fun setupAdmin(username: String, password: String, displayName: String) =
        signIn { authManager.setupAdmin(username, password, displayName) }

    // --- Login / Registrieren ---

    fun login(username: String, password: String) = signIn { authManager.login(username, password) }

    fun register(username: String, password: String) = signIn { authManager.register(username, password) }

    private fun signIn(attempt: suspend () -> AuthResult) {
        if (_busy.value) return
        _busy.value = true
        _error.value = null
        vmScope.launch {
            try {
                when (val r = attempt()) {
                    is AuthResult.Success -> {
                        // Nach der Anmeldung: Daten vom Server holen (nach dem Setup auch Legacy-Daten).
                        syncManager.sync()
                        try { loadProfile() } catch (_: Exception) { }
                        _state.value = AuthUiState.Authenticated
                    }
                    is AuthResult.Error -> _error.value = r.message
                }
            } finally {
                _busy.value = false
            }
        }
    }

    // --- Profil ---

    /** Lädt Profil + Avatar + (falls Admin) User-Liste/Settings.
     *  Wirft bei Fehler (z.B. Token ungültig). Aufrufer muss fangen. */
    private suspend fun loadProfile() {
        val p = authManager.getProfile()
        _profile.value = p
        // Avatar und Verwaltung sind Beiwerk: fehlen sie, geht es trotzdem weiter.
        runCatching { _avatarBytes.value = authManager.fetchAvatarBytes(p.userId) }
        if (p.isAdmin == true) runCatching {
            _adminUsers.value = authManager.adminListUsers()
            _settings.value = authManager.adminUpdateSettings(null)
        }
    }

    fun updateProfile(
        displayName: String? = null,
        password: String? = null,
        currentPassword: String? = null,
        onSuccess: () -> Unit = {}
    ) {
        _error.value = null
        vmScope.launch {
            try {
                _profile.value = authManager.updateProfile(displayName, password, currentPassword)
                onSuccess()
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }

    fun uploadAvatar(bytes: ByteArray, ext: String) {
        _error.value = null
        vmScope.launch {
            try {
                authManager.uploadAvatar(bytes, ext)
                _profile.value = authManager.getProfile()
                _avatarBytes.value = bytes // sofort anzeigen
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }

    /** M14n: Avatar-Bytes eines (anderen) Users laden — Admin-Benutzerliste.
     *  null, wenn der User kein Avatar hat (404) oder ein Fehler auftritt. */
    suspend fun fetchUserAvatar(userId: String): ByteArray? =
        authManager.fetchAvatarBytes(userId)

    // --- Logout ---

    fun logout() {
        val serverUrl = prefs.serverUrl
        val token = prefs.token
        vmScope.launch { authManager.revoke(serverUrl, token) }
        endSession(keepSyncState = false)
    }

    private fun endSession(keepSyncState: Boolean) {
        authManager.logout(keepSyncState)
        _profile.value = null
        _avatarBytes.value = null
        _adminUsers.value = emptyList()
        _apiKeys.value = null
        _newApiKey.value = null
        _settings.value = null
        // WICHTIG: State SYNCHRON auf Loading setzen, bevor checkAuth() its
        // Coroutine startet. Sonst ist _state noch Authenticated → AuthGate
        // ruft sofort onAuthenticated() auf → man landet wieder in der App.
        _state.value = AuthUiState.Loading
        checkAuth()
    }

    // --- Sync ---

    fun triggerSync() {
        vmScope.launch {
            try { syncManager.sync() }
            catch (e: Throwable) { println("SYNC[manual]: ${e::class.simpleName}: ${e.message}") }
        }
    }

    // --- API-Schlüssel ---

    /** null, solange noch nicht geladen. */
    private val _apiKeys = MutableStateFlow<List<ApiKey>?>(null)
    val apiKeys: StateFlow<List<ApiKey>?> = _apiKeys.asStateFlow()

    /** Der gerade angelegte Schlüssel; nur so lange bekannt, bis er weggeklickt wird. */
    private val _newApiKey = MutableStateFlow<ApiKey?>(null)
    val newApiKey: StateFlow<ApiKey?> = _newApiKey.asStateFlow()

    val serverAddress: String get() = authManager.serverAddress

    fun loadApiKeys() = apiKeyAction { }

    fun createApiKey(name: String, canWrite: Boolean) = apiKeyAction {
        _newApiKey.value = authManager.createApiKey(name, canWrite)
    }

    fun deleteApiKey(id: String) = apiKeyAction { authManager.deleteApiKey(id) }

    fun dismissNewApiKey() {
        _newApiKey.value = null
    }

    private fun apiKeyAction(action: suspend () -> Unit) {
        _error.value = null
        vmScope.launch {
            try {
                action()
                _apiKeys.value = authManager.apiKeys()
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }

    // --- Admin ---

    fun adminCreateUser(username: String, password: String, displayName: String, isAdmin: Boolean) {
        _error.value = null
        vmScope.launch {
            try {
                authManager.adminCreateUser(username, password, displayName, isAdmin)
                _adminUsers.value = authManager.adminListUsers()
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }

    fun adminDeleteUser(userId: String) {
        _error.value = null
        vmScope.launch {
            try {
                authManager.adminDeleteUser(userId)
                _adminUsers.value = authManager.adminListUsers()
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }

    fun adminToggleRegistration(open: Boolean) {
        _error.value = null
        vmScope.launch {
            try {
                _settings.value = authManager.adminUpdateSettings(open)
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }

    // --- Daten löschen ---

    /** Eigene Daten löschen (Passwort-bestätigt). Ruft onSuccess bei Erfolg. */
    fun wipeMyData(password: String, onSuccess: () -> Unit) {
        _error.value = null
        vmScope.launch {
            try {
                authManager.wipeMyData(password)
                onSuccess()
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }

    /** Alle Daten + alle User löschen (Admin, Passwort-bestätigt). */
    fun wipeAllData(password: String, onSuccess: () -> Unit) {
        _error.value = null
        vmScope.launch {
            try {
                authManager.wipeAllData(password)
                onSuccess()
            } catch (e: Throwable) {
                _error.value = e.message
            }
        }
    }
}
