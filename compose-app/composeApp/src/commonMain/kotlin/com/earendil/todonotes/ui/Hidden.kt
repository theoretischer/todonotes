package com.earendil.todonotes.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update

/**
 * Blendet Einträge sofort aus, statt auf die Datenbank zu warten (auf dem Web
 * dauert das Sekunden, vor allem während eines Syncs).
 *
 * Der Schlüssel enthält den Änderungszeitpunkt: kommt derselbe Eintrag später
 * wieder (wieder geöffnet, erneut erledigt), ist er wieder sichtbar.
 */
class Hidden {
    private val keys = MutableStateFlow(emptySet<String>())

    fun hide(id: String, updatedAt: Long) {
        keys.update { it + "$id@$updatedAt" }
    }

    fun <T> filter(flow: Flow<List<T>>, id: (T) -> String, updatedAt: (T) -> Long): Flow<List<T>> =
        combine(flow, keys) { list, hidden ->
            if (hidden.isEmpty()) list else list.filterNot { "${id(it)}@${updatedAt(it)}" in hidden }
        }
}
