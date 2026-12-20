package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kuddev.pebrel.mobile.R

@Composable
internal fun EmptyHomeScreen(onComputer: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val topSpace = if (maxHeight < 480.dp) 40.dp else 112.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 28.dp, end = 28.dp, top = topSpace, bottom = 100.dp)) {
            Text(stringResource(R.string.home_empty_title), fontSize = 17.sp, lineHeight = 26.sp,
                fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.home_empty_hint), fontSize = 12.sp, lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            Button(onClick = onComputer, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.padding(top = 22.dp).fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.computer_connect), fontSize = 14.sp, lineHeight = 20.sp,
                    textAlign = TextAlign.Center)
            }
        }
    }
}
