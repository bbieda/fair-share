package com.fairshare.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.fairshare.data.db.UserEntity
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val WheelColors = listOf(
    Color(0xFF80D5D4),
    Color(0xFFFFB870),
    Color(0xFFCFBCFF),
    Color(0xFFEFB8C8),
    Color(0xFFB3C8E8),
    Color(0xFF8FD99A),
    Color(0xFFFFDDB3),
    Color(0xFFD6E3FF),
)

@Composable
fun SpinWheelDialog(
    members: List<UserEntity>,
    onDismiss: () -> Unit,
    onResult: (Long) -> Unit,
) {
    if (members.size < 2) {
        onDismiss()
        return
    }

    val segmentAngle = 360f / members.size
    val rotation = remember { Animatable(0f) }
    var spinning by remember { mutableStateOf(false) }
    var winner by remember { mutableStateOf<UserEntity?>(null) }
    val scope = rememberCoroutineScope()

    Dialog(onDismissRequest = { if (!spinning) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(24.dp),
            ) {
                Text(
                    text = when {
                        winner != null -> "Płaci: ${if (winner!!.isMe) "Ty" else winner!!.name}!"
                        else -> "Koło fortuny"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )

                Spacer(Modifier.height(16.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(280.dp),
                ) {
                    Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        val diameter = size.minDimension
                        val radius = diameter / 2f
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val textSizePx = when {
                            members.size > 8 -> 10.dp.toPx()
                            members.size > 5 -> 12.dp.toPx()
                            else -> 14.dp.toPx()
                        }

                        rotate(rotation.value, pivot = Offset(cx, cy)) {
                            members.forEachIndexed { index, member ->
                                val startAngle = index * segmentAngle - 90f
                                val color = WheelColors[index % WheelColors.size]

                                drawArc(
                                    color = color,
                                    startAngle = startAngle,
                                    sweepAngle = segmentAngle,
                                    useCenter = true,
                                    topLeft = Offset(cx - radius, cy - radius),
                                    size = Size(diameter, diameter),
                                )

                                drawArc(
                                    color = Color(0xFF1A2121),
                                    startAngle = startAngle,
                                    sweepAngle = 0.8f,
                                    useCenter = true,
                                    topLeft = Offset(cx - radius, cy - radius),
                                    size = Size(diameter, diameter),
                                )

                                val midAngle = startAngle + segmentAngle / 2f
                                val rad = Math.toRadians(midAngle.toDouble())
                                val textRadius = radius * 0.62f
                                val tx = cx + textRadius * cos(rad).toFloat()
                                val ty = cy + textRadius * sin(rad).toFloat()

                                drawContext.canvas.nativeCanvas.apply {
                                    val paint = android.graphics.Paint().apply {
                                        this.color = android.graphics.Color.parseColor("#1A2121")
                                        this.textSize = textSizePx
                                        textAlign = android.graphics.Paint.Align.CENTER
                                        isFakeBoldText = true
                                        isAntiAlias = true
                                    }
                                    save()
                                    rotate(midAngle + 90f, tx, ty)
                                    val name = if (member.isMe) "Ty" else member.name.split(" ").first()
                                    val maxLen = if (members.size > 6) 6 else 9
                                    val display = if (name.length > maxLen) name.take(maxLen - 1) + "…" else name
                                    drawText(display, tx, ty + paint.textSize / 3f, paint)
                                    restore()
                                }
                            }
                        }

                        drawCircle(Color(0xFF1A2121), radius * 0.16f, Offset(cx, cy))
                        drawCircle(Color(0xFF80D5D4), radius * 0.12f, Offset(cx, cy))
                    }

                    Canvas(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .size(20.dp, 20.dp),
                    ) {
                        val path = Path().apply {
                            moveTo(size.width / 2f, size.height)
                            lineTo(0f, 0f)
                            lineTo(size.width, 0f)
                            close()
                        }
                        drawPath(path, Color(0xFFFFB870))
                    }
                }

                Spacer(Modifier.height(20.dp))

                if (winner != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = {
                                winner = null
                                scope.launch { rotation.snapTo(0f) }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Jeszcze raz") }
                        Button(
                            onClick = {
                                onResult(winner!!.id)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Zatwierdź") }
                    }
                } else {
                    Button(
                        onClick = {
                            if (spinning) return@Button
                            spinning = true
                            val targetIndex = Random.nextInt(members.size)
                            val spins = Random.nextInt(5, 9) * 360f
                            val offset = (Random.nextFloat() - 0.5f) * segmentAngle * 0.5f
                            val landing = 360f - (targetIndex * segmentAngle + segmentAngle / 2f) + offset
                            scope.launch {
                                rotation.snapTo(0f)
                                rotation.animateTo(
                                    targetValue = spins + landing,
                                    animationSpec = tween(
                                        durationMillis = 4500,
                                        easing = FastOutSlowInEasing,
                                    ),
                                )
                                winner = members[targetIndex]
                                spinning = false
                            }
                        },
                        enabled = !spinning,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(
                            if (spinning) "Kręci się…" else "Zakręć!",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
