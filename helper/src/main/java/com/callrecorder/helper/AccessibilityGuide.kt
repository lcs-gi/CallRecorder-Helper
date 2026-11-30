package com.callrecorder.helper

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Tutoriel d'activation du service d'accessibilité : affiché seulement tant que le service est inactif. */
@Composable
fun AccessibilityGuideSection(
    accessibilityEnabled: Boolean,
    modifier: Modifier = Modifier,
    still: Boolean = LocalInspectionMode.current || animationsDisabled(),
    initialStep: Int = 0,
) {
    if (!accessibilityEnabled) AccessibilityGuide(modifier, still, initialStep)
}

/** Vrai si l'utilisateur a coupé les animations d'Android (échelle de durée à 0). */
@Composable
private fun animationsDisabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/**
 * Quatre étapes en boucle, chacune imitant un écran de réglages (traduites, clair/sombre, aucun fichier vidéo).
 * Toucher l'encart passe à l'étape suivante. Au repos (aperçus, captures, animations coupées) : pas de défilement.
 */
@Composable
private fun AccessibilityGuide(modifier: Modifier, still: Boolean, initialStep: Int) {
    var step by remember { mutableIntStateOf(initialStep) }
    val phase = remember { Animatable(STILL_PHASE) }
    if (!still) LaunchedEffect(step) {
        phase.snapTo(0f)
        phase.animateTo(1f, tween(STEP_MS, easing = LinearEasing))
        if (step == STEPS - 1) delay(LOOP_PAUSE_MS)
        step = (step + 1) % STEPS
    }
    val p = if (still) STILL_PHASE else phase.value
    val appName = stringResource(R.string.app_name)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.guide_next)) { step = (step + 1) % STEPS },
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.guide_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.guide_progress, step + 1, STEPS),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(12.dp))
            if (still) MockScreen(step, p, appName) else AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(250)) },
                label = "guide",
            ) { s -> MockScreen(s, p, appName) }
            Spacer(Modifier.height(12.dp))
            val caption = when (step) {
                0 -> stringResource(R.string.guide_step_1)
                1 -> stringResource(R.string.guide_step_2, appName)
                2 -> stringResource(R.string.guide_step_3)
                else -> stringResource(R.string.guide_step_4)
            }
            Text(
                caption, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(STEPS) { i ->
                    Box(
                        Modifier.size(if (i == step) 8.dp else 6.dp).clip(CircleShape)
                            .background(if (i == step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                    )
                }
            }
        }
    }
}

/**
 * Un mini-écran de réglages : barre de titre (retour + titre) et contenu. [p] va de 0 à 1 pendant l'étape :
 * pause, doigt qui apparaît, toucher (la cible change de fond), doigt qui s'efface, résultat visible.
 */
@Composable
private fun MockScreen(step: Int, p: Float, appName: String) {
    val shape = RoundedCornerShape(16.dp)
    val title = when (step) {
        0 -> stringResource(R.string.guide_mock_accessibility)
        1 -> stringResource(R.string.guide_mock_installed)
        else -> appName
    }
    Box(
        Modifier.fillMaxWidth().height(SCREEN_HEIGHT).clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val touched = p >= TOUCH_AT
            when (step) {
                0 -> Column(Modifier.padding(horizontal = 8.dp)) {
                    MockRow(stringResource(R.string.guide_mock_screen_reader), p = p, target = false, icon = Icons.Filled.Mic, hideIcon = true)
                    MockRow(stringResource(R.string.guide_mock_visibility), p = p, target = false, icon = Icons.Filled.Mic, hideIcon = true)
                    MockRow(stringResource(R.string.guide_mock_installed), p = p, target = true, icon = Icons.Filled.Mic, hideIcon = true)
                    MockRow(stringResource(R.string.guide_mock_interaction), p = p, target = false, icon = Icons.Filled.Mic, hideIcon = true)
                }
                1 -> Column(Modifier.padding(horizontal = 8.dp)) {
                    MockRow(appName, p = p, target = true, icon = Icons.Filled.Mic, tint = MaterialTheme.colorScheme.primaryContainer)
                    MockRow(stringResource(R.string.guide_mock_other_app), p = p, target = false, icon = Icons.Filled.Calculate, tint = MaterialTheme.colorScheme.secondaryContainer)
                }
                else -> Column(Modifier.padding(horizontal = 8.dp)) {
                    SwitchRow(stringResource(R.string.guide_mock_use, appName), p = p, touchedNow = step == 2, switchOn = step == 3 || touched)
                }
            }
        }
        if (step == 3) ConfirmDialog(appName, p)
    }
}

/** Ligne de liste de réglages ; la cible est en gras, prend un fond au toucher et reçoit le doigt. */
@Composable
private fun MockRow(
    label: String, p: Float, target: Boolean, icon: ImageVector, hideIcon: Boolean = false,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primaryContainer,
) {
    val highlighted = target && p >= TOUCH_AT
    Box(Modifier.fillMaxWidth().height(ROW_HEIGHT)) {
        Row(
            Modifier.fillMaxSize().clip(MaterialTheme.shapes.small)
                .background(if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!hideIcon) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(tint), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(12.dp))
            }
            Text(
                label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (target) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
        if (target) Finger(p, Modifier.align(BiasAlignment(0.3f, 0f)))
    }
}

/** Ligne « Utiliser … » avec son interrupteur, qui passe à activé au toucher. */
@Composable
private fun SwitchRow(label: String, p: Float, touchedNow: Boolean, switchOn: Boolean) {
    val highlighted = touchedNow && p >= TOUCH_AT
    Box(Modifier.fillMaxWidth().height(ROW_HEIGHT + 8.dp)) {
        Row(
            Modifier.fillMaxSize().clip(MaterialTheme.shapes.small)
                .background(if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Switch(checked = switchOn, onCheckedChange = null, modifier = Modifier.scale(0.85f))
        }
        if (touchedNow) Finger(p, Modifier.align(Alignment.CenterEnd).padding(end = 40.dp))
    }
}

/** Boîte de confirmation par-dessus l'écran : « Autoriser » est touché. */
@Composable
private fun ConfirmDialog(appName: String, p: Float) {
    val highlighted = p >= TOUCH_AT
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(24.dp),
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Text(stringResource(R.string.guide_mock_dialog, appName), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    DialogButton(stringResource(R.string.guide_mock_deny), highlighted = false, p = p, target = false)
                    Spacer(Modifier.width(8.dp))
                    DialogButton(stringResource(R.string.action_allow), highlighted = highlighted, p = p, target = true)
                }
            }
        }
    }
}

@Composable
private fun DialogButton(label: String, highlighted: Boolean, p: Float, target: Boolean) {
    Box(contentAlignment = Alignment.Center) {
        Text(
            label, style = MaterialTheme.typography.labelLarge,
            color = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
            fontWeight = if (target) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.clip(RoundedCornerShape(20.dp))
                .background(if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (target) Finger(p)
    }
}

/** Le doigt : rond plein semi-transparent qui apparaît sur la cible, appuie, puis s'efface. */
@Composable
private fun Finger(p: Float, modifier: Modifier = Modifier) {
    val alpha = when {
        p < APPEAR_AT || p >= GONE_AT -> 0f
        p < TOUCH_AT -> (p - APPEAR_AT) / (TOUCH_AT - APPEAR_AT)
        p < RELEASE_AT -> 1f
        else -> 1f - (p - RELEASE_AT) / (GONE_AT - RELEASE_AT)
    }
    if (alpha <= 0f) return
    val pressed = p in TOUCH_AT..RELEASE_AT
    Box(
        modifier.size(40.dp).scale(if (pressed) 0.8f else 1.1f)
            .graphicsLayer { this.alpha = alpha * 0.55f }
            .background(MaterialTheme.colorScheme.onSurface, CircleShape),
    )
}

private const val STEPS = 4
private const val STEP_MS = 3_500
private const val LOOP_PAUSE_MS = 2_000L
private val SCREEN_HEIGHT = 216.dp
private val ROW_HEIGHT = 40.dp

// Déroulé d'une étape (0 à 1) : pause, doigt, toucher, relâché, effacé, puis résultat jusqu'à la fin.
private const val APPEAR_AT = 0.22f
private const val TOUCH_AT = 0.4f
private const val RELEASE_AT = 0.5f
private const val GONE_AT = 0.6f

/** Position figée au repos : doigt appuyé sur la cible, résultat du toucher déjà visible. */
private const val STILL_PHASE = 0.45f
