package com.aif31.pocket

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import com.aif31.pocket.data.LedgerCommand
import com.aif31.pocket.data.LedgerResult
import com.aif31.pocket.data.Movement
import com.aif31.pocket.data.PocketLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Runs [command] and, when the ledger refuses it, shows why: a control that did nothing would look broken. */
internal suspend fun PocketLedger.executeReporting(command: LedgerCommand, snackbar: SnackbarHostState?) {
    val result = execute(command)
    if (result is LedgerResult.Rejected) snackbar?.showSnackbar(result.message)
}

/**
 * Deletes Movements and offers one Undo for all of them. Deleting another while Undo is still offered renews the offer
 * and adds to it, so a quick series of deletions never leaves one that can't be undone. It runs in [scope], which must
 * outlive the list, so switching tabs doesn't withdraw the offer. Call it from the main thread.
 */
internal class MovementDeletion(
    private val ledger: PocketLedger,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
    private val undoWindowMillis: Long,
) {
    private var undoable = emptyList<Movement>()
    private var offer: Job? = null
    private val deleting = mutableMapOf<String, Deferred<Boolean>>()

    /** Whether the Movement was deleted; a refusal is shown to the person. A second tap joins the deletion under way. */
    suspend fun delete(movementId: String): Boolean = deleting.getOrPut(movementId) {
        // Lazy, so it is registered before it can finish and remove itself.
        scope.async(start = CoroutineStart.LAZY) {
            try {
                deleteNow(movementId)
            } finally {
                deleting.remove(movementId)
            }
        }
    }.await()

    private suspend fun deleteNow(movementId: String): Boolean =
        when (val result = ledger.execute(LedgerCommand.DeleteMovement(movementId))) {
            is LedgerResult.Deleted -> {
                undoable = undoable + result.movement
                offerUndo()
                true
            }
            is LedgerResult.Rejected -> {
                // A second tap can also arrive once the deletion has finished; Undo already covers that Movement.
                val alreadyDeleted = undoable.any { it.id == movementId }
                if (!alreadyDeleted) scope.launch { snackbar.showSnackbar(result.message) }
                alreadyDeleted
            }
            LedgerResult.Success -> true
        }

    private fun offerUndo() {
        offer?.cancel()
        // The window is for reading this message, so it doesn't wait behind one already showing.
        snackbar.currentSnackbarData?.dismiss()
        val offered = undoable
        offer = scope.launch {
            val message = if (offered.size == 1) "Movimiento eliminado" else "${offered.size} movimientos eliminados"
            val action = withTimeoutOrNull(undoWindowMillis) {
                snackbar.showSnackbar(message, "Deshacer", duration = SnackbarDuration.Indefinite)
            }
            undoable = emptyList()
            if (action == SnackbarResult.ActionPerformed) {
                // A deletion made meanwhile cancels this offer, but must not stop a restoration already under way.
                withContext(NonCancellable) { restore(offered) }
            }
        }
    }

    private suspend fun restore(movements: List<Movement>) {
        val refusals = movements.mapNotNull { ledger.execute(LedgerCommand.RestoreMovement(it)) as? LedgerResult.Rejected }
        refusals.firstOrNull()?.let { refusal ->
            scope.launch { snackbar.showSnackbar("No se pudo deshacer: ${refusal.message}") }
        }
    }
}
