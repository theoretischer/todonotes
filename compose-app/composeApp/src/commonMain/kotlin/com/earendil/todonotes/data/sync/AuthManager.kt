package com.earendil.todonotes.data.sync

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType

/**
 * Authentifizierung gegen das Backend (M1: Multi-User-Auth).
 *
 * Endpunkte:
 *  - POST /auth/register {username, password} → {user_id, token}
 *  - POST /auth/login {username, password} → {user_id, token}
 *  - POST /auth/migrate-legacy {username, password} → {user_id, token}
 *
 * Nach erfolgreichem Login/Register werden token + userId + username
 * in [SyncPrefs] gespeichert. Danach kann [SyncManager] syncen.
 *
 * Der HttpClient wird von außen reingereicht (shared mit SyncManager).
 */
class AuthManager(
    private val prefs: SyncPrefs,
    private val httpClient: HttpClient
) {

    /** Registriert einen neuen Account. Liefert userId + token.
     *  Wirft bei Fehler (z.B. Username vergeben). */
    suspend fun register(username: String, password: String): AuthResult {
        return try {
            val response = httpClient.post("${prefs.serverUrl}/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(RegisterRequest(username, password))
            }
            if (response.status.value !in 200..299) {
                return AuthResult.Error(extractErrorMessage(response))
            }
            val auth: AuthResponse = response.body()
            saveAuth(auth, username)
            AuthResult.Success(auth)
        } catch (e: Throwable) {
            AuthResult.Error(e.message ?: e::class.simpleName ?: "Unbekannter Fehler")
        }
    }

    /** Login mit bestehendem Account. Liefert userId + token.
     *  Wirft bei Fehler (z.B. falsches Passwort). */
    suspend fun login(username: String, password: String): AuthResult {
        return try {
            val response = httpClient.post("${prefs.serverUrl}/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(LoginRequest(username, password))
            }
            if (response.status.value !in 200..299) {
                return AuthResult.Error(extractErrorMessage(response))
            }
            val auth: AuthResponse = response.body()
            saveAuth(auth, username)
            AuthResult.Success(auth)
        } catch (e: Throwable) {
            AuthResult.Error(e.message ?: e::class.simpleName ?: "Unbekannter Fehler")
        }
    }

    /** Registriert + überträgt alle Legacy-Daten auf den neuen User.
     *  Für die Migration von Static-Secret zu Login-Auth. */
    suspend fun migrateLegacy(username: String, password: String): AuthResult {
        return try {
            val response = httpClient.post("${prefs.serverUrl}/auth/migrate-legacy") {
                contentType(ContentType.Application.Json)
                setBody(MigrateLegacyRequest(username, password))
            }
            if (response.status.value !in 200..299) {
                return AuthResult.Error(extractErrorMessage(response))
            }
            val auth: AuthResponse = response.body()
            saveAuth(auth, username)
            AuthResult.Success(auth)
        } catch (e: Throwable) {
            AuthResult.Error(e.message ?: e::class.simpleName ?: "Unbekannter Fehler")
        }
    }

    /** Extrahiert die Fehlermeldung aus einer HTTP-Response.
     *  FastAPI liefert {"detail": "..."} bei Fehlern. */
    private suspend fun extractErrorMessage(response: io.ktor.client.statement.HttpResponse): String {
        return try {
            val body: Map<String, String> = response.body()
            body["detail"] ?: "HTTP ${response.status.value}"
        } catch (e: Throwable) {
            "HTTP ${response.status.value}"
        }
    }

    /** Logout: token + userId + username löschen.
     *  [keepSyncState]: true bei erzwungener Abmeldung, damit noch nicht
     *  hochgeladene Änderungen beim erneuten Login erhalten bleiben. */
    fun logout(keepSyncState: Boolean = false) {
        prefs.logout(keepSyncState)
    }

    /** Token auf dem Server ungültig machen (bestmöglich, offline egal). */
    suspend fun revoke(serverUrl: String, token: String) {
        try {
            httpClient.post("$serverUrl/auth/logout") { bearerAuth(token) }
        } catch (e: Throwable) {
            println("AUTH[logout]: ${e::class.simpleName}: ${e.message}")
        }
    }

    // --- M7d-3: Setup + Profil + Admin ---


    /** Public: Setup-Status abrufen (admin_exists, open_registration). */
    suspend fun getSetupStatus(): SetupStatusResponse {
        return httpClient.get("${prefs.serverUrl}/auth/setup-status").body()
    }

    /** Ersten Admin erstellen + Legacy-Daten migrieren.
     *  Nur möglich wenn noch kein Admin existiert. */
    suspend fun setupAdmin(username: String, password: String, displayName: String): AuthResult {
        return try {
            val response = httpClient.post("${prefs.serverUrl}/auth/setup") {
                contentType(ContentType.Application.Json)
                setBody(SetupRequest(username, password, displayName))
            }
            if (response.status.value !in 200..299) {
                return AuthResult.Error(extractErrorMessage(response))
            }
            val auth: AuthResponse = response.body()
            saveAuth(auth, username)
            AuthResult.Success(auth)
        } catch (e: Throwable) {
            AuthResult.Error(e.message ?: e::class.simpleName ?: "Unbekannter Fehler")
        }
    }

    /** Eigenes Profil abrufen. */
    /** Wirft [SessionExpiredException], wenn der Server die Anmeldung ablehnt, sonst bei
     *  Störungen (Server aus, 502 vom Proxy, …) eine andere Exception. */
    suspend fun getProfile(): UserProfileResponse {
        val response = httpClient.get("${prefs.serverUrl}/auth/me") {
            bearerAuth(prefs.token)
        }
        if (response.status.value == 401) throw SessionExpiredException()
        check(response.status.value in 200..299) { "HTTP ${response.status.value}" }
        return response.body()
    }

    /** Eigenes Profil bearbeiten (display_name und/oder passwort). */
    suspend fun updateProfile(
        displayName: String? = null,
        password: String? = null,
        currentPassword: String? = null
    ): UserProfileResponse {
        val response = httpClient.patch("${prefs.serverUrl}/auth/me") {
            bearerAuth(prefs.token)
            contentType(ContentType.Application.Json)
            setBody(UpdateProfileRequest(displayName, password, currentPassword))
        }
        if (response.status.value !in 200..299) throw RuntimeException(extractErrorMessage(response))
        return response.body()
    }

    /** Profilbild hochladen (Bytes als Base64-JSON). */
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    suspend fun uploadAvatar(bytes: ByteArray, ext: String): String {
        val base64 = kotlin.io.encoding.Base64.encode(bytes)
        val response = httpClient.post("${prefs.serverUrl}/auth/me/avatar") {
            bearerAuth(prefs.token)
            contentType(ContentType.Application.Json)
            setBody(AvatarUploadRequest(base64, ext))
        }
        if (response.status.value !in 200..299) throw RuntimeException(extractErrorMessage(response))
        return response.body<AvatarUploadResponse>().filename
    }

    val serverAddress: String get() = prefs.serverUrl

    /** Avatar-URL für einen User (relativ zur serverUrl). */
    fun avatarUrl(userId: String): String {
        return "${prefs.serverUrl}/avatars/$userId"
    }

    /** Avatar-Bytes für einen User abrufen. null bei 404/Fehler. */
    suspend fun fetchAvatarBytes(userId: String): ByteArray? {
        return try {
            val response = httpClient.get("${prefs.serverUrl}/avatars/$userId")
            if (response.status.value !in 200..299) return null
            response.body<ByteArray>()
        } catch (e: Throwable) {
            null
        }
    }

    // --- Admin ---

    /** Alle User auflisten (Admin only). */
    suspend fun adminListUsers(): List<AdminUserResponse> {
        return httpClient.get("${prefs.serverUrl}/admin/users") {
            bearerAuth(prefs.token)
        }.body()
    }

    /** User anlegen (Admin only). */
    suspend fun adminCreateUser(
        username: String, password: String, displayName: String, isAdmin: Boolean
    ): AdminUserResponse {
        return httpClient.post("${prefs.serverUrl}/admin/users") {
            bearerAuth(prefs.token)
            contentType(ContentType.Application.Json)
            setBody(AdminCreateUserRequest(username, password, displayName, isAdmin))
        }.body()
    }

    /** User löschen (Admin only, nicht sich selbst). */
    suspend fun adminDeleteUser(userId: String) {
        httpClient.delete("${prefs.serverUrl}/admin/users/$userId") {
            bearerAuth(prefs.token)
        }
    }

    /** open_registration setzen (Admin only). */
    suspend fun adminUpdateSettings(openRegistration: Boolean?): SettingsResponse {
        return httpClient.patch("${prefs.serverUrl}/admin/settings") {
            bearerAuth(prefs.token)
            contentType(ContentType.Application.Json)
            setBody(UpdateSettingsRequest(openRegistration))
        }.body()
    }

    /** Eigene Daten löschen (Account bleibt, Inhalt weg).
     *  Wirft bei falschem Passwort. */
    suspend fun wipeMyData(password: String) {
        val resp = httpClient.delete("${prefs.serverUrl}/me/data") {
            bearerAuth(prefs.token)
            contentType(ContentType.Application.Json)
            setBody(PasswordConfirmRequest(password))
        }
        if (!resp.status.value.toString().startsWith("2")) {
            throw RuntimeException(extractErrorMessage(resp))
        }
    }

    /** Alle Daten + alle User löschen (Factory-Reset, Admin only).
     *  Wirft bei falschem Passwort oder fehlenden Admin-Rechten. */
    suspend fun wipeAllData(password: String) {
        val resp = httpClient.delete("${prefs.serverUrl}/admin/wipe-all") {
            bearerAuth(prefs.token)
            contentType(ContentType.Application.Json)
            setBody(PasswordConfirmRequest(password))
        }
        if (!resp.status.value.toString().startsWith("2")) {
            throw RuntimeException(extractErrorMessage(resp))
        }
    }

    // --- API-Schlüssel ---

    suspend fun apiKeys(): List<ApiKey> {
        val resp = httpClient.get("${prefs.serverUrl}/auth/api-keys") { bearerAuth(prefs.token) }
        // 404: der Server ist älter als die App.
        check(resp.status.value != 404) { "Dafür muss zuerst der Server aktualisiert werden." }
        if (resp.status.value !in 200..299) throw RuntimeException(extractErrorMessage(resp))
        return resp.body()
    }

    suspend fun createApiKey(name: String, canWrite: Boolean): ApiKey {
        val resp = httpClient.post("${prefs.serverUrl}/auth/api-keys") {
            bearerAuth(prefs.token)
            contentType(ContentType.Application.Json)
            setBody(ApiKeyRequest(name, canWrite))
        }
        if (resp.status.value !in 200..299) throw RuntimeException(extractErrorMessage(resp))
        return resp.body()
    }

    suspend fun deleteApiKey(id: String) {
        val resp = httpClient.delete("${prefs.serverUrl}/auth/api-keys/$id") { bearerAuth(prefs.token) }
        if (resp.status.value !in 200..299) throw RuntimeException(extractErrorMessage(resp))
    }

    private fun saveAuth(auth: AuthResponse, username: String) {
        prefs.token = auth.token
        prefs.userId = auth.userId
        prefs.username = username
        // Anderer Benutzer → Sync-Stand verwerfen. Derselbe nach erzwungener
        // Abmeldung behält ihn, sonst würde sein Upload als veraltet gelten.
        if (prefs.lastUserId != auth.userId) prefs.lastSyncedAt = 0L
        prefs.lastUserId = auth.userId
    }
}

/** Ergebnis einer Auth-Operation. */
sealed class AuthResult {
    data class Success(val auth: AuthResponse) : AuthResult()
    data class Error(val message: String) : AuthResult()
}

/** Der Server kennt das Token nicht (mehr). */
class SessionExpiredException : Exception()
