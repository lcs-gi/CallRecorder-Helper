package com.callrecorder.helper

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Apps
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Tutoriel d'activation du service d'accessibilité : affiché seulement tant que le service est inactif. */
@Composable
fun AccessibilityGuideSection(
    accessibilityEnabled: Boolean,
    modifier: Modifier = Modifier,
    still: Boolean = LocalInspectionMode.current,
) {
    if (!accessibilityEnabled) AccessibilityGuide(modifier, still)
}

/**
 * Trois étapes en boucle dessinées dans un mini-écran de téléphone (traduites, clair/sombre, aucun fichier vidéo).
 * Toucher passe à l'étape suivante. Au repos (aperçus, captures) : première étape, sans mouvement.
 */
@Composable
private fun AccessibilityGuide(modifier: Modifier, still: Boolean) {
    var step by remember { mutableIntStateOf(0) }
    if (!still) LaunchedEffect(step) {
        delay(STEP_MS)
        step = (step + 1) % STEPS
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().clickable { step = (step + 1) % STEPS },
    ) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.guide_title), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(12.dp))
            val frame: @Composable (Int) -> Unit = { s ->
                PhoneScreen {
                    when (s) {
                        0 -> RestrictedFrame(still)
                        1 -> SettingsFrame(still)
                        else -> SwitchFrame(still)
                    }
                }
            }
            if (still) frame(step) else AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(250)) },
                label = "guide",
            ) { s -> frame(s) }
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(CAPTIONS[step]), style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center, modifier = Modifier.heightIn(min = 60.dp),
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

/** Mini-écran de téléphone : cadre arrondi et fond de l'écran. */
@Composable
private fun PhoneScreen(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.width(240.dp).height(150.dp).clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(3.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(12.dp),
    ) { content() }
}

/** Cercle qui s'élargit : le toucher. */
@Composable
private fun Touch(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier.size(36.dp).scale(0.5f + progress).graphicsLayer { alpha = 1f - progress }
            .border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
    )
}

/** Étape 1 : menu ⋮ de la fiche de l'application, puis « Autoriser les paramètres restreints ». */
@Composable
private fun RestrictedFrame(still: Boolean) {
    val t = loop("restricted", still, infiniteRepeatable(tween(2_400, easing = LinearEasing)))
    Box(Modifier.fillMaxWidth().height(126.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MoreVert, null, tint = MaterialTheme.colorScheme.onSurface)
                if (t < 0.3f) Touch(t / 0.3f)
            }
        }
        if (t >= 0.3f) Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.small,
            shadowElevation = 4.dp, modifier = Modifier.align(Alignment.TopEnd).padding(top = 30.dp),
        ) {
            Text(
                stringResource(R.string.guide_mock_restricted), style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}

/** Étape 2 : Accessibilité, puis Applications installées. */
@Composable
private fun SettingsFrame(still: Boolean) {
    val t = loop("settings", still, infiniteRepeatable(tween(2_400, easing = LinearEasing)))
    val first = t < 0.5f
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsRow(Icons.Filled.AccessibilityNew, stringResource(R.string.guide_mock_accessibility), active = first, touch = if (first) t / 0.5f else null)
        SettingsRow(Icons.Filled.Apps, stringResource(R.string.guide_mock_installed), active = !first, touch = if (!first) (t - 0.5f) / 0.5f else null)
    }
}

@Composable
private fun SettingsRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, touch: Float?) {
    Box(contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
        if (touch != null) Touch(touch, Modifier.padding(start = 140.dp))
    }
}

/** Étape 3 : l'interrupteur du service passe à activé, puis le bouton « Autoriser » de la confirmation. */
@Composable
private fun SwitchFrame(still: Boolean) {
    val t = loop("switch", still, infiniteRepeatable(tween(2_800, easing = LinearEasing)))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Box(contentAlignment = Alignment.Center) {
                Switch(checked = t > 0.35f, onCheckedChange = null)
                if (t < 0.35f) Touch(t / 0.35f)
            }
        }
        if (t > 0.6f) Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 24.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.action_allow), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary) }
            if (t < 0.85f) Touch((t - 0.6f) / 0.25f)
        }
    }
}

private const val STEPS = 3
private const val STEP_MS = 4_500L
private val CAPTIONS = listOf(R.string.guide_step_restricted, R.string.guide_step_menu, R.string.guide_step_enable)

/** Animation en boucle de 0 à 1 ; valeur fixe au repos (aperçus, captures d'écran). */
@Composable
private fun loop(label: String, still: Boolean, spec: InfiniteRepeatableSpec<Float>): Float =
    if (still) 0.5f else rememberInfiniteTransition(label = label).animateFloat(0f, 1f, spec, label = label).value
