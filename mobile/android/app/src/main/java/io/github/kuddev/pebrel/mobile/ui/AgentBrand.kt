package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kuddev.pebrel.mobile.R

internal fun agentLabel(kind: String) = when (kind) { "codex" -> "Codex"; "claude" -> "Claude Code"; "pi" -> "Pi"; else -> kind }

@Composable internal fun AgentBrand(kind: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(if (kind == "codex") Color(0xff202020) else Color.Transparent, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        when (kind) {
            "codex" -> Icon(painterResource(R.drawable.ic_agent_codex), "Codex", Modifier.fillMaxSize().padding(3.dp), tint = Color.White)
            "claude" -> Icon(painterResource(R.drawable.ic_agent_claude), "Claude Code", Modifier.fillMaxSize().padding(2.dp), tint = Color(0xffd97757))
            "pi" -> Text("π", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            else -> Glyph(R.drawable.ic_terminal, Modifier.fillMaxSize().padding(3.dp))
        }
    }
}

@Composable internal fun NewAgentCard(modifier: Modifier, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Glyph(R.drawable.ic_plus, Modifier.size(24.dp))
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.agent_create), fontWeight = FontWeight.Medium)
            Text("Claude · Codex · Pi", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
