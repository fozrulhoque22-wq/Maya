package com.hunterai.maya

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val bgColor = Color(0xFF060B09)
            val cardColor = Color(0xFF101916)
            val accent = Color(0xFF18D39B)
            var styleVariant by remember { mutableStateOf(1) }
            var statusText by remember { mutableStateOf("Maya ready") }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .border(2.dp, accent, CircleShape)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("MAYA AI", color = Color.White, fontWeight = FontWeight.Bold)
                                Text(
                                    "Style Variant $styleVariant (Tap)",
                                    color = Color(0xFF9AA8A2),
                                    fontSize = 12.sp
                                )
                            }
                        }
                        Button(
                            onClick = {
                                styleVariant = if (styleVariant >= 3) 1 else styleVariant + 1
                                statusText = "Variant $styleVariant active"
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accent),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Mic", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(Modifier.height(20.dp))
                    listOf("GAANE", "PADHAI", "JOURNAL", "CAMERA", "PHONE").forEach { item ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .padding(vertical = 5.dp)
                                .background(cardColor, RoundedCornerShape(24.dp))
                                .border(1.dp, Color(0xFF23332D), RoundedCornerShape(24.dp))
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Text(item, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Spacer(Modifier.height(24.dp))
                    Text("Good afternoon,", color = Color(0xFFB5C2BC), fontSize = 18.sp)
                    Text("dost", color = accent, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Text("Mic dabao, main sunungi", color = accent, fontSize = 14.sp)
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cardColor, RoundedCornerShape(18.dp))
                        .border(1.dp, Color(0xFF1D4D3F), RoundedCornerShape(18.dp))
                        .padding(16.dp)
                ) {
                    Text("SYSTEM LOG  •  $statusText", color = accent, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
