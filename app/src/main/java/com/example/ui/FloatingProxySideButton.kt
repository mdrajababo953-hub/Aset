package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.network.NetworkRouteMode
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.RoyalGold
import kotlin.math.roundToInt

/**
 * Compact, vertically draggable, edge-docked animated floating Proxy toggle pill.
 * Tapping toggles live between Super-Speed Direct Linux (OFF) and the user's Country Proxy (ON)
 * without stopping, pausing, or restarting the active Python script.
 */
@Composable
fun FloatingProxySideButton(
  routeMode: NetworkRouteMode,
  isSwapping: Boolean,
  isSessionRunning: Boolean,
  modifier: Modifier = Modifier,
  onToggleProxy: () -> Unit,
) {
  val isProxyOn = routeMode != NetworkRouteMode.DIRECT_ASIA
  val context = LocalContext.current
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current
  val insets = WindowInsets.safeDrawing.asPaddingValues()

  val primaryAccent by animateColorAsState(
    targetValue = when (routeMode) {
      NetworkRouteMode.DEVICE_BD_IP -> NeonEmerald
      NetworkRouteMode.CUSTOM_PROXY -> RoyalGold
      NetworkRouteMode.DIRECT_ASIA -> ElectricCyan
    },
    animationSpec = tween(320),
    label = "proxyBtnAccent",
  )

  val pillScale by animateFloatAsState(
    targetValue = if (isProxyOn) 1.04f else 1f,
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioMediumBouncy,
      stiffness = Spring.StiffnessMediumLow,
    ),
    label = "proxyBtnScale",
  )

  val infinite = rememberInfiniteTransition(label = "floatingProxyAnim")
  val sweepAngle by infinite.animateFloat(
    initialValue = 0f,
    targetValue = 360f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = if (isProxyOn) 1900 else 3600, easing = LinearEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "proxySweep",
  )
  val pulseAlpha by infinite.animateFloat(
    initialValue = if (isProxyOn) 0.28f else 0.10f,
    targetValue = if (isProxyOn) 0.85f else 0.34f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = if (isProxyOn) 900 else 1800, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "proxyPulse",
  )
  val haloExpand by infinite.animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "proxyHaloExpand",
  )

  var dockedRight by remember { mutableStateOf(true) }
  var verticalFraction by remember { mutableFloatStateOf(0.48f) }
  var dragOffsetX by remember { mutableFloatStateOf(0f) }

  val pillWidthDp = 56.dp
  val pillHeightDp = 64.dp
  val cdToggle = stringResource(R.string.cd_floating_proxy_toggle)

  BoxWithConstraints(
    modifier = modifier.fillMaxSize(),
  ) {
    val maxWidthPx = with(density) { maxWidth.toPx() }
    val maxHeightPx = with(density) { maxHeight.toPx() }
    val pillWPx = with(density) { pillWidthDp.toPx() }
    val pillHPx = with(density) { pillHeightDp.toPx() }
    val topInsetPx = with(density) { insets.calculateTopPadding().toPx() + 68.dp.toPx() }
    val bottomInsetPx = with(density) { insets.calculateBottomPadding().toPx() + 92.dp.toPx() }
    val sidePadPx = with(density) { 4.dp.toPx() }

    val minY = topInsetPx.coerceAtMost((maxHeightPx - pillHPx).coerceAtLeast(0f))
    val maxY = (maxHeightPx - pillHPx - bottomInsetPx).coerceAtLeast(minY)
    val anchorX = if (dockedRight) {
      (maxWidthPx - pillWPx - sidePadPx).coerceAtLeast(sidePadPx)
    } else {
      sidePadPx
    }
    val currentX by animateFloatAsState(
      targetValue = (anchorX + dragOffsetX).coerceIn(sidePadPx, (maxWidthPx - pillWPx - sidePadPx).coerceAtLeast(sidePadPx)),
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
      ),
      label = "proxyDockX",
    )
    val currentY = (minY + (maxY - minY) * verticalFraction).coerceIn(minY, maxY)

    val sweepBrush = remember(isProxyOn, routeMode) {
      Brush.sweepGradient(
        colors = if (isProxyOn) {
          listOf(
            NeonEmerald,
            RoyalGold,
            ElectricCyan,
            NeonMagenta,
            NeonEmerald,
          )
        } else {
          listOf(
            ElectricCyan.copy(alpha = 0.85f),
            Color(0xFF38BDF8).copy(alpha = 0.25f),
            ElectricCyan.copy(alpha = 0.9f),
          )
        },
      )
    }

    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier
        .offset { IntOffset(currentX.roundToInt(), currentY.roundToInt()) }
        .defaultMinSize(minWidth = pillWidthDp, minHeight = pillHeightDp)
        .graphicsLayer {
          scaleX = pillScale
          scaleY = pillScale
        }
        .pointerInput(maxWidthPx, minY, maxY) {
          detectDragGestures(
            onDragEnd = {
              val finalCenter = anchorX + dragOffsetX + pillWPx / 2f
              dockedRight = finalCenter >= maxWidthPx / 2f
              dragOffsetX = 0f
            },
            onDragCancel = {
              dragOffsetX = 0f
            },
            onDrag = { change, dragAmount ->
              change.consume()
              dragOffsetX = (dragOffsetX + dragAmount.x).coerceIn(-maxWidthPx * 0.45f, maxWidthPx * 0.45f)
              val span = (maxY - minY).coerceAtLeast(1f)
              verticalFraction = (verticalFraction + dragAmount.y / span).coerceIn(0f, 1f)
            },
          )
        }
        .drawBehind {
          val cornerPx = 18.dp.toPx()
          if (isProxyOn || isSessionRunning) {
            val rippleRadius = (size.minDimension * 0.48f) + (haloExpand * 8.dp.toPx())
            drawCircle(
              color = primaryAccent.copy(alpha = ((1f - haloExpand) * (if (isProxyOn) 0.42f else 0.18f)).coerceIn(0f, 0.5f)),
              radius = rippleRadius,
              style = Stroke(width = 1.6.dp.toPx()),
            )
          }
          rotate(degrees = sweepAngle, pivot = center) {
            drawRoundRect(
              brush = sweepBrush,
              cornerRadius = CornerRadius(cornerPx, cornerPx),
              style = Stroke(width = if (isProxyOn) 3.dp.toPx() else 1.8.dp.toPx(), cap = StrokeCap.Round),
              alpha = if (isProxyOn) 0.92f else 0.58f,
            )
          }
        }
        .clip(RoundedCornerShape(18.dp))
        .clickable(
          enabled = !isSwapping,
          role = Role.Switch,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            AppSoundEngine.playButtonClick(context)
            onToggleProxy()
          },
        )
        .semantics { contentDescription = cdToggle }
        .testTag("floating_proxy_toggle_btn"),
    ) {
      Surface(
        shape = RoundedCornerShape(17.dp),
        color = if (isProxyOn) Color(0xEC071915) else Color(0xE807101E),
        border = BorderStroke(1.dp, primaryAccent.copy(alpha = if (isProxyOn) 0.78f else 0.45f)),
        shadowElevation = if (isProxyOn) 14.dp else 8.dp,
        modifier = Modifier
          .size(width = 50.dp, height = 58.dp)
          .padding(1.dp),
      ) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .background(
              Brush.verticalGradient(
                colors = if (isProxyOn) {
                  listOf(
                    primaryAccent.copy(alpha = 0.24f),
                    Color(0xFF061512),
                  )
                } else {
                  listOf(
                    ElectricCyan.copy(alpha = 0.14f),
                    Color(0xFF050A14),
                  )
                },
              ),
            )
            .padding(horizontal = 4.dp, vertical = 5.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Canvas(modifier = Modifier.size(6.dp)) {
              drawCircle(
                color = primaryAccent.copy(alpha = pulseAlpha),
                radius = size.minDimension / 2f,
              )
            }
            Text(
              text = stringResource(R.string.floating_proxy_label),
              fontFamily = JetBrainsMonoFamily,
              fontSize = 7.2.sp,
              fontWeight = FontWeight.ExtraBold,
              letterSpacing = 0.4.sp,
              color = Color(0xFFE2E8F0),
              maxLines = 1,
            )
          }

          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .size(22.dp)
              .clip(CircleShape)
              .background(primaryAccent.copy(alpha = if (isProxyOn) 0.22f else 0.12f)),
          ) {
            if (isSwapping) {
              CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                strokeWidth = 1.8.dp,
                color = primaryAccent,
              )
            } else {
              Icon(
                imageVector = if (isProxyOn) AppIcons.Public else AppIcons.Bolt,
                contentDescription = null,
                tint = primaryAccent,
                modifier = Modifier.size(14.dp),
              )
            }
          }

          Surface(
            color = primaryAccent.copy(alpha = if (isProxyOn) 0.25f else 0.14f),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(0.6.dp, primaryAccent.copy(alpha = 0.65f)),
          ) {
            Text(
              text = if (isProxyOn) {
                routeMode.shortTag
              } else {
                stringResource(R.string.floating_proxy_off)
              },
              style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 7.4.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.4.sp,
              ),
              color = primaryAccent,
              maxLines = 1,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
          }
        }
      }
    }
  }
}
