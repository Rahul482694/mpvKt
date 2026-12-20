package live.mehiz.mpvkt.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import live.mehiz.mpvkt.R
import live.mehiz.mpvkt.ui.theme.spacing

/**
 * Wyzie Subs key, used both in Preferences and inside the player's subtitle search.
 * One free key covers 1,000 requests a day.
 */
@Composable
fun WyzieKeyForm(
  key: String,
  onSave: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var value by remember(key) { mutableStateOf(key) }
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
  ) {
    OutlinedTextField(
      value = value,
      onValueChange = { value = it },
      label = { Text(stringResource(R.string.wyzie_key_label)) },
      supportingText = { Text(stringResource(R.string.wyzie_key_supporting)) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = { onSave(value) }, enabled = value.isNotBlank()) {
      Text(stringResource(R.string.wyzie_key_save))
    }
  }
}
