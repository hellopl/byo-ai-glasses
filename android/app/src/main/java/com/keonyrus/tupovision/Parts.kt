package com.keonyrus.tupovision

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Collects the rows of a [Group], so that the first and the last one get large outer corners. */
class GroupScope {
  internal val rows = ArrayList<@Composable () -> Unit>()

  fun row(content: @Composable () -> Unit) {
    rows += content
  }
}

/** Settings that belong together: separate tiles with small gaps, like one rounded card. */
@Composable
fun Group(title: String? = null, build: GroupScope.() -> Unit) {
  val rows = GroupScope().apply(build).rows
  if (rows.isEmpty()) return
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    if (title != null) {
      Text(
          title,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
      )
    }
    rows.forEachIndexed { i, row ->
      val top = if (i == 0) 24.dp else 6.dp
      val bottom = if (i == rows.lastIndex) 24.dp else 6.dp
      Surface(
          color = MaterialTheme.colorScheme.surfaceContainer,
          shape = RoundedCornerShape(top, top, bottom, bottom),
          modifier = Modifier.fillMaxWidth(),
      ) {
        row()
      }
    }
  }
}

/** A plain tile for anything that is not a standard row. */
@Composable
fun Tile(content: @Composable () -> Unit) {
  Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

@Composable
private fun Labels(title: String, subtitle: String?, modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    if (!subtitle.isNullOrEmpty()) {
      Text(
          subtitle,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** A row that leads somewhere. */
@Composable
fun LinkRow(title: String, subtitle: String? = null, icon: Int? = null, onClick: () -> Unit) {
  Row(
      Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(16.dp, 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    if (icon != null) IconBadge(icon)
    Labels(title, subtitle, Modifier.weight(1f))
    Icon(
        painterResource(R.drawable.ic_chevron),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
fun IconBadge(icon: Int) {
  Box(
      Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
      contentAlignment = Alignment.Center,
  ) {
    Icon(
        painterResource(icon),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(22.dp),
    )
  }
}

/** The whole row is the switch. */
@Composable
fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
  Row(
      Modifier.fillMaxWidth()
          .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
          .alpha(if (enabled) 1f else 0.5f)
          .heightIn(min = 64.dp)
          .padding(16.dp, 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Labels(title, subtitle, Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
  }
}

@Composable
fun RadioRow(title: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
  Row(
      Modifier.fillMaxWidth()
          .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
          .alpha(if (enabled) 1f else 0.5f)
          .heightIn(min = 56.dp)
          .padding(16.dp, 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    RadioButton(selected = selected, onClick = null, enabled = enabled)
    Text(title, style = MaterialTheme.typography.bodyLarge)
  }
}

/** A choice from a list, opened in a bottom sheet; the empty value stands for "default". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerRow(
    title: String,
    current: String,
    defaultLabel: String,
    options: List<Pair<String, String>>,
    enabled: Boolean = true,
    icon: Int? = null,
    onPick: (String) -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  val shown = options.firstOrNull { it.first == current }?.second ?: current.ifEmpty { defaultLabel }
  Row(
      Modifier.fillMaxWidth()
          .clickable(enabled = enabled) { open = true }
          .alpha(if (enabled) 1f else 0.5f)
          .heightIn(min = 64.dp)
          .padding(16.dp, 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    if (icon != null) IconBadge(icon)
    Labels(title, shown, Modifier.weight(1f))
    Icon(
        painterResource(R.drawable.ic_chevron),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
  if (!open) return
  ModalBottomSheet(onDismissRequest = { open = false }) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
    // A default that is also in the list would be shown twice.
    val all = if (options.any { it.second == defaultLabel }) options else listOf("" to defaultLabel) + options
    LazyColumn(Modifier.navigationBarsPadding()) {
      items(all) { (value, label) ->
        RadioRow(label, selected = label == shown) {
          open = false
          onPick(value)
        }
      }
    }
  }
}

/** A setup step or a fact: done or not. */
@Composable
fun StatusRow(ok: Boolean, text: String) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    if (ok) {
      Icon(
          painterResource(R.drawable.ic_check),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(22.dp),
      )
    } else {
      Box(Modifier.padding(4.dp).size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
  Text(
      text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = modifier,
  )
}
