package dev.wboat.betterinputbox.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.window.WindowListPopup

private enum class Provider(val label: String, val address: String) {
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1"),
    OPENAI("OpenAI", "https://api.openai.com/v1"),
    QWEN("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
    CUSTOM("其他兼容服务", ""),
}

private fun providerFor(address: String?) = when (address) {
    null -> Provider.DEEPSEEK
    else -> Provider.entries.firstOrNull { it.address == address } ?: Provider.CUSTOM
}

@Composable
fun ModelSettings(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(ModelStore.saved(context)) }
    var provider by remember { mutableStateOf(providerFor(saved?.address)) }
    var address by remember { mutableStateOf(saved?.address ?: provider.address) }
    var model by remember { mutableStateOf(saved?.model.orEmpty()) }
    // Never restore secrets through a Bundle, or read decrypted keys into Compose state.
    var key by remember { mutableStateOf("") }
    var choosingProvider by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val sameAddress = remember(address, saved) {
        saved != null && runCatching { serviceAddress(address) }.getOrNull() == saved?.address
    }
    val canConnect = !busy && address.isNotBlank() && (sameAddress || key.isNotBlank())

    fun runOperation(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        feedback = null
        scope.launch {
            try {
                action()
            } catch (error: ModelError) {
                failed = true
                feedback = error.message
            } finally {
                saved = ModelStore.saved(context)
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        SmallTopAppBar(
            title = "模型服务",
            defaultWindowInsetsPadding = false,
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(MiuixIcons.Regular.Back, "返回", Modifier.size(26.dp))
                }
            },
        )
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            saved?.let { config ->
                Text(
                    if (config.enabled) "正在使用 ${config.model}（${config.address}）" else "已停用，密钥仍保存在本机。",
                    style = MiuixTheme.textStyles.body2,
                )
            }
            Box(Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "服务商",
                    enabled = !busy,
                    insideMargin = PaddingValues(vertical = 12.dp),
                    onClick = { choosingProvider = true },
                    endActions = {
                        Text(provider.label, Modifier.padding(end = 8.dp), style = MiuixTheme.textStyles.body1)
                        DropdownArrowEndAction(MiuixTheme.colorScheme.onSurfaceVariantActions)
                    },
                )
                WindowListPopup(
                    show = choosingProvider,
                    alignment = PopupPositionProvider.Align.End,
                    onDismissRequest = { choosingProvider = false },
                ) {
                    ListPopupColumn {
                        Provider.entries.forEach { item ->
                            DropdownImpl(
                                text = item.label,
                                optionSize = Provider.entries.size,
                                isSelected = item == provider,
                                index = item.ordinal,
                            ) {
                                choosingProvider = false
                                if (item != provider) {
                                    provider = item
                                    val previous = saved?.takeIf { providerFor(it.address) == item }
                                    address = previous?.address ?: item.address
                                    key = ""
                                    model = previous?.model.orEmpty()
                                    feedback = null
                                }
                            }
                        }
                    }
                }
            }
            TextField(
                value = address,
                onValueChange = {
                    if (it != address) key = ""
                    address = it
                    feedback = null
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                readOnly = provider != Provider.CUSTOM,
                label = "API 基础地址（HTTPS）",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
            )
            TextField(
                value = key,
                onValueChange = {
                    key = it
                    feedback = null
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && address.isNotBlank(),
                label = if (sameAddress) "API 密钥（留空沿用）" else "API 密钥",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
            )
            TextField(
                value = model,
                onValueChange = {
                    model = it
                    feedback = null
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                label = "模型 ID",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                singleLine = true,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "加载模型",
                    modifier = Modifier.weight(1f),
                    enabled = canConnect,
                    onClick = { runOperation { models = ModelApi.models(context, address, key) } },
                )
                TextButton(
                    text = "测试连接",
                    modifier = Modifier.weight(1f),
                    enabled = canConnect && model.isNotBlank(),
                    onClick = {
                        runOperation {
                            ModelApi.test(context, address, key, model)
                            feedback = "已收到模型的测试回复。"
                        }
                    },
                )
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            feedback?.let {
                Text(it, color = if (failed) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary)
            }
            Text(
                "密钥在本机加密保存。加载和测试会使用上方地址及密钥，测试会发送问候，可能计费。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                "启用后，速记只发送本机未识别的短词（每词 1 至 2 个汉字）。提问只发送本次问题。请避开敏感信息。",
                style = MiuixTheme.textStyles.body2,
            )
            if (saved != null && !sameAddress) {
                Text("保存将替换原服务和密钥。", style = MiuixTheme.textStyles.body2)
            }
            TextButton(
                text = "保存并启用",
                colors = ButtonDefaults.textButtonColorsPrimary(),
                enabled = canConnect && model.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val base = address
                    val token = key
                    val id = model
                    runOperation {
                        ModelApi.changeSettings { ModelStore.enable(context, base, token, id) }
                        key = ""
                        address = serviceAddress(base)
                        provider = providerFor(address)
                        model = id.trim()
                        feedback = "已保存并启用。"
                    }
                },
            )
            if (saved != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (saved?.enabled == true) {
                        TextButton(
                            text = "停用",
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                            onClick = { runOperation { ModelApi.changeSettings { ModelStore.disable(context) } } },
                        )
                    }
                    TextButton(
                        text = "删除设置和密钥",
                        enabled = !busy,
                        modifier = Modifier.weight(2f),
                        onClick = { confirmingDelete = true },
                        colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
                    )
                }
            }
        }
    }

    ModelPicker(models, onDismiss = { models = emptyList() }) {
        model = it
        models = emptyList()
    }
    WindowDialog(
        show = confirmingDelete,
        onDismissRequest = { confirmingDelete = false },
        title = "删除本机模型设置和密钥？",
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", modifier = Modifier.weight(1f), onClick = { confirmingDelete = false })
            TextButton(
                text = "删除",
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
                onClick = {
                    confirmingDelete = false
                    runOperation {
                        ModelApi.changeSettings { ModelStore.delete(context) }
                        key = ""
                        provider = Provider.DEEPSEEK
                        address = provider.address
                        model = ""
                        feedback = "已删除。"
                    }
                },
            )
        }
    }
}

@Composable
private fun ModelPicker(models: List<String>, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    WindowDialog(
        show = models.isNotEmpty(),
        onDismissRequest = onDismiss,
        title = "选择模型",
    ) {
        var query by remember { mutableStateOf("") }
        val filtered = remember(models, query) { models.filter { it.contains(query.trim(), ignoreCase = true) } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (models.size > 8) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "搜索模型",
                    singleLine = true,
                )
            }
            if (filtered.isEmpty() && models.isNotEmpty()) Text("没有匹配的模型")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).weight(1f, fill = false)) {
                items(filtered, key = { it }) { id ->
                    BasicComponent(title = id, onClick = { onSelect(id) })
                }
            }
            TextButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}
