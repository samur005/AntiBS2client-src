package net.antibs.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.antibs.client.data.SelectionGlowStyle

/** «Выделение сервера» — style (Бегущий блик / Пульсация / Без анимации / Классическая рамка), speed, colour. */
@Composable
internal fun SelectionGlowPage(vm: AppViewModel, onBack: () -> Unit) {
    val st by vm.state.collectAsState()
    val p = st.adv.selectionGlow
    fun set(f: (SelectionGlowStyle) -> SelectionGlowStyle) {
        vm.setAdv { it.copy(selectionGlow = f(it.selectionGlow)) }
    }
    val accent = Accent.current
    SettingsScaffold("Выделение сервера", onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            HintText("Светящаяся линия в цвет акцента вдоль левого и нижнего края выбранного сервера. Такая же линия, только спокойнее, — на карточке подписки. «Классическая рамка» возвращает прежнюю рамку вокруг всей строки.")
            SettingsCard("Просмотр") {
                SelectionGlowPreview(p)
            }
            SettingsCard("Стиль") {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SelectionGlowStyle.styleOptions.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (id, label) ->
                                val on = SelectionGlowStyle.normalizeStyle(p.style) == id
                                FilterChip(selected = on, onClick = { set { it.copy(style = id) } }, label = { Text(label, maxLines = 1, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                HintText("«Бегущий блик» — яркий блик бежит по линии сверху вниз и вдоль низа (по умолчанию). «Пульсация» — мягкое дыхание свечения. «Без анимации» — статичная линия. Анимация не проигрывается, если в системе включено «Убрать анимацию» или приложение в фоне.")
            }
            val animated = SelectionGlowLogic.isAnimatedStyle(p)
            SettingsCard("Скорость") {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionGlowStyle.speedOptions.forEach { (id, label) ->
                            val on = SelectionGlowStyle.normalizeSpeed(p.speed) == id
                            FilterChip(selected = on, enabled = animated, onClick = { set { it.copy(speed = id) } }, label = { Text(label, maxLines = 1) }, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            SettingsCard("Цвет") {
                SwatchRow(
                    selected = SelectionGlowStyle.normalizeColor(p.color).let { if (it == "accent") "auto" else it },
                    extras = listOf(SelectionGlowStyle.COLOR_AUTO to accent),
                    onPick = { v -> set { it.copy(color = v) } },
                )
                Text(
                    SelectionGlowLogic.colorLabel(p.color),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                )
            }
        }
    }
}

/** Preview: two server rows (second selected) — used by the settings page and screenshot tests. */
@Composable
internal fun SelectionGlowPreview(p: SelectionGlowStyle) {
    val ok = Color(0xFF22C55E)
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalSelectionGlow provides p) {
            ServerRow(flag = "🇩🇪", title = "Франкфурт", subtitle = "", badge = "VLESS Reality", ping = "41 мс", pingColor = ok, selected = false, compact = false, onClick = {})
            ServerRow(flag = "🇫🇮", title = "Финляндия", subtitle = "", badge = "VLESS Reality", ping = "92 мс", pingColor = ok, selected = true, compact = false, onClick = {})
        }
    }
}
