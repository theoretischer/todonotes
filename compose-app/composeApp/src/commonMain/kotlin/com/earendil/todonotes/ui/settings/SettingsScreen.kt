package com.earendil.todonotes.ui.settings

import com.earendil.todonotes.ui.components.AppIcons
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.earendil.todonotes.data.repo.formatDateGerman
import com.earendil.todonotes.data.sync.AdminUserResponse
import com.earendil.todonotes.data.sync.ApiKey
import com.earendil.todonotes.data.sync.UserProfileResponse
import com.earendil.todonotes.rememberImagePicker
import com.earendil.todonotes.ui.AuthViewModel
import com.earendil.todonotes.ui.BackHandler
import com.earendil.todonotes.ui.components.AvatarImage
import com.earendil.todonotes.ui.components.rememberImageBitmap
import dev.theoretischer.style.ActionDialog
import dev.theoretischer.style.CardDivider
import dev.theoretischer.style.CardRow
import dev.theoretischer.style.ConfirmDialog
import dev.theoretischer.style.IconTap
import dev.theoretischer.style.LinkRow
import dev.theoretischer.style.PageHeader
import dev.theoretischer.style.PillButton
import dev.theoretischer.style.SectionTitle
import dev.theoretischer.style.SoftCard
import dev.theoretischer.style.SoftField
import dev.theoretischer.style.SoftSwitch
import dev.theoretischer.style.SwitchRow

/** Die Unterseiten der Einstellungen. */
private enum class SettingsPage(val title: String) {
    PROFILE("Profil"),
    USERS("Benutzer"),
    DATA("Daten löschen"),
    API("API-Zugang")
}

/** Einstellungen als Overlay, aufgebaut wie in hermes-assistant: Übersicht aus Karten, dahinter Unterseiten. */
@Composable
fun SettingsScreen(
    vm: AuthViewModel,
    onBack: () -> Unit,
    onLogout: () -> Unit,
    onWipeComplete: () -> Unit = {},
    onClearLinkCache: () -> Unit = {},
    /** M15: Darstellung system/hell/dunkel — client-lokal (SyncPrefs). */
    themePref: String = "system",
    onThemePrefChange: (String) -> Unit = {}
) {
    val profile by vm.profile.collectAsState()
    val error by vm.error.collectAsState()
    var page by remember { mutableStateOf<SettingsPage?>(null) }
    val back = { if (page == null) onBack() else page = null }
    BackHandler(enabled = page != null) { page = null }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        AnimatedContent(
            page,
            transitionSpec = {
                val side = if (targetState != null) 1 else -1
                (slideInHorizontally(tween(260)) { side * it / 4 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(260)) { -side * it / 4 } + fadeOut(tween(120)))
            },
        ) { shown ->
            Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 800.dp).fillMaxSize()
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                ) {
                    PageHeader(shown?.title ?: "Einstellungen", AppIcons.ArrowLeft, "Zurück", back)
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(start = 14.dp, end = 14.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        error?.let { ErrorCard(it) }
                        when (shown) {
                            null -> Overview(vm, profile, themePref, onThemePrefChange, onClearLinkCache, onLogout) { page = it }
                            SettingsPage.PROFILE -> profile?.let { ProfilePage(vm, it) }
                            SettingsPage.USERS -> UsersPage(vm, profile?.userId.orEmpty())
                            SettingsPage.DATA -> DataPage(vm, profile?.isAdmin == true, onWipeComplete)
                            SettingsPage.API -> ApiPage(vm)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Overview(
    vm: AuthViewModel,
    profile: UserProfileResponse?,
    themePref: String,
    onThemePrefChange: (String) -> Unit,
    onClearLinkCache: () -> Unit,
    onLogout: () -> Unit,
    onOpen: (SettingsPage) -> Unit
) {
    val avatarBytes by vm.avatarBytes.collectAsState()
    var cacheCleared by remember { mutableStateOf(false) }

    profile?.let { p ->
        val name = p.displayName.ifBlank { p.username }
        val bitmap = rememberImageBitmap(avatarBytes)
        SoftCard {
            CardRow(
                name,
                "@${p.username}" + if (p.isAdmin) " · Admin" else "",
                leading = { AvatarImage(bitmap = bitmap, displayName = name, sizeDp = 44) },
                onClick = { onOpen(SettingsPage.PROFILE) }
            ) { Chevron() }
        }
    }
    if (profile?.isAdmin == true) SoftCard {
        LinkRow("Benutzer", "Konten und Registrierung", AppIcons.ShieldCheck) { onOpen(SettingsPage.USERS) }
    }

    SoftCard {
        LinkRow("API-Zugang", "Für Assistenten und eigene Programme", AppIcons.Link) { onOpen(SettingsPage.API) }
    }

    SectionTitle("Darstellung", Modifier.padding(top = 8.dp))
    SoftCard {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "System", "light" to "Hell", "dark" to "Dunkel").forEach { (value, label) ->
                PillButton(label, accent = themePref == value, Modifier.weight(1f)) { onThemePrefChange(value) }
            }
        }
        CardDivider()
        SwitchRow("Alte Symbole", "Die früheren Symbole statt der neuen", checked = AppIcons.classic) { AppIcons.classic = it }
    }
    Footnote("Gilt nur auf diesem Gerät.")

    SectionTitle("Daten", Modifier.padding(top = 8.dp))
    SoftCard {
        CardRow(
            "Synchronisieren", "Änderungen jetzt abgleichen",
            leading = { Icon(AppIcons.RefreshCw, null) },
            onClick = { vm.triggerSync() }
        )
        CardDivider()
        CardRow(
            "Link-Vorschauen leeren",
            if (cacheCleared) "Geleert, wird neu geholt" else "Titel und Bilder verwerfen und neu holen",
            leading = { Icon(AppIcons.Link, null) },
            onClick = { onClearLinkCache(); cacheCleared = true }
        )
        CardDivider()
        LinkRow("Daten löschen", "Unwiderruflich", AppIcons.Trash) { onOpen(SettingsPage.DATA) }
    }

    SoftCard {
        CardRow("Abmelden", leading = { Icon(AppIcons.LogOut, null) }, onClick = onLogout)
    }
}

@Composable
private fun ColumnScope.ProfilePage(vm: AuthViewModel, profile: UserProfileResponse) {
    var displayName by remember(profile.userId) { mutableStateOf(profile.displayName) }
    var newPassword by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    val avatarBytes by vm.avatarBytes.collectAsState()
    val bitmap = rememberImageBitmap(avatarBytes)
    val pickImage = rememberImagePicker { bytes ->
        if (bytes != null) {
            val ext = if (bytes.isNotEmpty() && bytes[0] == 0x89.toByte()) "png" else "jpg"
            vm.uploadAvatar(bytes, ext)
        }
    }

    SoftCard {
        CardRow(
            "Profilbild ändern",
            leading = { AvatarImage(bitmap = bitmap, displayName = profile.displayName.ifBlank { profile.username }, sizeDp = 56) },
            onClick = { pickImage() }
        ) { Icon(AppIcons.Upload, null) }
    }
    SoftCard {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            SoftField(displayName, { displayName = it }, "", label = "Anzeigename")
            PasswordField(newPassword, { newPassword = it }, "Neues Passwort (optional, mind. 10 Zeichen)")
            val changing = newPassword.isNotBlank()
            if (changing) {
                PasswordField(currentPassword, { currentPassword = it }, "Bisheriges Passwort")
                Text(
                    "Alle anderen Geräte werden dabei abgemeldet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            PillButton(
                "Speichern", accent = true, Modifier.fillMaxWidth(),
                enabled = displayName.isNotBlank() &&
                    (!changing || (newPassword.length >= 10 && currentPassword.isNotBlank()))
            ) {
                vm.updateProfile(
                    displayName.trim().ifBlank { null },
                    newPassword.takeIf { changing },
                    currentPassword.takeIf { changing }
                ) {
                    newPassword = ""
                    currentPassword = ""
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.UsersPage(vm: AuthViewModel, currentUserId: String) {
    val users by vm.adminUsers.collectAsState()
    val settings by vm.settings.collectAsState()
    var creating by remember { mutableStateOf(false) }

    SoftCard {
        SwitchRow(
            "Registrierung erlauben", "Neue Benutzer können sich selbst anmelden",
            checked = settings?.openRegistration ?: false
        ) { vm.adminToggleRegistration(it) }
    }
    SectionTitle("Benutzer", Modifier.padding(top = 8.dp), count = users.size)
    SoftCard {
        if (users.isEmpty()) CardRow("Lade Benutzer…")
        users.forEachIndexed { index, user ->
            if (index > 0) CardDivider()
            UserRow(vm, user, isSelf = user.userId == currentUserId)
        }
    }
    PillButton("Neuer Benutzer", accent = true, Modifier.fillMaxWidth()) { creating = true }

    if (creating) CreateUserDialog({ creating = false }) { username, password, displayName, isAdmin ->
        vm.adminCreateUser(username, password, displayName, isAdmin)
    }
}

@Composable
private fun UserRow(vm: AuthViewModel, user: AdminUserResponse, isSelf: Boolean) {
    var deleting by remember { mutableStateOf(false) }
    // M14n: Profilbild des Users laden (vorher: immer nur die Initiale).
    var avatarBytes by remember(user.userId) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(user.userId) { avatarBytes = vm.fetchUserAvatar(user.userId) }
    val bitmap = rememberImageBitmap(avatarBytes)
    val name = user.displayName.ifBlank { user.username }

    CardRow(
        name,
        "@${user.username}" + (if (user.isAdmin) " · Admin" else "") + (if (isSelf) " · du" else ""),
        leading = { AvatarImage(bitmap = bitmap, displayName = name, sizeDp = 40) }
    ) {
        if (!isSelf) IconTap(AppIcons.Trash, "Löschen", tint = MaterialTheme.colorScheme.error, size = 44.dp) { deleting = true }
    }

    if (deleting) ConfirmDialog(
        "Benutzer löschen?",
        "Soll @${user.username} wirklich gelöscht werden? Alle Daten dieses Benutzers werden entfernt.",
        "Löschen",
        onClose = { deleting = false }
    ) { vm.adminDeleteUser(user.userId) }
}

@Composable
private fun CreateUserDialog(onClose: () -> Unit, onCreate: (String, String, String, Boolean) -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var isAdmin by remember { mutableStateOf(false) }

    ActionDialog(
        "Neuer Benutzer", "Erstellen", onClose,
        onYes = { onCreate(username, password, displayName, isAdmin) },
        enabled = username.isNotBlank() && password.length >= 10
    ) {
        SoftField(username, { username = it }, "", label = "Benutzername")
        SoftField(displayName, { displayName = it }, "", label = "Anzeigename (optional)")
        PasswordField(password, { password = it }, "Passwort (mindestens 10 Zeichen)")
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Admin-Rechte", Modifier.weight(1f))
            SoftSwitch(isAdmin) { isAdmin = it }
        }
    }
}

@Composable
private fun ColumnScope.ApiPage(vm: AuthViewModel) {
    val keys by vm.apiKeys.collectAsState()
    val created by vm.newApiKey.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ApiKey?>(null) }
    LaunchedEffect(Unit) { vm.loadApiKeys() }

    Footnote(
        "Mit einem Schlüssel kann ein Programm deine Aufgaben, Gewohnheiten, Zufriedenheit und Notizen " +
            "lesen und bearbeiten. Löschen, Konto und Verwaltung bleiben gesperrt."
    )
    keys?.let { list ->
        SoftCard {
            if (list.isEmpty()) CardRow("Noch keine Schlüssel")
            list.forEachIndexed { index, key ->
                if (index > 0) CardDivider()
                CardRow(
                    key.name,
                    (if (key.canWrite) "Lesen und schreiben" else "Nur lesen") + " · " +
                        (key.lastUsedAt?.let { "zuletzt benutzt am ${formatDateGerman(it)}" } ?: "noch nie benutzt")
                ) {
                    IconTap(AppIcons.Trash, "Widerrufen", tint = MaterialTheme.colorScheme.error, size = 44.dp) { deleting = key }
                }
            }
        }
        PillButton("Neuer Schlüssel", accent = true, Modifier.fillMaxWidth()) { creating = true }
    }
    Footnote("Adresse: ${vm.serverAddress}/api/v1\nEin Passwortwechsel widerruft alle Schlüssel.")

    if (creating) {
        var name by remember { mutableStateOf("") }
        var canWrite by remember { mutableStateOf(true) }
        ActionDialog(
            "Neuer Schlüssel", "Erstellen", { creating = false },
            onYes = { vm.createApiKey(name.trim(), canWrite) },
            enabled = name.isNotBlank()
        ) {
            SoftField(name, { name = it }, "", label = "Name, z. B. Hermes")
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Darf ändern", Modifier.weight(1f))
                SoftSwitch(canWrite) { canWrite = it }
            }
        }
    }
    created?.key?.let { secret ->
        val clipboard = LocalClipboardManager.current
        ActionDialog(
            "Dein Schlüssel", "Kopieren", { vm.dismissNewApiKey() },
            onYes = { clipboard.setText(AnnotatedString(secret)) },
            no = "Schließen",
            onNo = {}
        ) {
            Text(
                "Er wird nur dieses eine Mal angezeigt. Behandle ihn wie ein Passwort.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SelectionContainer { Text(secret, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    deleting?.let { key ->
        ConfirmDialog(
            "Schlüssel widerrufen?",
            "„${key.name}“ kommt danach nicht mehr an deine Daten.",
            "Widerrufen",
            onClose = { deleting = null }
        ) { vm.deleteApiKey(key.id) }
    }
}

@Composable
private fun ColumnScope.DataPage(vm: AuthViewModel, isAdmin: Boolean, onWipeComplete: () -> Unit) {
    var mine by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }

    PillButton("Meine Daten löschen", accent = false, Modifier.fillMaxWidth(), danger = true) { mine = true }
    if (isAdmin) PillButton("Alle Daten löschen (Admin)", accent = false, Modifier.fillMaxWidth(), danger = true) { all = true }

    if (mine) PasswordConfirmDialog(
        "Meine Daten löschen?",
        "Alle deine Aufgaben, Gewohnheiten, Notizen und Chats werden unwiderruflich gelöscht. Dein Konto bleibt bestehen.",
        { mine = false }
    ) { vm.wipeMyData(it) { onWipeComplete() } }
    if (all) PasswordConfirmDialog(
        "Alle Daten löschen?",
        "WARNUNG: Alle Daten ALLER Benutzer sowie alle Konten werden unwiderruflich gelöscht. Danach muss ein neuer Admin eingerichtet werden.",
        { all = false }
    ) { vm.wipeAllData(it) { onWipeComplete() } }
}

@Composable
private fun PasswordConfirmDialog(title: String, message: String, onClose: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    ActionDialog(title, "Löschen", onClose, onYes = { onConfirm(password) }, enabled = password.isNotBlank(), danger = true) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PasswordField(password, { password = it }, "Passwort zur Bestätigung")
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String) {
    var visible by remember { mutableStateOf(false) }
    SoftField(
        value, onChange, "", label = label,
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        transformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = { TextButton(onClick = { visible = !visible }) { Text(if (visible) "Verbergen" else "Zeigen") } }
    )
}

@Composable
private fun Chevron() = Icon(AppIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ErrorCard(text: String) = SoftCard {
    Text(text, Modifier.padding(18.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Footnote(text: String) = Text(
    text,
    Modifier.padding(horizontal = 8.dp),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)
