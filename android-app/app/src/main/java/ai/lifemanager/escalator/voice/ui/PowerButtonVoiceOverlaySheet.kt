@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun PowerButtonVoiceOverlaySheet(
    transcript: String,
    lastToolBadge: String?,
    onDismiss: () -> Unit,
    connectionMessage: String? = null,
    toolFailed: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onFinishTurn: (() -> Unit)? = null,
    onOpenStudySprint: (() -> Unit)? = null,
    recognizedPhrase: String? = null,
    onResumeTurn: (() -> Unit)? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "micPulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF121318),
            tonalElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Pulsing Live Indicator
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .scale(pulseScale)
                        .background(Color(0xFFFF3B30).copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .background(Color(0xFFFF3B30), CircleShape)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "ГОЛОСОВОЙ АССИСТЕНТ",
                    color = Color(0xFF8E929F),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(10.dp))
                connectionMessage?.let { Text(it, color = Color(0xFFCBD5E1), fontSize = 14.sp) }

                if (!recognizedPhrase.isNullOrBlank() && transcript != "Вы: $recognizedPhrase") {
                    Text("Распознано: $recognizedPhrase", color = Color(0xFFCBD5E1), fontSize = 14.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(modifier = Modifier.height(8.dp))
                }

                Text(
                    text = transcript,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium
                )

                if (lastToolBadge != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = Color(0xFF1E2D24),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = lastToolBadge,
                            color = if (toolFailed) Color(0xFFFCA5A5) else Color(0xFF4ADE80),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                onOpenStudySprint?.let { openStudy ->
                    Button(onClick = openStudy, modifier = Modifier.fillMaxWidth()) {
                        Text("Открыть учебный спринт")
                    }
                }

                onFinishTurn?.let { finishTurn ->
                    Button(onClick = finishTurn, modifier = Modifier.fillMaxWidth()) {
                        Text("Сказал — ответить сейчас")
                    }
                }

                onRetry?.let { retry ->
                    OutlinedButton(onClick = retry, modifier = Modifier.fillMaxWidth()) {
                        Text("Подключиться снова", color = Color.White)
                    }
                }

                onResumeTurn?.let { resume ->
                    Button(onClick = resume, modifier = Modifier.fillMaxWidth()) { Text("Говорить дальше") }
                }

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Закрыть оверлей", color = Color.White)
                }
            }
        }
    }
}
