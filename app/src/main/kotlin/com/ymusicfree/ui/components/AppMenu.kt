package com.ymusicfree.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.ymusicfree.ui.theme.LocalReduceMotion

/**
 * Нижний отступ для контекстных меню, открываемых поверх экранов вкладок.
 * Оставлен для совместимости: панели теперь центрируются по всему экрану,
 * поэтому отступ не используется.
 */
@Composable
fun appMenuBottomPadding(): Dp {
    val inset = LocalBottomBarInset.current
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val diff = inset - navBar
    return if (diff < 0.dp) 0.dp else diff
}

/**
 * Хост для контекстных меню: позволяет показать меню поверх всего экрана,
 * вне размываемого слоя основного содержимого (как меню трека). Благодаря
 * этому фон под меню по-настоящему размывается, а сама панель остаётся чёткой.
 */
@Stable
class AppMenuHost {
    var visible by mutableStateOf(false)
        private set
    private var token: Any? = null
    var onDismiss by mutableStateOf<() -> Unit>({})
        private set
    var maxHeight by mutableStateOf(Dp.Infinity)
        private set
    var contentPadding by mutableStateOf(PaddingValues(top = 2.dp, bottom = 10.dp))
        private set
    var content by mutableStateOf<(@Composable ColumnScope.() -> Unit)?>(null)
        private set

    fun show(
        token: Any,
        onDismiss: () -> Unit,
        maxHeight: Dp,
        contentPadding: PaddingValues,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        this.token = token
        this.onDismiss = onDismiss
        this.maxHeight = maxHeight
        this.contentPadding = contentPadding
        this.content = content
        if (!visible) visible = true
    }

    fun hide(token: Any) {
        if (this.token === token) {
            visible = false
        }
    }
}

/** Хост контекстных меню; задаётся в MainActivity. */
val LocalAppMenuHost = staticCompositionLocalOf<AppMenuHost?> { null }

/**
 * Панель контекстного меню в стиле приложения (жидкое стекло, скруглённые
 * углы, «ручка» сверху). Занимает весь доступный экран (с учётом системных
 * отступов), поэтому большие меню растягиваются почти на весь экран, а
 * небольшие — центрируются с равными отступами сверху и снизу.
 *
 * Свайп вниз закрывает меню, когда список уже пролистан до верхней точки:
 * жест перехватывается через nested scroll и двигает панель за пальцем.
 */
@Composable
fun AppMenuPanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    maxHeight: Dp = Dp.Infinity,
    contentPadding: PaddingValues = PaddingValues(top = 2.dp, bottom = 10.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val scrollState = rememberScrollState()
    val dragOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissDistance = with(density) { 96.dp.toPx() }
    val dismissVelocity = with(density) { 1400.dp.toPx() }
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    val connection = remember(scrollState, dragOffset) {
        object : NestedScrollConnection {
            // Пока панель сдвинута вниз, первым делом возвращаем её на место,
            // не прокручивая список.
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && dragOffset.value > 0f && available.y < 0f) {
                    val next = (dragOffset.value + available.y).coerceAtLeast(0f)
                    val consumed = next - dragOffset.value
                    scope.launch { dragOffset.snapTo(next) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            // Список в самом верху и палец тянет вниз — двигаем панель.
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && scrollState.value == 0) {
                    scope.launch { dragOffset.snapTo(dragOffset.value + available.y) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dragOffset.value > 0f) {
                    if (dragOffset.value > dismissDistance || available.y > dismissVelocity) {
                        dragOffset.animateTo(
                            targetValue = dragOffset.value + 2600f,
                            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 150, easing = FastOutSlowInEasing),
                        )
                        currentOnDismiss()
                    } else {
                        dragOffset.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220, easing = FastOutSlowInEasing),
                        )
                    }
                }
                return Velocity.Zero
            }
        }
    }

    val panelShape = glassShape()
    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .graphicsLayer { translationY = dragOffset.value },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nestedScroll(connection)
                    .glassSurface(shape = panelShape, strength = 2.2f)
                    .consumeClicks()
                    .heightIn(max = maxHeight)
                    .verticalScroll(scrollState)
                    .padding(contentPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // «Ручка» для свайпа вниз.
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp, bottom = 4.dp)
                        .size(width = 38.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)),
                )
                content()
            }
        }
    }
}

/**
 * Полноэкранное контекстное меню: затемнение + центрированная панель
 * [AppMenuPanel], которая плавно выезжает снизу и закрывается свайпом вниз
 * или тапом по затемнению. Если в окружении есть [LocalAppMenuHost], меню
 * показывается через него — поверх всего экрана, вне размываемого слоя.
 */
@Composable
fun AppMenuOverlay(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    maxHeight: Dp = Dp.Infinity,
    contentPadding: PaddingValues = PaddingValues(top = 2.dp, bottom = 10.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val host = LocalAppMenuHost.current
    if (host != null) {
        val latestContent by rememberUpdatedState(content)
        val latestDismiss by rememberUpdatedState(onDismiss)
        val latestPadding by rememberUpdatedState(contentPadding)
        val latestMaxHeight by rememberUpdatedState(maxHeight)
        val token = remember { Any() }
        SideEffect {
            if (expanded) {
                host.show(token, latestDismiss, latestMaxHeight, latestPadding, latestContent)
            }
        }
        LaunchedEffect(expanded) {
            if (!expanded) host.hide(token)
        }
        DisposableEffect(token) {
            onDispose { host.hide(token) }
        }
        return
    }

    // Запасной вариант, если хост не задан: рисуем меню на месте.
    Box(modifier = modifier.fillMaxSize()) {
        if (expanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = if (LocalReduceMotion.current) {
                fadeIn(tween(0))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                )
            },
            exit = if (LocalReduceMotion.current) {
                fadeOut(tween(0))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .align(Alignment.Center),
        ) {
            AppMenuPanel(
                onDismiss = onDismiss,
                bottomPadding = bottomPadding,
                maxHeight = maxHeight,
                contentPadding = contentPadding,
                content = content,
            )
        }
    }
}

/**
 * Отрисовка меню, поднятого в [AppMenuHost]: затемнение и панель поверх всего
 * содержимого приложения (вне размываемого блока, чтобы панель была чёткой).
 */
@Composable
fun AppMenuHostOverlay(
    host: AppMenuHost,
    modifier: Modifier = Modifier,
) {
    val content = host.content ?: return
    Box(modifier = modifier.fillMaxSize()) {
        if (host.visible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = host.onDismiss,
                    ),
            )
        }
        AnimatedVisibility(
            visible = host.visible,
            enter = if (LocalReduceMotion.current) {
                fadeIn(tween(0))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                )
            },
            exit = if (LocalReduceMotion.current) {
                fadeOut(tween(0))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            AppMenuPanel(
                onDismiss = host.onDismiss,
                maxHeight = host.maxHeight,
                contentPadding = host.contentPadding,
                content = content,
            )
        }
    }
}
