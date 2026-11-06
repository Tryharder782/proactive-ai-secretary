@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// =============================================================================
// 5. JETPACK COMPOSE UI FOR `FullScreenLockActivity`
// =============================================================================

@Composable
fun FullScreenEscalationLockScreen(
    escalationLevel: String,
    aiMessage: String,
    isLiveMicOpen: Boolean,
    subagentQuestion: String?,
    onStartFullSprint: () -> Unit,
    onStartFallbackBlitz: () -> Unit,
    onToggleLiveVoiceBargain: () -> Unit,
    connectionMessage: String = "",
    isVoiceRequested: Boolean = isLiveMicOpen,
    voiceError: Boolean = false,
    actionsEnabled: Boolean = true
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0B0C10)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Warning Banner
            Surface(
                color = Color(0xFF3B1219),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp)
                    .border(1.dp, Color(0xFFFF453A), RoundedCornerShape(12.dp))
            ) {
                Text(
                    text = "ПЕРЕХВАТ ЭКРАНА • УРОВЕНЬ: ${escalationLevel.uppercase()}",
                    color = Color(0xFFFF453A),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 16.dp)
                )
            }

            // Center Confrontation Card or Active `gemini-4-argon` Subagent Prompt
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    text = if (subagentQuestion != null) "ПОДГОТОВКА К ЭКЗАМЕНУ" else "ОРКЕСТРАТОР ЖИЗНИ",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = subagentQuestion ?: aiMessage,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    lineHeight = 30.sp
                )

                Spacer(modifier = Modifier.height(24.dp))
                if (connectionMessage.isNotBlank()) {
                    Text(connectionMessage, color = if (voiceError) Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                        fontSize = 14.sp, textAlign = TextAlign.Center)
                }

                if (isLiveMicOpen) {
                    Surface(
                        color = Color(0xFF1E293B),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            text = "Микрофон включён — можно говорить",
                            color = Color(0xFF38BDF8),
                            fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Bottom Action Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onStartFullSprint,
                    enabled = actionsEnabled,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                ) {
                    Text(
                        text = "Начать полный спринт (45 мин • Парето 20/80)",
                        color = Color.Black,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                FilledTonalButton(
                    onClick = onStartFallbackBlitz,
                    enabled = actionsEnabled,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = "Я без сил: пройти 15-минутный Fallback-блиц",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = onToggleLiveVoiceBargain,
                    enabled = actionsEnabled,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = if (isVoiceRequested) "Остановить голосовой стрим" else "Договориться о переносе голосом",
                        color = Color(0xFFE2E8F0),
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}
