package com.earendil.todonotes.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.earendil.todonotes.data.sync.SyncPrefs
import dev.theoretischer.style.Symbols

/**
 * Alle Symbole der App: die neuen Linien-Symbole aus compose-style oder die früheren von Material,
 * umschaltbar in den Einstellungen (gilt nur auf diesem Gerät).
 */
object AppIcons {
    private val prefs = SyncPrefs()
    private var state by mutableStateOf(prefs.classicIcons)

    var classic: Boolean
        get() = state
        set(value) {
            state = value
            prefs.classicIcons = value
        }

    val AlarmClock: ImageVector get() = if (classic) Icons.Filled.Alarm else Symbols.AlarmClock
    val ArrowLeft: ImageVector get() = if (classic) Icons.AutoMirrored.Filled.ArrowBack else Symbols.ArrowLeft
    val ArrowRight: ImageVector get() = if (classic) Icons.AutoMirrored.Filled.ArrowForward else Symbols.ArrowRight
    val ArrowUp: ImageVector get() = if (classic) Icons.AutoMirrored.Filled.Send else Symbols.ArrowUp
    val Autorenew: ImageVector get() = if (classic) Icons.Filled.Autorenew else Symbols.RefreshCw
    val Bell: ImageVector get() = if (classic) Icons.Filled.Notifications else Symbols.Bell
    val BellFullscreen: ImageVector get() = if (classic) Icons.Filled.Notifications else Symbols.AlarmClock
    val BellOutline: ImageVector get() = if (classic) Icons.Outlined.Notifications else Symbols.Bell
    val Bold: ImageVector get() = if (classic) Icons.Filled.FormatBold else Symbols.Bold
    val BookOpen: ImageVector get() = if (classic) Icons.AutoMirrored.Filled.MenuBook else Symbols.BookOpen
    val Calendar: ImageVector get() = if (classic) Icons.Filled.Event else Symbols.Calendar
    val CalendarOutline: ImageVector get() = if (classic) Icons.Outlined.Event else Symbols.Calendar
    val ChartLine: ImageVector get() = if (classic) Icons.Filled.Timeline else Symbols.ChartLine
    val Check: ImageVector get() = if (classic) Icons.Filled.Check else Symbols.Check
    val CheckCircleOutline: ImageVector get() = if (classic) Icons.Outlined.CheckCircle else Symbols.CircleCheck
    val ChevronRight: ImageVector get() = if (classic) Icons.AutoMirrored.Filled.KeyboardArrowRight else Symbols.ChevronRight
    val Circle: ImageVector get() = if (classic) Icons.Outlined.Circle else Symbols.Circle
    val CircleCheck: ImageVector get() = if (classic) Icons.Filled.CheckCircle else Symbols.CircleCheck
    val Close: ImageVector get() = if (classic) Icons.Filled.Close else Symbols.Close
    val CloudOff: ImageVector get() = if (classic) Icons.Filled.CloudOff else Symbols.CloudOff
    val EditOutline: ImageVector get() = if (classic) Icons.Outlined.Edit else Symbols.SquarePen
    val FilePlus: ImageVector get() = if (classic) Icons.Filled.NoteAdd else Symbols.FilePlus
    val FileText: ImageVector get() = if (classic) Icons.Filled.TextSnippet else Symbols.FileText
    val Folder: ImageVector get() = if (classic) Icons.Filled.Folder else Symbols.Folder
    val FolderPlus: ImageVector get() = if (classic) Icons.Filled.CreateNewFolder else Symbols.FolderPlus
    val History: ImageVector get() = if (classic) Icons.Filled.History else Symbols.History
    val HistoryOutline: ImageVector get() = if (classic) Icons.Outlined.History else Symbols.History
    val Italic: ImageVector get() = if (classic) Icons.Filled.FormatItalic else Symbols.Italic
    val Link: ImageVector get() = if (classic) Icons.Filled.Link else Symbols.Link
    val List: ImageVector get() = if (classic) Icons.Filled.FormatListBulleted else Symbols.List
    val ListOrdered: ImageVector get() = if (classic) Icons.Filled.FormatListNumbered else Symbols.ListOrdered
    val Lock: ImageVector get() = if (classic) Icons.Filled.Lock else Symbols.Lock
    val LogOut: ImageVector get() = if (classic) Icons.Outlined.Logout else Symbols.LogOut
    val MessageSquare: ImageVector get() = if (classic) Icons.Filled.Chat else Symbols.MessageSquare
    val Minus: ImageVector get() = if (classic) Icons.Filled.Remove else Symbols.Minus
    val MinusOutline: ImageVector get() = if (classic) Icons.Outlined.Remove else Symbols.Minus
    val More: ImageVector get() = if (classic) Icons.Filled.MoreVert else Symbols.More
    val NotebookOutline: ImageVector get() = if (classic) Icons.Outlined.Notes else Symbols.NotebookText
    val NotebookText: ImageVector get() = if (classic) Icons.Filled.Notes else Symbols.NotebookText
    val PanelLeft: ImageVector get() = if (classic) Icons.AutoMirrored.Filled.MenuOpen else Symbols.PanelLeft
    val Plus: ImageVector get() = if (classic) Icons.Filled.Add else Symbols.Plus
    val Quote: ImageVector get() = if (classic) Icons.Filled.FormatQuote else Symbols.Quote
    val Refresh: ImageVector get() = if (classic) Icons.Outlined.Refresh else Symbols.RefreshCw
    val RefreshCw: ImageVector get() = if (classic) Icons.Filled.Sync else Symbols.RefreshCw
    val Repeat: ImageVector get() = if (classic) Icons.Filled.Repeat else Symbols.Repeat
    val RepeatOutline: ImageVector get() = if (classic) Icons.Outlined.Repeat else Symbols.Repeat
    val Save: ImageVector get() = if (classic) Icons.Filled.Save else Symbols.Save
    val Settings: ImageVector get() = if (classic) Icons.Filled.Settings else Symbols.Settings
    val ShieldCheck: ImageVector get() = if (classic) Icons.Filled.AdminPanelSettings else Symbols.ShieldCheck
    val SquarePen: ImageVector get() = if (classic) Icons.Filled.Edit else Symbols.SquarePen
    val Trash: ImageVector get() = if (classic) Icons.Filled.Delete else Symbols.Trash
    val Underline: ImageVector get() = if (classic) Icons.Filled.FormatUnderlined else Symbols.Underline
    val Upload: ImageVector get() = if (classic) Icons.Filled.Upload else Symbols.Upload
    val User: ImageVector get() = if (classic) Icons.Filled.Person else Symbols.User
}
