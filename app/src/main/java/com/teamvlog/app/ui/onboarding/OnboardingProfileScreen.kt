package com.teamvlog.app.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teamvlog.app.core.contract.AppSettings
import com.teamvlog.app.core.contract.VlogRepositoryApi
import com.teamvlog.app.ui.theme.StudioMuted
import com.teamvlog.app.ui.theme.TimestampAmber
import kotlinx.coroutines.launch

internal fun AppSettings.withProfile(firstName: String, lastName: String): AppSettings? {
    val first = firstName.trim()
    val last = lastName.trim()
    if (first.isEmpty() || last.isEmpty()) return null
    return copy(
        collaboratorFirstName = first,
        collaboratorLastName = last,
        collaboratorName = "$first $last",
        profileCompleted = true,
    )
}

@Composable
fun OnboardingProfileScreen(repository: VlogRepositoryApi, modifier: Modifier = Modifier) {
    val settings by repository.settingsFlow.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var firstName by rememberSaveable { mutableStateOf(settings.collaboratorFirstName) }
    var lastName by rememberSaveable { mutableStateOf(settings.collaboratorLastName) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val canSubmit = firstName.isNotBlank() && lastName.isNotBlank() && !saving
    val submit = {
        val updated = repository.settingsFlow.value.withProfile(firstName, lastName)
        if (updated != null && !saving) {
            saving = true
            failed = false
            focus.clearFocus()
            scope.launch {
                try {
                    failed = repository.updateSettings(updated).isFailure
                } finally {
                    saving = false
                }
            }
        }
    }

    Box(modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("●", color = TimestampAmber, style = MaterialTheme.typography.headlineSmall)
            Text("Bem-vindo ao TeamVlog", style = MaterialTheme.typography.headlineLarge)
            Text("Identifique-se para registrar os vlogs da equipe", color = StudioMuted)
            OutlinedTextField(
                value = firstName,
                onValueChange = { firstName = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Nome") },
                enabled = !saving,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
            )
            OutlinedTextField(
                value = lastName,
                onValueChange = { lastName = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Sobrenome") },
                enabled = !saving,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            if (failed) Text("Não foi possível salvar seu perfil.", color = MaterialTheme.colorScheme.error)
            Button(onClick = submit, modifier = Modifier.fillMaxWidth(), enabled = canSubmit) {
                Text(if (saving) "Salvando..." else "Continuar")
            }
        }
    }
}
