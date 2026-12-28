package com.ymusicfree.ui.components

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Нижний отступ для прокручиваемого содержимого вкладок: контент уходит
 * под стеклянную панель мини-плеера и навигации, чтобы размытие было видно,
 * а последние элементы списка можно было докрутить выше панели.
 */
val LocalBottomBarInset = staticCompositionLocalOf { 0.dp }

/** Нижний отступ для списков: базовый зазор + высота плавающих панелей плеера. */
@Composable
fun bottomInsetPadding(extra: Dp = 24.dp): PaddingValues =
    PaddingValues(bottom = extra + LocalBottomBarInset.current)

/** Состояние захваченного фона для эффекта размытия под стеклом. */
class GlassBackdropState internal constructor(val layer: GraphicsLayer) {
    /** Включён ли захват кадров (Liquid glass активен и плеер не на весь экран). */
    var enabled by mutableStateOf(false)
    /** Позиция слоя в координатах корня окна (для точного совмещения). */
    internal var originInRoot by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberGlassBackdropState(): GlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdropState(layer) }
}

/** Текущее состояние захваченного фона (задаётся в MainActivity). */
val LocalGlassBackdropState = staticCompositionLocalOf<GlassBackdropState?> { null }

/**
 * Рисует [content] и одновременно записывает его в графический слой,
 * который затем используется стеклянными панелями для размытия фона.
 */
@Composable
fun GlassBackdropSource(
    state: GlassBackdropState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .onGloballyPositioned { state.originInRoot = it.positionInRoot() }
            .drawWithContent {
                if (state.enabled) {
                    state.layer.record {
                        this@drawWithContent.drawContent()
                    }
                    drawLayer(state.layer)
                } else {
                    drawContent()
                }
            },
    ) {
        content()
    }
}

/**
 * Размытая копия захваченного фона, обрезанная по [shape].
 * Кладётся первым слоем в контейнер стеклянной панели (под её содержимым).
 */
@Composable
fun GlassBackdrop(
    state: GlassBackdropState?,
    shape: Shape,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 24.dp,
) {
    if (state == null || !state.enabled) return
    val radiusPx = with(LocalDensity.current) { blurRadius.toPx() }
    var panelPosition by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier = modifier
            .graphicsLayer {
                clip = true
                this.shape = shape
                renderEffect = blurEffectOrNull(radiusPx)
            }
            .onGloballyPositioned { panelPosition = it.positionInRoot() }
            .drawBehind {
                // Слой записан в локальных координатах источника: сдвигаем
                // его так, чтобы область под панелью попала ровно под её границы.
                val origin = state.originInRoot
                translate(origin.x - panelPosition.x, origin.y - panelPosition.y) {
                    drawLayer(state.layer)
                }
            },
    )
}

/** Размывает весь слой (весь экран приложения) — фон под открытым меню/шторкой. */
fun Modifier.glassBackdropBlur(
    enabled: Boolean,
    radius: Dp = 18.dp,
): Modifier = glassBackdropBlur(if (enabled) radius else 0.dp)

/**
 * То же размытие, но с анимируемым радиусом: пока радиус растёт от 0 до 18 dp,
 * фон под меню размывается постепенно; при 0 эффект не накладывается вовсе.
 */
fun Modifier.glassBackdropBlur(radius: Dp): Modifier = if (radius <= 0.dp) {
    this
} else {
    graphicsLayer {
        renderEffect = blurEffectOrNull(radius.toPx())
    }
}

private fun blurEffectOrNull(radiusPx: Float): RenderEffect? =
    if (Build.VERSION.SDK_INT >= 31) createBlurEffect(radiusPx) else null

@RequiresApi(31)
private fun createBlurEffect(radiusPx: Float): RenderEffect =
    BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
