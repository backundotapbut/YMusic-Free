package com.ymusicfree.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ymusicfree.ui.AuthState

/**
 * Лист входа: показывает код Device Flow и кнопку открытия ссылки Яндекса.
 * Токен продлевается автоматически, поэтому повторный вход нужен редко.
 */
@Composable
fun LoginSheet(
    state: AuthState,
    onStart: () -> Unit,
    onToken: (String) -> Unit,
    onDismiss: () -> Unit,
    onCancelWaiting: () -> Unit,
) {
    val context = LocalContext.current
    var tokenMode by remember { mutableStateOf(false) }
    var tokenText by remember { mutableStateOf("") }

    val backdrop = LocalGlassBackdropState.current
    val cardShape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
    ) {
        // Размываем только содержимое под карточкой (как у мини-плеера),
        // а не весь фон приложения.
        GlassBackdrop(
            state = backdrop,
            shape = cardShape,
            modifier = Modifier.matchParentSize(),
            blurRadius = 22.dp,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(shape = cardShape, strength = 2.0f)
                .consumeClicks()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Вход в Яндекс", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))

            val code = state.deviceCode
            if (code != null) {
                // Код можно скопировать тапом
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = "Copy code") {
                            copyToClipboard(context, code.userCode)
                        }
                        .padding(vertical = 16.dp),
                ) {
                    Text(
                        text = code.userCode,
                        style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, letterSpacing = 8.sp),
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Нажмите на код, чтобы скопировать. Код и ссылка действительны ${code.expiresInSeconds / 60} минут.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                state.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(code.verificationUrl)),
                            )
                        }
                    }) {
                        Text("Открыть ссылку")
                    }
                    OutlinedButton(onClick = onCancelWaiting) {
                        Text("Отмена")
                    }
                }
                if (state.waiting) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Ожидаем подтверждения входа…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    text = "Нужен вход в аккаунт, чтобы слушать «Мою волну», плейлисты и скачивать треки.",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                state.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = onStart) {
                    Text("Получить код")
                }
                Spacer(Modifier.height(4.dp))
                if (tokenMode) {
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = { tokenText = it },
                        label = { Text("OAuth-токен Яндекса") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { onToken(tokenText) },
                        enabled = tokenText.isNotBlank(),
                    ) {
                        Text("Войти по токену")
                    }
                } else {
                    TextButton(onClick = { tokenMode = true }) {
                        Text("У меня уже есть токен")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Позже")
                }
                Spacer(Modifier.width(0.dp))
            }
        }
    }
}

/**
 * Компактная плашка входа: без кода предлагает войти, а когда код уже
 * получен и приложение опрашивает Яндекс — показывает код и ожидание.
 * Не перекрывает волну и остальной интерфейс; тап разворачивает полное окно.
 */
@Composable
fun CompactLoginBar(
    state: AuthState,
    onExpand: () -> Unit,
    onCancelWaiting: () -> Unit,
) {
    val code = state.deviceCode
    val backdrop = LocalGlassBackdropState.current
    val shape = RoundedCornerShape(20.dp)
    Box(modifier = Modifier.fillMaxWidth()) {
        // Размываем только то, что находится под плашкой (как мини-плеер).
        GlassBackdrop(
            state = backdrop,
            shape = shape,
            modifier = Modifier.matchParentSize(),
            blurRadius = 22.dp,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .glassSurface(shape = shape, strength = 1.8f)
                .clickable(onClick = onExpand)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        if (code != null) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (code != null) "Автоматический вход в Яндекс…" else "Вход в Яндекс",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = when {
                    code == null -> "Нажмите, чтобы войти в аккаунт"
                    state.waiting -> "Код ${code.userCode} · ожидаем подтверждения"
                    else -> "Нажмите, чтобы открыть окно входа"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (code != null) {
            TextButton(onClick = onCancelWaiting) {
                Text("Отмена")
            }
        } else {
            TextButton(onClick = onExpand) {
                Text("Войти")
            }
        }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("Yandex device code", text)
    clipboard.setPrimaryClip(clip)
}