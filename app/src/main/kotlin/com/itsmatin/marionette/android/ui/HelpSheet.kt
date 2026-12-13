// Text follows Marionette for iOS (App/Marionette/Library/HelpSheet.swift and
// Packages/MarionetteKit/Sources/MarionetteKit/Presentation.swift, HelpTopic), Copyright © 2026
// Turing Software, LLC, licensed under the Apache License, Version 2.0 and GPL-3.0-or-later.
package com.itsmatin.marionette.android.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.ui.theme.MarionetteTheme
import com.itsmatin.marionette.android.vnc.HelpTopic

@get:StringRes
val HelpTopic.title: Int
    get() = when (this) {
        HelpTopic.ENABLE_SCREEN_SHARING -> R.string.help_screen_sharing_title
        HelpTopic.LOCAL_NETWORK -> R.string.help_local_network_title
    }

/** Short steps, one per string. */
val HelpTopic.steps: List<Int>
    get() = when (this) {
        HelpTopic.ENABLE_SCREEN_SHARING -> listOf(
            R.string.help_screen_sharing_1,
            R.string.help_screen_sharing_2,
            R.string.help_screen_sharing_3,
            R.string.help_screen_sharing_4,
        )
        HelpTopic.LOCAL_NETWORK -> listOf(
            R.string.help_local_network_1,
            R.string.help_local_network_2,
            R.string.help_local_network_3,
        )
    }

/** Numbered instructions for something done on the computer or in this device's settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpSheet(topic: HelpTopic, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        HelpContent(topic, onDone = onDismiss)
    }
}

@Composable
internal fun HelpContent(topic: HelpTopic, onDone: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(topic.title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        topic.steps.forEachIndexed { index, step ->
            val text = stringResource(step)
            val spoken = stringResource(R.string.help_step, index + 1, text)
            Row(
                Modifier.clearAndSetSemantics { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("${index + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
                Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            }
        }
        TextButton(onClick = onDone, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.done)) }
    }
}

@Preview(showBackground = true)
@Composable
private fun HelpPreview() {
    MarionetteTheme { HelpContent(HelpTopic.ENABLE_SCREEN_SHARING, onDone = {}) }
}
