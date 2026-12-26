package cc.skysparkle.sparkledns

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Shows the rating question a few seconds after the app opens, when RatePrompt allows it
@Composable
fun RatePromptHost() {
    val context = LocalContext.current
    var show by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(RatePrompt.DELAY_MS)
        if (withContext(Dispatchers.IO) { RatePrompt.shouldAsk(context) }) show = true
    }
    if (!show) return
    AlertDialog(
        onDismissRequest = {
            RatePrompt.later(context)
            show = false
        },
        title = { Text(stringResource(R.string.rate_title, stringResource(R.string.app_name))) },
        text = { Text(stringResource(R.string.rate_text), color = Palette.Fg2, fontSize = 15.sp) },
        confirmButton = {
            Button(
                onClick = {
                    RatePrompt.rate(context)
                    show = false
                },
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(stringResource(R.string.rate_now), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    RatePrompt.never(context)
                    show = false
                }) { Text(stringResource(R.string.rate_never)) }
                TextButton(onClick = {
                    RatePrompt.later(context)
                    show = false
                }) { Text(stringResource(R.string.rate_later)) }
            }
        },
        containerColor = Palette.CardHigh,
    )
}
