/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles.ui

import android.app.KeyguardManager
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lunaris.lockstyles.GalleryStore
import org.lunaris.lockstyles.LockScreen
import org.lunaris.lockstyles.LockScreenArchive
import org.lunaris.lockstyles.R

@Stable
internal class LockScreenTransfer {
    var busy by mutableStateOf(false)
        internal set
    internal var failure by mutableStateOf<Operation?>(null)
    internal var save: (LockScreen) -> Unit = {}
    internal var import: () -> Unit = {}

    internal enum class Operation { SAVE, IMPORT }
}

@Composable
internal fun rememberLockScreenTransfer(enabled: Boolean, onImported: (LockScreen) -> Unit): LockScreenTransfer {
    val context = LocalContext.current
    val transfer = remember { LockScreenTransfer() }
    val archive by remember(context) { lazy { LockScreenArchive(context.applicationContext) } }
    val scope = rememberCoroutineScope()
    val imported by rememberUpdatedState(onImported)
    var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }
    fun canTransfer() = enabled && context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != true
    fun launchTransfer(operation: LockScreenTransfer.Operation, action: suspend () -> Unit) {
        if (transfer.busy) return
        transfer.busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LockScreenTransfer", "Could not ${operation.name.lowercase()} a lock screen", e)
                transfer.failure = operation
            } finally {
                transfer.busy = false
            }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || !canTransfer()) return@rememberLauncherForActivityResult
        launchTransfer(LockScreenTransfer.Operation.IMPORT) {
            val lockScreen = withContext(Dispatchers.IO) {
                val worker = coroutineContext
                archive.import(uri) { worker.ensureActive() }
            }
            imported(lockScreen)
            Toast.makeText(context, R.string.gallery_preset_imported, Toast.LENGTH_SHORT).show()
        }
    }
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(LockScreenArchive.MIME_TYPE)) { uri ->
        val id = pendingSave
        pendingSave = null
        if (uri == null) return@rememberLauncherForActivityResult
        val lockScreen = id?.let { target -> GalleryStore.get(context).lockScreens.firstOrNull { it.id == target } }
        if (lockScreen == null || !canTransfer()) {
            scope.launch(Dispatchers.IO) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
            }
            return@rememberLauncherForActivityResult
        }
        launchTransfer(LockScreenTransfer.Operation.SAVE) {
            try {
                withContext(Dispatchers.IO) {
                    val worker = coroutineContext
                    archive.exportTo(uri, lockScreen) { worker.ensureActive() }
                }
                Toast.makeText(context, R.string.gallery_preset_saved, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                }
                throw e
            }
        }
    }

    transfer.save = { lockScreen ->
        if (!transfer.busy && canTransfer()) {
            pendingSave = lockScreen.id
            runCatching { exporter.launch(archive.fileName(lockScreen)) }.onFailure {
                pendingSave = null
                transfer.failure = LockScreenTransfer.Operation.SAVE
            }
        }
    }
    transfer.import = {
        if (!transfer.busy && canTransfer()) {
            runCatching { importer.launch(arrayOf("*/*")) }.onFailure {
                transfer.failure = LockScreenTransfer.Operation.IMPORT
            }
        }
    }
    return transfer
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LockScreenTransferDialogs(transfer: LockScreenTransfer) {
    if (transfer.busy) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            shape = MaterialTheme.shapes.extraLarge,
            text = {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ExpressiveLoadingIndicator()
                    Text(stringResource(R.string.gallery_preset_transferring), style = MaterialTheme.typography.bodyLarge)
                }
            },
        )
    }
    transfer.failure?.let { operation ->
        val save = operation == LockScreenTransfer.Operation.SAVE
        AlertDialog(
            onDismissRequest = { transfer.failure = null },
            shape = MaterialTheme.shapes.extraLarge,
            title = {
                Text(stringResource(if (save) R.string.gallery_preset_save_error else R.string.gallery_preset_import_error),
                    style = MaterialTheme.typography.headlineSmall)
            },
            text = {
                Text(stringResource(if (save) R.string.gallery_preset_save_error_summary
                    else R.string.gallery_preset_import_error_summary), style = MaterialTheme.typography.bodyMedium)
            },
            confirmButton = {
                ExpressiveButton(stringResource(android.R.string.ok), onClick = { transfer.failure = null })
            },
        )
    }
}
