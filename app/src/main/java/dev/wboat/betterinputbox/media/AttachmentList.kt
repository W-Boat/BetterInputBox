package dev.wboat.betterinputbox.media

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.miuixShape
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun AttachmentList(items: List<Attachment>) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        items.forEach { item -> key(item.key) { AttachmentRow(item) } }
    }
}

@Composable
private fun AttachmentRow(item: Attachment) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = remember(item.name) { displayName(item.name) }
    val mime = remember(item.mime) { normalizedMime(item.mime) ?: "application/octet-stream" }
    var file by remember { mutableStateOf<File?>(null) }
    var preview by remember { mutableStateOf(false) }
    var imageFailed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(context, item.key) {
        file = withContext(Dispatchers.IO) { storedFile(context.filesDir, item.key) }
        if (file == null) error = "找不到本地附件。"
    }
    val localFile = file
    val canPreview = mime.startsWith("image/") && !imageFailed && localFile != null

    fun launchExternal(share: Boolean) {
        preview = false
        scope.launch { error = openAttachment(context, item.key, name, mime, share) }
    }

    BasicComponent(
        modifier = Modifier.semantics {
            role = Role.Button
            if (localFile == null) {
                disabled()
            } else {
                onClick(label = if (canPreview) "预览图片" else "打开附件", action = null)
            }
        },
        enabled = localFile != null,
        insideMargin = PaddingValues(vertical = 8.dp),
        onClick = {
            if (canPreview) preview = true else launchExternal(share = false)
        },
        startAction = if (canPreview) {
            {
                AsyncImage(
                    model = localFile,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(56.dp).clip(miuixShape(12.dp)),
                    onError = { imageFailed = true },
                )
            }
        } else null,
        endActions = {
            TextButton(
                text = "分享",
                onClick = { launchExternal(share = true) },
                enabled = localFile != null,
            )
        },
    ) {
        Text(name, style = MiuixTheme.textStyles.headline1, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            text = Formatter.formatShortFileSize(context, item.size),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        val issue = error ?: if (imageFailed) "图片预览失败，可尝试用其他应用打开。" else null
        if (issue != null) {
            Text(issue, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
        }
    }

    if (canPreview) {
        WindowDialog(show = preview, onDismissRequest = { preview = false }) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = name,
                    modifier = Modifier.fillMaxWidth(),
                    style = MiuixTheme.textStyles.title4,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                AsyncImage(
                    model = localFile,
                    contentDescription = name,
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp),
                    contentScale = ContentScale.Fit,
                    onError = { imageFailed = true },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(text = "关闭", onClick = { preview = false }, modifier = Modifier.weight(1f))
                    TextButton(
                        text = "用其他应用打开",
                        onClick = { launchExternal(share = false) },
                        modifier = Modifier.weight(2f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }
}

private suspend fun openAttachment(
    context: Context,
    key: String,
    name: String,
    mime: String,
    share: Boolean,
): String? {
    return try {
        val uri = withContext(Dispatchers.IO) {
            val file = storedFile(context.filesDir, key) ?: return@withContext null
            FileProvider.getUriForFile(context, "${context.packageName}.files", file, name)
        } ?: return "找不到本地附件。"
        val request = if (share) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
            }
        } else {
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        }
        request.clipData = ClipData.newRawUri(name, uri)
        request.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val target = if (share) Intent.createChooser(request, "分享附件") else request
        if (context !is Activity) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(target)
        null
    } catch (error: CancellationException) {
        throw error
    } catch (_: ActivityNotFoundException) {
        if (share) "没有可接收分享的应用。" else "没有可以打开此附件的应用。"
    } catch (_: Exception) {
        if (share) "无法分享附件，请检查文件后重试。" else "无法打开附件，请检查文件后重试。"
    }
}
