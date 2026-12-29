package dev.alarmplus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import top.yukonga.miuix.kmp.window.WindowDialog
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

@Composable
internal fun RuleScreen(
    mode: LocationPolicy.Mode?,
    place: Place?,
    radius: String,
    permissionText: String,
    statusText: String,
    onMode: (LocationPolicy.Mode?) -> Unit,
    onRadius: (String) -> Unit,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
    onMap: () -> Unit,
    onCurrentPlace: () -> Unit,
    onSearch: () -> Unit,
    onCoordinates: () -> Unit,
    onPermission: () -> Unit,
    onTest: () -> Unit,
    dialog: RuleDialog?,
    dismiss: () -> Unit,
) {
    val theme = remember { ThemeController(ColorSchemeMode.System) }
    MiuixTheme(controller = theme) {
        if (dialog != null) RuleDialogContent(dialog, dismiss)
        Scaffold(
            topBar = {
                TopAppBar(
                    title = "位置限制",
                    navigationIcon = {
                        TextButton(text = "取消", onClick = onCancel)
                    },
                    actions = {
                        TextButton(text = "完成", onClick = onComplete, colors = ButtonDefaults.textButtonColorsPrimary())
                    },
                )
            },
        ) { insets ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "响铃前约 1 分钟检查位置。定位失败或靠近边界时照常响铃。",
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(bottom = 12.dp),
                )

                SmallTitle("响铃条件")
                PreferenceCard {
                    val options = listOf(
                        "不限制" to null,
                        "仅在范围内响铃" to LocationPolicy.Mode.INSIDE_ONLY,
                        "仅在范围外响铃" to LocationPolicy.Mode.OUTSIDE_ONLY,
                    )
                    options.forEachIndexed { index, (title, value) ->
                        RadioButtonPreference(
                            title = title,
                            selected = mode == value,
                            onClick = { onMode(value) },
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                        )
                        if (index != options.lastIndex) PreferenceDivider()
                    }
                }

                if (mode != null) {
                    SmallTitle("地点")
                    PreferenceCard {
                        BasicComponent(
                            title = place?.name ?: "尚未选择地点",
                            summary = if (place == null) "选择地图位置或搜索地址" else "已选地点",
                            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                        )
                        PreferenceDivider()
                        ArrowPreference("在小米地图上选择", onClick = onMap)
                        PreferenceDivider()
                        ArrowPreference("使用当前位置", onClick = onCurrentPlace)
                        PreferenceDivider()
                        ArrowPreference("搜索地址", onClick = onSearch)
                        PreferenceDivider()
                        ArrowPreference("输入经纬度", onClick = onCoordinates)
                    }

                    SmallTitle("范围半径")
                    PreferenceCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextField(
                                value = radius,
                                onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) onRadius(it) },
                                label = "半径（50 至 50,000 米）",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("100", "300", "500", "1000").forEach { meters ->
                                    TextButton(
                                        text = meters,
                                        onClick = { onRadius(meters) },
                                        modifier = Modifier.weight(1f),
                                        insideMargin = PaddingValues(horizontal = 2.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }

                    SmallTitle("定位与验证")
                    PreferenceCard {
                        ArrowPreference(
                            title = permissionText,
                            summary = "管理定位权限和系统定位开关",
                            onClick = onPermission,
                        )
                        PreferenceDivider()
                        ArrowPreference("测试当前位置", summary = "测试不会修改闹钟", onClick = onTest)
                        PreferenceDivider()
                        BasicComponent(
                            summary = statusText,
                            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }

                Text(
                    text = "返回时钟后，记得保存闹钟。跳过一次性闹钟会关闭其开关，重复闹钟保留后续提醒。",
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 16.dp, bottom = 20.dp),
                )
            }
        }
    }
}


@Composable
private fun PreferenceCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(vertical = 2.dp),
        content = { Column { content() } },
    )
}

@Composable
private fun PreferenceDivider() {
    Box(
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(MiuixTheme.colorScheme.dividerLine),
    )
}

internal class RuleDialog(
    val title: String,
    val message: String? = null,
    val action: String = "知道了",
    val label: String? = null,
    val initial: String = "",
    val choices: List<Place> = emptyList(),
    val select: (Place) -> Unit = {},
    val confirm: ((String) -> Boolean)? = null,
)

@Composable
private fun RuleDialogContent(dialog: RuleDialog, dismiss: () -> Unit) {
    var input by remember(dialog) { mutableStateOf(dialog.initial) }
    WindowDialog(
        show = true,
        title = dialog.title,
        summary = dialog.message,
        onDismissRequest = dismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            dialog.label?.let { label ->
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    label = label,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (dialog.choices.isNotEmpty()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    dialog.choices.forEach { place ->
                        BasicComponent(title = place.name, onClick = {
                            dialog.select(place)
                            dismiss()
                        })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (dialog.confirm != null || dialog.choices.isNotEmpty()) {
                    TextButton(text = "取消", modifier = Modifier.weight(1f), onClick = dismiss)
                }
                if (dialog.choices.isEmpty()) {
                    TextButton(
                        text = dialog.action,
                        modifier = Modifier.weight(1f),
                        enabled = dialog.label == null || input.isNotBlank(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = { if (dialog.confirm?.invoke(input) != false) dismiss() },
                    )
                }
            }
        }
    }
}
