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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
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

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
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

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("Yandex device code", text)
    clipboard.setPrimaryClip(clip)
}