package space.linuxct.teleforward.ui.onboarding

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import space.linuxct.teleforward.R
import space.linuxct.teleforward.designsystem.AppScaffold

/** Set up forwarding, or restore notification access without re-pairing an existing bot. */
@Composable
fun OnboardingRoute(accessOnly: Boolean = false, onFinished: () -> Unit) {
    val viewModel: OnboardingViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val step = if (accessOnly) OnboardingStep.NotificationAccess else state.step
    val scrollState = key(step) { rememberScrollState() }

    // The bot-token field is on this screen, so mark the window secure to block screenshots and
    // screen recording while onboarding is visible; clear the flag on leave (plan: Security).
    DisposableEffect(Unit) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // The user grants notification access in system Settings and returns to the app.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshSystemState()
    }

    // Navigate away once onboarding is persisted as complete.
    LaunchedEffect(state.completed) {
        if (state.completed) onFinished()
    }

    AppScaffold(title = stringResource(R.string.onboarding_title)) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (!accessOnly) {
                StepIndicator(
                    current = state.stepNumber - 1,
                    total = state.totalSteps,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!accessOnly) {
                    Text(
                        text = stringResource(
                            R.string.onboarding_step_counter,
                            state.stepNumber,
                            state.totalSteps,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                when (step) {
                    OnboardingStep.Welcome -> WelcomeStep()
                    OnboardingStep.NotificationAccess -> NotificationAccessStep(
                        state = state,
                        onAccept = viewModel::acceptNotificationDisclosure,
                        onOpenSettings = {
                            @Suppress("LocalContextGetResourceValueCall")
                            runCatching {
                                context.startActivity(viewModel.notificationSettingsIntent())
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.onboarding_open_settings_failed),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )

                    OnboardingStep.BotToken -> BotTokenStep(
                        state = state,
                        onTokenChange = viewModel::onTokenChange,
                        onValidate = viewModel::validateToken,
                    )

                    OnboardingStep.PairRecipient -> PairRecipientStep(
                        state = state,
                        onCapture = viewModel::captureChatId,
                        onManualChange = viewModel::onManualChatIdChange,
                        onApplyManual = viewModel::applyManualChatId,
                        onSendTest = viewModel::sendTest,
                    )

                    OnboardingStep.Features -> FeaturesStep(
                        remoteActionsEnabled = state.remoteActionsEnabled,
                        onSetRemoteActionsEnabled = viewModel::setRemoteActionsEnabled,
                    )
                }
            }

            BottomBar(
                showBack = accessOnly || state.stepNumber > 1,
                backLabel = when {
                    step == OnboardingStep.NotificationAccess && state.notificationConsentAccepted != true ->
                        R.string.onboarding_access_decline
                    accessOnly -> R.string.onboarding_access_close
                    else -> R.string.onboarding_back
                },
                backEnabled = !state.savingNotificationConsent,
                isLastStep = accessOnly || state.isLastStep,
                canAdvance = if (accessOnly) state.canUseNotificationAccess else state.canAdvance,
                finishing = state.finishing,
                onBack = if (accessOnly) {
                    { context.findActivity()?.finish() ?: Unit }
                } else {
                    viewModel::back
                },
                onNext = viewModel::next,
                onFinish = if (accessOnly) onFinished else viewModel::finish,
            )
        }
    }
}

/** Unwrap a [ContextWrapper] chain to the hosting [Activity], or null if there is none. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// ---------------------------------------------------------------------------
// Step content
// ---------------------------------------------------------------------------

@Composable
private fun WelcomeStep() {
    Text(
        text = stringResource(R.string.onboarding_welcome_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = stringResource(R.string.onboarding_welcome_body),
        style = MaterialTheme.typography.bodyLarge,
    )
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.onboarding_welcome_privacy_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.onboarding_welcome_privacy_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    PrivacyPolicyButton()
}

@Composable
private fun NotificationAccessStep(
    state: OnboardingUiState,
    onAccept: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Text(
        text = stringResource(R.string.onboarding_access_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(stringResource(R.string.onboarding_access_body), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.onboarding_access_local_data), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.onboarding_access_sharing), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.onboarding_access_external_lookup), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.onboarding_access_safe_use), style = MaterialTheme.typography.bodyLarge)
    PrivacyPolicyButton()

    when (state.notificationConsentAccepted) {
        null -> InlineSpinner()
        false -> {
            if (state.notificationAccessGranted) {
                StatusMessage(stringResource(R.string.onboarding_access_existing_grant))
            }
            if (state.notificationConsentError) {
                StatusMessage(stringResource(R.string.onboarding_access_consent_error), error = true)
            }
            Button(
                onClick = onAccept,
                enabled = !state.savingNotificationConsent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.onboarding_access_accept))
            }
        }
        true -> if (state.notificationAccessGranted) {
            StatusMessage(stringResource(R.string.onboarding_access_granted))
        } else {
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.onboarding_access_open_settings_button))
            }
            StatusMessage(stringResource(R.string.onboarding_access_not_granted))
        }
    }
}

@Composable
fun PrivacyPolicyButton() {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    TextButton(onClick = {
        try {
            uriHandler.openUri("https://linuxct.github.io/teleforward/privacy/")
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, R.string.onboarding_open_privacy_policy_failed, Toast.LENGTH_SHORT).show()
        }
    }) {
        Text(stringResource(R.string.onboarding_privacy_policy))
    }
}

@Composable
private fun BotTokenStep(
    state: OnboardingUiState,
    onTokenChange: (String) -> Unit,
    onValidate: () -> Unit,
) {
    var revealed by rememberSaveable { mutableStateOf(false) }

    Text(
        text = stringResource(R.string.onboarding_token_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = stringResource(R.string.onboarding_token_body),
        style = MaterialTheme.typography.bodyLarge,
    )
    OutlinedTextField(
        value = state.tokenInput,
        onValueChange = onTokenChange,
        label = { Text(stringResource(R.string.onboarding_token_label)) },
        singleLine = true,
        isError = state.tokenError != null,
        visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            TextButton(onClick = { revealed = !revealed }) {
                Text(
                    stringResource(
                        if (revealed) {
                            R.string.onboarding_token_hide
                        } else {
                            R.string.onboarding_token_show
                        },
                    ),
                )
            }
        },
        supportingText = state.tokenError?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = onValidate,
        enabled = !state.validatingToken,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (state.validatingToken) {
            InlineSpinner()
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.onboarding_token_validating))
        } else {
            Text(stringResource(R.string.onboarding_token_validate_button))
        }
    }
    if (state.tokenValidated) {
        val handle = state.botUsername?.let { "@$it" }
            ?: stringResource(R.string.onboarding_token_bot_fallback)
        StatusMessage(stringResource(R.string.onboarding_token_connected, handle))
    }
}

@Composable
private fun PairRecipientStep(
    state: OnboardingUiState,
    onCapture: () -> Unit,
    onManualChange: (String) -> Unit,
    onApplyManual: () -> Unit,
    onSendTest: () -> Unit,
) {
    Text(
        text = stringResource(R.string.onboarding_pair_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    val link = state.botUsername?.let { "t.me/$it" }
    Text(
        text = if (link != null) {
            stringResource(R.string.onboarding_pair_body_with_link, link)
        } else {
            stringResource(R.string.onboarding_pair_body)
        },
        style = MaterialTheme.typography.bodyLarge,
    )

    Button(
        onClick = onCapture,
        enabled = !state.capturing,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (state.capturing) {
            InlineSpinner()
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.onboarding_pair_capturing))
        } else {
            Text(stringResource(R.string.onboarding_pair_capture_button))
        }
    }

    Text(
        text = stringResource(R.string.onboarding_pair_manual_title),
        style = MaterialTheme.typography.titleMedium,
    )
    OutlinedTextField(
        value = state.manualChatIdInput,
        onValueChange = onManualChange,
        label = { Text(stringResource(R.string.onboarding_pair_manual_label)) },
        singleLine = true,
        isError = state.manualChatIdError != null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = state.manualChatIdError?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(onClick = onApplyManual, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.onboarding_pair_manual_apply_button))
    }

    state.pairingError?.let { StatusMessage(it, error = true) }
    state.pairingInfo?.let { StatusMessage(it) }

    if (state.chatId != null) {
        val who = state.chatDisplayName
            ?: stringResource(R.string.onboarding_pair_chat_fallback, state.chatId)
        StatusMessage(stringResource(R.string.onboarding_pair_recipient, who))
        Button(
            onClick = onSendTest,
            enabled = !state.sendingTest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.sendingTest) {
                InlineSpinner()
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.onboarding_pair_sending))
            } else {
                Text(stringResource(R.string.onboarding_pair_send_test_button))
            }
        }
        state.testError?.let { StatusMessage(it, error = true) }
        state.testSuccess?.let { StatusMessage(it) }
    }
}

/**
 * Introduces what a forwarded message will actually do. Both features described here are ON by
 * default, so the wizard names them rather than letting links and buttons show up unexplained — and
 * lets action buttons be switched off right here.
 */
@Composable
private fun FeaturesStep(
    remoteActionsEnabled: Boolean,
    onSetRemoteActionsEnabled: (Boolean) -> Unit,
) {
    Text(
        text = stringResource(R.string.onboarding_features_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = stringResource(R.string.onboarding_features_body),
        style = MaterialTheme.typography.bodyLarge,
    )

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.onboarding_features_magic_links_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.onboarding_features_magic_links_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.onboarding_features_actions_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.onboarding_features_actions_body),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = remoteActionsEnabled, onCheckedChange = onSetRemoteActionsEnabled)
            }
            Text(
                text = stringResource(R.string.onboarding_features_actions_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Text(
        text = stringResource(R.string.onboarding_features_settings_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ---------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------

@Composable
private fun StepIndicator(current: Int, total: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val active = MaterialTheme.colorScheme.primary
        val inactive = MaterialTheme.colorScheme.surfaceVariant
        repeat(total) { index ->
            Surface(
                color = if (index <= current) active else inactive,
                shape = CircleShape,
                modifier = Modifier
                    .weight(1f)
                    .height(6.dp),
                content = {},
            )
        }
    }
}

@Composable
private fun StatusMessage(text: String, error: Boolean = false) {
    val container = if (error) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val onContainer = if (error) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        color = container,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            color = onContainer,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun InlineSpinner() {
    CircularProgressIndicator(
        modifier = Modifier.size(18.dp),
        strokeWidth = 2.dp,
        color = MaterialTheme.colorScheme.onPrimary,
    )
}

@Composable
private fun BottomBar(
    showBack: Boolean,
    backLabel: Int,
    backEnabled: Boolean,
    isLastStep: Boolean,
    canAdvance: Boolean,
    finishing: Boolean,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            TextButton(onClick = onBack, enabled = backEnabled) { Text(stringResource(backLabel)) }
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = if (isLastStep) onFinish else onNext,
            enabled = canAdvance && !finishing,
        ) {
            if (finishing) {
                InlineSpinner()
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.onboarding_finishing))
            } else {
                Text(
                    stringResource(
                        if (isLastStep) R.string.onboarding_finish else R.string.onboarding_next,
                    ),
                )
            }
        }
    }
}
