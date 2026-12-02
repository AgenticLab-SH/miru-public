package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun FadeSettings(config: SunriseConfig, onChange: (SunriseConfig) -> Unit) {
    var show by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { show = !show }, modifier = Modifier.fillMaxWidth()) {
        Text(if (show) "일출 조명 상세 설정 닫기" else "일출 조명 상세 설정")
    }
    if (!show) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("일출 밝기가 오르는 방식", style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup()) {
            for (shape in FadeShape.entries) FadeChoice(shape.label, config.fadeShape == shape) {
                onChange(config.copy(fadeShape = shape))
            }
        }
        Text("조명이 바뀌는 단계 ${config.fadeSteps}")
        Slider(value = config.fadeSteps.toFloat(), onValueChange = { onChange(config.copy(fadeSteps = it.roundToInt())) },
            valueRange = 20f..90f, steps = 6)
        Text("단계가 많을수록 밝기와 색이 더 작은 폭으로 바뀌어요.", style = MaterialTheme.typography.bodySmall)
        Text("조명이 꺼져 있을 때", style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup()) {
            for (mode in DarkBulbMode.entries) FadeChoice(mode.label, config.darkBulbMode == mode) {
                onChange(config.copy(darkBulbMode = mode))
            }
        }
        Text("조명이 이미 켜져 있을 때", style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup()) {
            for (mode in LitBulbMode.entries) FadeChoice(mode.label, config.litBulbMode == mode) {
                onChange(config.copy(litBulbMode = mode))
            }
        }
    }
}

@Composable
private fun FadeChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null)
        Spacer(Modifier.width(10.dp))
        Text(label)
    }
}
