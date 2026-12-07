package online.hcraft.hvlog.ui.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.hcraft.hvlog.core.contract.CompileProgress
import online.hcraft.hvlog.core.contract.ExportRecord
import online.hcraft.hvlog.ui.common.StudioHeader
import online.hcraft.hvlog.ui.common.StudioPill
import online.hcraft.hvlog.ui.common.VideoPreview
import online.hcraft.hvlog.ui.common.clipCountLabel
import online.hcraft.hvlog.ui.common.durationLabel
import online.hcraft.hvlog.ui.common.mediaItem
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber
import java.io.File

@Composable
fun ExportScreen(
    viewModel: ExportViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val cancelling by viewModel.cancelling.collectAsStateWithLifecycle()
    val exports by viewModel.exports.collectAsStateWithLifecycle()
    val finished = (progress as? CompileProgress.Completed)?.exportRecord
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var shareError by rememberSaveable { mutableStateOf(false) }
    val active = exports.firstOrNull { it.id == selectedId } ?: finished
    val context = LocalContext.current

    Column(modifier.fillMaxSize()) {
        StudioHeader(onBack, "Exportação")
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (val status = progress) {
                CompileProgress.Preparing -> item {
                    ExportProgressPanel("Preparando o vídeo", null)
                }
                is CompileProgress.Running -> item {
                    val percent = status.percent.coerceIn(0, 100)
                    ExportProgressPanel("Exportando · $percent%", percent / 100f)
                }
                is CompileProgress.Failed -> item {
                    Text(
                        "Não foi possível exportar o vídeo. Volte à montagem para tentar novamente.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                else -> Unit
            }

            if (progress == CompileProgress.Preparing || progress is CompileProgress.Running) {
                item {
                    TextButton(
                        onClick = viewModel::cancel,
                        enabled = !cancelling,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (cancelling) "Cancelando..." else "Cancelar") }
                }
            }

            if (active != null) {
                item(key = "export-preview") {
                    val path = active.mediaStoreUri?.takeIf { it.isNotBlank() } ?: active.outputPath
                    val preview = remember(path, active.id) { listOf(mediaItem(path, active.id)) }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        VideoPreview(preview)
                        val inGallery = active.mediaStoreUri != null || "/Movies/hvlog/" in active.outputPath
                        StudioPill(
                            if (inGallery) "Salvo na Galeria (Movies/hvlog)" else "Salvo no hvlog",
                            color = TimestampAmber,
                        )
                        Button(
                            onClick = { shareError = !shareExport(context, active) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Share, null, Modifier.padding(end = 8.dp))
                            Text("Compartilhar")
                        }
                        if (shareError) {
                            Text("Não foi possível compartilhar este vídeo.", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            item {
                Text("Exportações anteriores", style = MaterialTheme.typography.titleMedium)
            }
            val history = exports.filterNot { it.id == finished?.id }
            if (history.isEmpty()) {
                item { Text("Nenhuma exportação anterior.", color = StudioMuted) }
            }
            items(history, key = { "history-${it.id}" }) { export ->
                Surface(
                    onClick = {
                        shareError = false
                        selectedId = export.id
                    },
                    color = StudioPanel,
                    border = BorderStroke(1.dp, if (active?.id == export.id) TimestampAmber else StudioBorder),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(export.periodLabel, style = MaterialTheme.typography.titleMedium)
                            Text(clipCountLabel(export.clipCount), color = StudioMuted)
                        }
                        Text(durationLabel(export.totalDurationMs), style = CameraDigits)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportProgressPanel(label: String, progress: Float?) {
    Surface(color = StudioPanel, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, StudioBorder)) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun shareExport(context: Context, record: ExportRecord): Boolean = runCatching {
    val uri = record.mediaStoreUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
        ?: FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            File(record.outputPath),
        )
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("Vídeo hvlog", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Compartilhar vídeo"))
}.isSuccess
