package com.example.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Shader
import android.graphics.SweepGradient
import android.net.Uri
import android.os.Message
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.network.RailwayApiClient
import com.example.ui.theme.CyberViolet
import com.example.ui.theme.DeepGoldSurface
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ImperialGoldBright
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.OnRoyalGold
import com.example.ui.theme.RoyalGold
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalCrimson

private fun readClipboardText(context: Context): String {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
  val item = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return ""
  return item.coerceToText(context)?.toString()?.trim().orEmpty()
}

private fun copyErrorToClipboard(context: Context, message: String) {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
  cm.setPrimaryClip(ClipData.newPlainText("Railway Error", message))
}

private fun buildChromeCompatibleUserAgent(context: Context): String {
  val rawUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
  if (rawUa.isBlank()) {
    return "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
  }
  return rawUa
    .replace("; wv)", ")")
    .replace("; wv ", " ")
    .replace(Regex("""Version/\d+(?:\.\d+)*\s*"""), "")
    .replace(Regex("""\s{2,}"""), " ")
    .trim()
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureChromeCompatibleWebView(webView: WebView, chromeUa: String) {
  val cm = CookieManager.getInstance()
  cm.setAcceptCookie(true)
  cm.setAcceptThirdPartyCookies(webView, true)
  webView.settings.apply {
    javaScriptEnabled = true
    domStorageEnabled = true
    @Suppress("DEPRECATION")
    databaseEnabled = true
    loadsImagesAutomatically = true
    useWideViewPort = true
    loadWithOverviewMode = true
    setSupportZoom(true)
    builtInZoomControls = true
    displayZoomControls = false
    javaScriptCanOpenWindowsAutomatically = true
    setSupportMultipleWindows(true)
    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    userAgentString = chromeUa
    cacheMode = WebSettings.LOAD_DEFAULT
  }
}

@Composable
internal fun RailwayApiGateOverlay(
  ui: RailwayUiSnapshot,
  isAdmin: Boolean,
  neonEdgeBrush: Brush,
  rgbSweepBrush: Brush,
  rgbAngle: Float,
  onTokenChange: (String) -> Unit,
  onRunnerOverrideChange: (String) -> Unit,
  onToggleRunnerOverrideField: () -> Unit,
  onVerifyClick: () -> Unit,
  onCreateApiClick: () -> Unit,
  onAdminClick: () -> Unit,
  onAdminSkipGateClick: () -> Unit,
) {
  BackHandler(enabled = true) {}
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var showTokenText by remember { mutableStateOf(false) }

  DisposableEffect(lifecycleOwner, context) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME && !ui.busy && ui.tokenInput.isBlank()) {
        val clip = readClipboardText(context)
        if (isLikelyCapturedApiToken(clip)) {
          onTokenChange(clip)
        }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  val animatedRgbBorderBrush = remember(rgbAngle) {
    val palette = intArrayOf(
      SignalCrimson.toArgb(),
      SignalAmber.toArgb(),
      NeonEmerald.toArgb(),
      ElectricCyan.toArgb(),
      CyberViolet.toArgb(),
      NeonMagenta.toArgb(),
      SignalCrimson.toArgb(),
    )
    object : ShaderBrush() {
      override fun createShader(size: Size): Shader {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val sweep = SweepGradient(cx, cy, palette, null)
        sweep.setLocalMatrix(Matrix().apply { setRotate(rgbAngle, cx, cy) })
        return sweep
      }
    }
  }
  var emblemTapCount by remember { mutableIntStateOf(0) }
  var lastEmblemTapMs by remember { mutableLongStateOf(0L) }
  val emblemInteraction = remember { MutableInteractionSource() }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            Color(0xFF050812),
            Color(0xFF070C1A),
            Color(0xFF04060D),
          ),
        ),
      )
      .background(
        Brush.radialGradient(
          colors = listOf(ElectricCyan.copy(alpha = 0.14f), Color.Transparent),
          center = Offset(180f, 180f),
          radius = 900f,
        ),
      )
      .background(
        Brush.radialGradient(
          colors = listOf(CyberViolet.copy(alpha = 0.14f), Color.Transparent),
          center = Offset(900f, 1500f),
          radius = 980f,
        ),
      )
      .windowInsetsPadding(WindowInsets.safeDrawing)
      .imePadding()
      .testTag("railway_api_gate_overlay"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      // Top strip: Brand Pill (Admin button stays hidden; unlock via 5-tap emblem)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 390.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          color = ElectricCyan.copy(alpha = 0.12f),
          shape = RoundedCornerShape(999.dp),
          border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = AppIcons.CloudDone,
              contentDescription = null,
              tint = ElectricCyan,
              modifier = Modifier.size(14.dp),
            )
            Text(
              text = stringResource(R.string.app_name),
              style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp,
              ),
              color = Color(0xFFF1F5F9),
            )
          }
        }

        if (isAdmin) {
          Surface(
            onClick = onAdminSkipGateClick,
            shape = RoundedCornerShape(999.dp),
            color = RoyalGold.copy(alpha = 0.18f),
            border = BorderStroke(1.dp, RoyalGold.copy(alpha = 0.7f)),
            modifier = Modifier.testTag("gate_admin_terminal_button"),
          ) {
            Text(
              text = "Terminal",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = ImperialGoldBright,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      Box(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 390.dp)
          .drawBehind {
            val r = 22.dp.toPx()
            drawRoundRect(
              brush = animatedRgbBorderBrush,
              cornerRadius = CornerRadius(r, r),
              style = Stroke(width = 10.dp.toPx()),
              alpha = 0.22f,
            )
            drawRoundRect(
              brush = animatedRgbBorderBrush,
              cornerRadius = CornerRadius(r, r),
              style = Stroke(width = 4.5.dp.toPx()),
              alpha = 0.48f,
            )
          },
      ) {
        Surface(
          color = Color(0xFF0A101E),
          shape = RoundedCornerShape(22.dp),
          border = BorderStroke(2.dp, animatedRgbBorderBrush),
          shadowElevation = 22.dp,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .background(
                Brush.verticalGradient(
                  colors = listOf(
                    ElectricCyan.copy(alpha = 0.08f),
                    Color.Transparent,
                    CyberViolet.copy(alpha = 0.07f),
                  ),
                ),
              )
              .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp),
          ) {
            Surface(
              color = RoyalGold.copy(alpha = 0.14f),
              shape = RoundedCornerShape(999.dp),
              border = BorderStroke(1.dp, RoyalGold.copy(alpha = 0.55f)),
            ) {
              Text(
                text = stringResource(R.string.railway_gate_badge),
                style = MaterialTheme.typography.labelSmall.copy(
                  fontSize = 9.5.sp,
                  fontWeight = FontWeight.ExtraBold,
                  letterSpacing = 0.9.sp,
                ),
                color = ImperialGoldBright,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
              )
            }

            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .size(86.dp)
                .clickable(
                  interactionSource = emblemInteraction,
                  indication = null,
                ) {
                  val nowElapsed = SystemClock.elapsedRealtime()
                  emblemTapCount = if (nowElapsed - lastEmblemTapMs <= 1800L) emblemTapCount + 1 else 1
                  lastEmblemTapMs = nowElapsed
                  if (emblemTapCount >= 5) {
                    emblemTapCount = 0
                    lastEmblemTapMs = 0L
                    onAdminClick()
                  }
                }
                .testTag("gate_logo_secret_trigger")
                .drawBehind {
                  val r = size.minDimension / 2f - 3.dp.toPx()
                  rotate(degrees = rgbAngle, pivot = center) {
                    drawCircle(
                      brush = rgbSweepBrush,
                      radius = r,
                      style = Stroke(width = 3.dp.toPx()),
                      alpha = 0.78f,
                    )
                  }
                },
            ) {
              Image(
                painter = painterResource(R.drawable.img_a9x_emblem),
                contentDescription = "ARIYAN GLORY PRO Emblem",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                  .size(74.dp)
                  .clip(CircleShape)
                  .border(1.3.dp, ElectricCyan.copy(alpha = 0.6f), CircleShape),
              )
            }

            Text(
              text = stringResource(R.string.railway_gate_title),
              style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
              ),
              color = Color(0xFFF8FAFC),
              textAlign = TextAlign.Center,
            )

            Text(
              text = stringResource(R.string.railway_gate_subtitle),
              style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 16.sp),
              color = Color(0xFFB6C4DB),
              textAlign = TextAlign.Center,
            )

          OutlinedTextField(
            value = ui.tokenInput,
            onValueChange = onTokenChange,
            singleLine = true,
            enabled = !ui.busy,
            label = { Text(stringResource(R.string.railway_token_label), fontSize = 12.sp) },
            placeholder = {
              Text(
                stringResource(R.string.railway_token_hint),
                fontSize = 11.5.sp,
                color = Color(0xFF64748B),
              )
            },
            leadingIcon = {
              Icon(
                imageVector = AppIcons.Key,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(18.dp),
              )
            },
            trailingIcon = {
              Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                  onClick = {
                    val clip = readClipboardText(context)
                    if (clip.isNotBlank()) onTokenChange(clip)
                  },
                  modifier = Modifier.testTag("railway_gate_paste_button"),
                ) {
                  Icon(
                    imageVector = AppIcons.ContentPaste,
                    contentDescription = stringResource(R.string.cd_paste_token),
                    tint = NeonEmerald,
                    modifier = Modifier.size(18.dp),
                  )
                }
                IconButton(onClick = { showTokenText = !showTokenText }) {
                  Icon(
                    imageVector = if (showTokenText) AppIcons.VisibilityOff else AppIcons.Visibility,
                    contentDescription = "Toggle token visibility",
                    tint = Color(0xFF94A3B8),
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            },
            visualTransformation = if (showTokenText) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Ascii,
              imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onVerifyClick() }),
            textStyle = TextStyle(
              fontFamily = JetBrainsMonoFamily,
              fontSize = 12.5.sp,
              color = Color(0xFFF8FAFC),
            ),
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = ElectricCyan,
              unfocusedBorderColor = ElectricCyan.copy(alpha = 0.42f),
              focusedLabelColor = ElectricCyan,
              unfocusedLabelColor = Color(0xFF94A3B8),
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("railway_token_input"),
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
          ) {
            TextButton(
              onClick = onToggleRunnerOverrideField,
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
              modifier = Modifier.testTag("railway_toggle_runner_url_btn"),
            ) {
              Text(
                text = if (ui.showRunnerOverrideField) {
                  "Hide Custom Server URL"
                } else {
                  "Custom .up.railway.app URL (Optional)"
                },
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan,
              )
            }
          }

          AnimatedVisibility(visible = ui.showRunnerOverrideField) {
            OutlinedTextField(
              value = ui.runnerOverrideInput,
              onValueChange = onRunnerOverrideChange,
              singleLine = true,
              enabled = !ui.busy,
              label = { Text("Railway Runner Service URL", fontSize = 11.5.sp) },
              placeholder = {
                Text(
                  "https://your-service.up.railway.app",
                  fontSize = 11.sp,
                  color = Color(0xFF64748B),
                )
              },
              leadingIcon = {
                Icon(
                  imageVector = AppIcons.Link,
                  contentDescription = null,
                  tint = RoyalGold,
                  modifier = Modifier.size(18.dp),
                )
              },
              keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
              ),
              textStyle = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = Color(0xFFF8FAFC),
              ),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = RoyalGold,
                unfocusedBorderColor = RoyalGold.copy(alpha = 0.4f),
                focusedLabelColor = RoyalGold,
                unfocusedLabelColor = Color(0xFF94A3B8),
              ),
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("railway_runner_url_input"),
            )
          }

          AnimatedVisibility(visible = !ui.error.isNullOrBlank()) {
            var copiedError by remember(ui.error) { mutableStateOf(false) }
            Surface(
              color = SignalCrimson.copy(alpha = 0.14f),
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, SignalCrimson.copy(alpha = 0.55f)),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector = AppIcons.ErrorOutline,
                  contentDescription = null,
                  tint = SignalCrimson,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = ui.error.orEmpty(),
                  style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                  color = Color(0xFFFECDD3),
                  modifier = Modifier.weight(1f),
                )
                IconButton(
                  onClick = {
                    val errText = ui.error.orEmpty()
                    if (errText.isNotBlank()) {
                      copyErrorToClipboard(context, errText)
                      copiedError = true
                      Toast.makeText(context, "Error copied", Toast.LENGTH_SHORT).show()
                    }
                  },
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("railway_copy_error_button"),
                ) {
                  Icon(
                    imageVector = if (copiedError) Icons.Default.Check else AppIcons.ContentCopy,
                    contentDescription = "Copy error message",
                    tint = if (copiedError) NeonEmerald else Color(0xFFFECDD3),
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }

          Button(
            onClick = onVerifyClick,
            enabled = !ui.busy,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = ElectricCyan,
              contentColor = Color(0xFF03131A),
            ),
            modifier = Modifier
              .fillMaxWidth()
              .height(50.dp)
              .testTag("railway_verify_button"),
          ) {
            if (ui.busy) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.2.dp,
                color = Color(0xFF03131A),
              )
              Spacer(modifier = Modifier.width(8.dp))
            } else {
              Icon(
                imageVector = AppIcons.VerifiedUser,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
              text = stringResource(R.string.railway_verify_button),
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
            )
          }

          OutlinedButton(
            onClick = onCreateApiClick,
            enabled = !ui.busy,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.4.dp, RoyalGold.copy(alpha = 0.8f)),
            colors = ButtonDefaults.outlinedButtonColors(
              containerColor = RoyalGold.copy(alpha = 0.12f),
              contentColor = ImperialGoldBright,
            ),
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp)
              .testTag("railway_create_api_button"),
          ) {
            Icon(
              imageVector = AppIcons.Public,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = stringResource(R.string.railway_create_api_button),
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
            )
          }

            Surface(
              color = Color(0xFF0D1526),
              shape = RoundedCornerShape(10.dp),
              border = BorderStroke(0.9.dp, Color(0xFF1E293B)),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Text(
                  text = "Quick In-App Browser Setup:",
                  style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                  color = ImperialGoldBright,
                )
                Text(
                  text = "1. Tap \"Create API (In-App Browser)\" -> opens isolated browser inside this app.\n2. Sign in with your chosen account & tap \"Tokens\" to create + copy your API key.\n3. Token auto-detects or tap Paste & Verify to provision your Linux server!",
                  style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 14.5.sp),
                  color = Color(0xFF94A3B8),
                )
              }
            }
          }
        }
      }
      Spacer(modifier = Modifier.height(12.dp))
    }
  }
}

private val TOKEN_CANDIDATE_REGEX = Regex(
  """^(?:rw_[A-Za-z0-9._-]{16,128}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|rwt_[A-Za-z0-9._-]{16,128})$""",
)

private fun isLikelyCapturedApiToken(raw: String): Boolean {
  val clean = raw.trim()
  if (clean.contains("://") || clean.contains(" ") || clean.contains("\n")) return false
  return TOKEN_CANDIDATE_REGEX.matches(clean) ||
    (RailwayApiClient.isTokenFormatPlausible(clean) && clean.length in 24..140 && !clean.contains("."))
}

@Composable
internal fun RailwayOnboardingWebViewOverlay(
  ui: RailwayUiSnapshot,
  onTokenChange: (String) -> Unit,
  onToggleInlineApiBar: (Boolean) -> Unit,
  onSubmitTokenFromWebView: (String) -> Unit,
  onClose: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val loginUrl = remember(context) { RailwayApiClient.getLoginUrl(context) }
  val tokensUrl = remember(context) { RailwayApiClient.getTokensUrl(context) }
  val chromeUa = remember(context) { buildChromeCompatibleUserAgent(context) }

  var currentUrl by remember { mutableStateOf(loginUrl) }
  var pageProgress by remember { mutableIntStateOf(0) }
  var isLoading by remember { mutableStateOf(true) }
  var canGoBack by remember { mutableStateOf(false) }
  var statusBanner by remember { mutableStateOf("Isolated in-app browser ready — sign in to your own account.") }
  var lastSubmittedToken by remember { mutableStateOf("") }
  var mainWebView by remember { mutableStateOf<WebView?>(null) }
  var popupWebView by remember { mutableStateOf<WebView?>(null) }

  val handleCapturedToken: (String, Boolean) -> Unit = remember(onTokenChange, onSubmitTokenFromWebView) {
    { token, autoVerify ->
      val clean = token.trim()
      if (clean.isNotBlank() && isLikelyCapturedApiToken(clean)) {
        onTokenChange(clean)
        onToggleInlineApiBar(true)
        if (autoVerify && clean != lastSubmittedToken) {
          lastSubmittedToken = clean
          statusBanner = "API token detected — setting up your Linux server…"
          onSubmitTokenFromWebView(clean)
        } else {
          statusBanner = "API token captured — tap Verify & Setup Server."
        }
      }
    }
  }

  val resetFreshBrowserSession: () -> Unit = remember(loginUrl) {
    {
      try {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
          cm.flush()
          runCatching { WebStorage.getInstance().deleteAllData() }
          mainWebView?.clearHistory()
          mainWebView?.clearCache(true)
          mainWebView?.loadUrl(loginUrl)
          statusBanner = "Fresh clean browser session started — enter your login."
        }
      } catch (_: Throwable) {
      }
    }
  }

  BackHandler {
    val activePopup = popupWebView
    val wv = mainWebView
    when {
      activePopup != null && activePopup.canGoBack() -> activePopup.goBack()
      activePopup != null -> {
        runCatching {
          activePopup.stopLoading()
          activePopup.destroy()
        }
        popupWebView = null
      }
      wv != null && wv.canGoBack() -> wv.goBack()
      else -> onClose()
    }
  }

  DisposableEffect(context, lifecycleOwner) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
      val clip = readClipboardText(context)
      if (isLikelyCapturedApiToken(clip)) {
        handleCapturedToken(clip, true)
      }
    }
    val lifecycleObserver = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        mainWebView?.onResume()
        val clip = readClipboardText(context)
        if (isLikelyCapturedApiToken(clip) && ui.tokenInput.isBlank()) {
          handleCapturedToken(clip, clip != lastSubmittedToken)
        }
      } else if (event == Lifecycle.Event.ON_PAUSE) {
        mainWebView?.onPause()
      }
    }
    runCatching { cm?.addPrimaryClipChangedListener(clipListener) }
    lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
    onDispose {
      runCatching { cm?.removePrimaryClipChangedListener(clipListener) }
      lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
      runCatching {
        popupWebView?.stopLoading()
        popupWebView?.destroy()
      }
      popupWebView = null
      runCatching {
        mainWebView?.stopLoading()
        mainWebView?.destroy()
      }
      mainWebView = null
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF050812))
      .windowInsetsPadding(WindowInsets.safeDrawing)
      .imePadding()
      .testTag("railway_webview_overlay"),
  ) {
    // Top Header Bar
    Surface(
      color = Color(0xFF0B1222),
      border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
      shadowElevation = 8.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          IconButton(
            onClick = onClose,
            modifier = Modifier
              .size(48.dp)
              .testTag("railway_webview_close_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = stringResource(R.string.cd_railway_webview_close),
              tint = Color(0xFFF8FAFC),
            )
          }

          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.railway_webview_title),
              style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
              ),
              color = Color(0xFFF8FAFC),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = runCatching { Uri.parse(currentUrl).host }.getOrNull().orEmpty().ifBlank { "Isolated Session" },
              fontFamily = JetBrainsMonoFamily,
              fontSize = 10.sp,
              color = NeonEmerald,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          Button(
            onClick = {
              mainWebView?.loadUrl(tokensUrl)
              statusBanner = "Create a new API token here, copy it, or tap Your API below."
            },
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = RoyalGold,
              contentColor = OnRoyalGold,
            ),
            modifier = Modifier
              .height(40.dp)
              .testTag("railway_account_created_button"),
          ) {
            Text(
              text = stringResource(R.string.railway_account_created_btn),
              style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
              ),
              maxLines = 1,
            )
          }

          Button(
            onClick = {
              val clip = readClipboardText(context)
              if (isLikelyCapturedApiToken(clip) && ui.tokenInput.isBlank()) {
                onTokenChange(clip)
              }
              onToggleInlineApiBar(!ui.showInlineApiBarInWebView)
            },
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = if (ui.showInlineApiBarInWebView) NeonEmerald else ElectricCyan,
              contentColor = Color(0xFF03131A),
            ),
            modifier = Modifier
              .height(40.dp)
              .testTag("railway_your_api_button"),
          ) {
            Icon(
              imageVector = AppIcons.Key,
              contentDescription = null,
              modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = stringResource(R.string.railway_your_api_btn),
              style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
              ),
              maxLines = 1,
            )
          }
        }

        // Browser Mini-Navigation Strip
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF070C18))
            .padding(horizontal = 6.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          IconButton(
            onClick = { mainWebView?.takeIf { it.canGoBack() }?.goBack() },
            enabled = canGoBack,
            modifier = Modifier
              .size(48.dp)
              .testTag("railway_webview_back_button"),
          ) {
            Icon(
              imageVector = AppIcons.ArrowBack,
              contentDescription = "Back",
              tint = if (canGoBack) ElectricCyan else Color(0xFF475569),
              modifier = Modifier.size(18.dp),
            )
          }
          IconButton(
            onClick = { mainWebView?.reload() },
            modifier = Modifier
              .size(48.dp)
              .testTag("railway_webview_reload_button"),
          ) {
            Icon(
              imageVector = AppIcons.RestartAlt,
              contentDescription = "Reload page",
              tint = ElectricCyan,
              modifier = Modifier.size(18.dp),
            )
          }
          TextButton(
            onClick = {
              mainWebView?.loadUrl(loginUrl)
              statusBanner = "Sign in to Railway in this private in-app session."
            },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            modifier = Modifier.testTag("railway_webview_login_page_btn"),
          ) {
            Text(
              text = "Login",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = NeonEmerald,
            )
          }
          Text(
            text = statusBanner,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = Color(0xFF94A3B8),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          IconButton(
            onClick = resetFreshBrowserSession,
            modifier = Modifier
              .size(48.dp)
              .testTag("railway_webview_fresh_session_btn"),
          ) {
            Icon(
              imageVector = AppIcons.CleaningServices,
              contentDescription = "Reset clean session",
              tint = ImperialGoldBright,
              modifier = Modifier.size(17.dp),
            )
          }
        }

        if (isLoading && pageProgress in 1..99) {
          LinearProgressIndicator(
            progress = { pageProgress / 100f },
            color = NeonEmerald,
            trackColor = Color(0xFF101B33),
            modifier = Modifier
              .fillMaxWidth()
              .height(2.5.dp),
          )
        }
      }
    }

    // Embedded Chrome-Compatible WebView (+ OAuth Popup WebView Layer)
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    ) {
      AndroidView(
        factory = { ctx ->
          WebView(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.MATCH_PARENT,
            )
            configureChromeCompatibleWebView(this, chromeUa)
            addJavascriptInterface(
              object {
                @JavascriptInterface
                fun onCopiedText(txt: String?) {
                  val clean = txt.orEmpty().trim()
                  if (isLikelyCapturedApiToken(clean)) {
                    post { handleCapturedToken(clean, true) }
                  }
                }
              },
              "AriyanBridge",
            )
            webViewClient = object : WebViewClient() {
              override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme.orEmpty().lowercase()
                return scheme != "http" && scheme != "https"
              }

              override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                isLoading = true
                if (!url.isNullOrBlank()) currentUrl = url
                canGoBack = view?.canGoBack() == true
              }

              override fun onPageFinished(view: WebView?, url: String?) {
                isLoading = false
                if (!url.isNullOrBlank()) currentUrl = url
                canGoBack = view?.canGoBack() == true
                view?.evaluateJavascript(
                  """
                    (function(){
                      if(!window.__arCopyHook){
                        window.__arCopyHook=true;
                        document.addEventListener('copy',function(){
                          try{
                            var sel=String(window.getSelection()||'').trim();
                            if(sel&&window.AriyanBridge){window.AriyanBridge.onCopiedText(sel);}
                          }catch(e){}
                        });
                      }
                    })();
                  """.trimIndent(),
                  null,
                )
              }
            }
            webChromeClient = object : WebChromeClient() {
              override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pageProgress = newProgress
                isLoading = newProgress < 100
              }

              override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
              ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val child = WebView(ctx).apply {
                  layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                  )
                  configureChromeCompatibleWebView(this, chromeUa)
                  webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                      val scheme = req?.url?.scheme.orEmpty().lowercase()
                      return scheme != "http" && scheme != "https"
                    }
                  }
                  webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView?) {
                      popupWebView = null
                      runCatching { window?.destroy() }
                    }
                  }
                }
                popupWebView = child
                transport.webView = child
                resultMsg.sendToTarget()
                return true
              }

              override fun onCloseWindow(window: WebView?) {
                popupWebView = null
                runCatching { window?.destroy() }
              }
            }

            mainWebView = this
            // Start with an isolated clean session so pre-logged phone Gmail is never implicitly exposed
            val cm = CookieManager.getInstance()
            cm.removeAllCookies {
              cm.flush()
              runCatching { WebStorage.getInstance().deleteAllData() }
              loadUrl(loginUrl)
            }
          }
        },
        modifier = Modifier.fillMaxSize(),
      )

      val activePopup = popupWebView
      if (activePopup != null) {
        Surface(
          color = Color(0xFF050812),
          modifier = Modifier.fillMaxSize(),
        ) {
          Column(modifier = Modifier.fillMaxSize()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0B1222))
                .padding(horizontal = 10.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Account Sign-In Window",
                style = MaterialTheme.typography.labelLarge,
                color = ElectricCyan,
              )
              IconButton(
                onClick = {
                  runCatching {
                    activePopup.stopLoading()
                    activePopup.destroy()
                  }
                  popupWebView = null
                },
                modifier = Modifier.size(48.dp),
              ) {
                Icon(
                  imageVector = Icons.Default.Close,
                  contentDescription = "Close sign-in window",
                  tint = Color(0xFFF8FAFC),
                )
              }
            }
            AndroidView(
              factory = { activePopup },
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            )
          }
        }
      }
    }

    // Inline API Token Paste & Verify Bottom Dock
    AnimatedVisibility(
      visible = ui.showInlineApiBarInWebView || ui.tokenInput.isNotBlank(),
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      Surface(
        color = Color(0xFF0A1222),
        border = BorderStroke(1.2.dp, NeonEmerald.copy(alpha = 0.5f)),
        shadowElevation = 14.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = ui.tokenInput,
              onValueChange = onTokenChange,
              singleLine = true,
              label = { Text(stringResource(R.string.railway_token_label), fontSize = 11.5.sp) },
              placeholder = { Text(stringResource(R.string.railway_token_hint), fontSize = 11.5.sp) },
              trailingIcon = {
                IconButton(
                  onClick = {
                    val clip = readClipboardText(context)
                    if (clip.isNotBlank()) {
                      onTokenChange(clip)
                      statusBanner = "Token pasted from clipboard."
                    }
                  },
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("railway_webview_paste_button"),
                ) {
                  Icon(
                    imageVector = AppIcons.ContentPaste,
                    contentDescription = stringResource(R.string.cd_paste_token),
                    tint = NeonEmerald,
                    modifier = Modifier.size(18.dp),
                  )
                }
              },
              keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
              ),
              keyboardActions = KeyboardActions(onDone = { onSubmitTokenFromWebView(ui.tokenInput) }),
              textStyle = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.5.sp,
                color = Color(0xFFF8FAFC),
              ),
              colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = NeonEmerald,
                unfocusedBorderColor = ElectricCyan.copy(alpha = 0.45f),
              ),
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier
                .weight(1f)
                .testTag("railway_webview_token_input"),
            )
          }

          AnimatedVisibility(visible = !ui.error.isNullOrBlank()) {
            Text(
              text = ui.error.orEmpty(),
              style = MaterialTheme.typography.labelSmall,
              color = SignalCrimson,
            )
          }

          Button(
            onClick = { onSubmitTokenFromWebView(ui.tokenInput) },
            enabled = !ui.busy,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = NeonEmerald,
              contentColor = Color(0xFF03170E),
            ),
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp)
              .testTag("railway_webview_submit_btn"),
          ) {
            Icon(
              imageVector = Icons.Default.Check,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "Verify & Setup Server",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RailwayProvisioningOverlay(
  ui: RailwayUiSnapshot,
  neonEdgeBrush: Brush,
  rgbSweepBrush: Brush,
  rgbAngle: Float,
  onCancelSetup: () -> Unit,
) {
  BackHandler(enabled = true) {}

  val animatedProgress by animateFloatAsState(
    targetValue = ui.setupProgress.coerceIn(0.05f, 1f),
    animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
    label = "railwayProvisioningProgress",
  )
  val pct = (animatedProgress * 100f).toInt().coerceIn(0, 100)

  val pulseTransition = rememberInfiniteTransition(label = "cloudBootPulse")
  val haloAlpha by pulseTransition.animateFloat(
    initialValue = 0.25f,
    targetValue = 0.72f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 1200, easing = LinearEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "haloAlpha",
  )

  val step1Done = animatedProgress >= 0.24f
  val step2Done = animatedProgress >= 0.34f
  val step3Done = animatedProgress >= 0.99f

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xF0040710))
      .background(
        Brush.radialGradient(
          colors = listOf(
            ElectricCyan.copy(alpha = 0.22f * haloAlpha),
            CyberViolet.copy(alpha = 0.14f),
            Color.Transparent,
          ),
          radius = 960f,
        ),
      )
      .windowInsetsPadding(WindowInsets.safeDrawing)
      .clickable(enabled = true, onClick = {})
      .padding(horizontal = 20.dp, vertical = 20.dp)
      .testTag("railway_provisioning_overlay"),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      color = Color(0xFF0A101E),
      shape = RoundedCornerShape(24.dp),
      border = BorderStroke(1.8.dp, neonEdgeBrush),
      shadowElevation = 24.dp,
      modifier = Modifier
        .fillMaxWidth()
        .widthIn(max = 430.dp),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(
            Brush.verticalGradient(
              colors = listOf(
                ElectricCyan.copy(alpha = 0.12f),
                Color.Transparent,
                DeepGoldSurface.copy(alpha = 0.18f),
              ),
            ),
          )
          .padding(horizontal = 20.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          color = NeonEmerald.copy(alpha = 0.15f),
          shape = RoundedCornerShape(999.dp),
          border = BorderStroke(1.dp, NeonEmerald.copy(alpha = 0.55f)),
        ) {
          Text(
            text = "RAILWAY CLOUD PROVISIONING",
            style = MaterialTheme.typography.labelSmall.copy(
              fontSize = 10.sp,
              fontWeight = FontWeight.ExtraBold,
              letterSpacing = 1.sp,
            ),
            color = NeonEmerald,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
          )
        }

        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .size(118.dp)
            .drawBehind {
              val outerR = size.minDimension / 2f - 3.dp.toPx()
              rotate(degrees = rgbAngle, pivot = center) {
                drawCircle(
                  brush = rgbSweepBrush,
                  radius = outerR,
                  style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round),
                  alpha = 0.85f,
                )
              }
            },
        ) {
          Image(
            painter = painterResource(R.drawable.img_a9x_emblem),
            contentDescription = "Cloud Engine Shield",
            contentScale = ContentScale.Crop,
            modifier = Modifier
              .size(100.dp)
              .clip(CircleShape)
              .border(1.5.dp, RoyalGold.copy(alpha = 0.7f), CircleShape),
          )
        }

        Text(
          text = stringResource(R.string.railway_setup_title),
          style = MaterialTheme.typography.titleMedium.copy(
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
          ),
          color = Color(0xFFF8FAFC),
          textAlign = TextAlign.Center,
        )

        Text(
          text = if (ui.accountLabel.isNotBlank()) {
            "Linked Account: ${ui.accountLabel}"
          } else {
            stringResource(R.string.railway_setup_subtitle)
          },
          style = MaterialTheme.typography.bodySmall.copy(lineHeight = 17.sp),
          color = Color(0xFFB6C4DB),
          textAlign = TextAlign.Center,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )

        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          ProvisionStepRow(label = "Authenticate Railway API Token", done = step1Done, active = !step1Done)
          ProvisionStepRow(label = "Link Cloud Runner Service", done = step2Done, active = step1Done && !step2Done)
          ProvisionStepRow(label = "Setup Cloud Python Modules & .A9X Shield", done = step3Done, active = step2Done && !step3Done)
        }

        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = ui.setupMessage.ifBlank { "Configuring cloud environment…" },
              fontFamily = JetBrainsMonoFamily,
              fontSize = 10.5.sp,
              color = ElectricCyan,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
              color = NeonEmerald.copy(alpha = 0.16f),
              shape = RoundedCornerShape(999.dp),
              border = BorderStroke(0.9.dp, NeonEmerald.copy(alpha = 0.6f)),
            ) {
              Text(
                text = "$pct%",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = NeonEmerald,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
              )
            }
          }

          LinearProgressIndicator(
            progress = { animatedProgress },
            color = NeonEmerald,
            trackColor = ElectricCyan.copy(alpha = 0.16f),
            modifier = Modifier
              .fillMaxWidth()
              .height(7.dp)
              .clip(RoundedCornerShape(999.dp)),
          )
        }

        if (ui.installedPackages.isNotEmpty()) {
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            ui.installedPackages.takeLast(8).forEach { pkg ->
              Surface(
                color = ElectricCyan.copy(alpha = 0.11f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(0.8.dp, ElectricCyan.copy(alpha = 0.42f)),
              ) {
                Text(
                  text = pkg,
                  fontFamily = JetBrainsMonoFamily,
                  fontSize = 9.5.sp,
                  color = ElectricCyan,
                  modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
              }
            }
          }
        }

        if (!step3Done) {
          TextButton(
            onClick = onCancelSetup,
            modifier = Modifier.testTag("railway_cancel_setup_button"),
          ) {
            Text(
              text = "Cancel Setup",
              style = MaterialTheme.typography.labelMedium,
              color = SignalAmber,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ProvisionStepRow(
  label: String,
  done: Boolean,
  active: Boolean,
) {
  val accent = when {
    done -> NeonEmerald
    active -> ElectricCyan
    else -> Color(0xFF475569)
  }
  Surface(
    color = accent.copy(alpha = if (done || active) 0.10f else 0.04f),
    shape = RoundedCornerShape(10.dp),
    border = BorderStroke(0.9.dp, accent.copy(alpha = if (done || active) 0.48f else 0.2f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (done) {
        Icon(
          imageVector = Icons.Default.Check,
          contentDescription = null,
          tint = NeonEmerald,
          modifier = Modifier.size(15.dp),
        )
      } else if (active) {
        CircularProgressIndicator(
          modifier = Modifier.size(14.dp),
          strokeWidth = 1.8.dp,
          color = ElectricCyan,
        )
      } else {
        Icon(
          imageVector = Icons.Default.Lock,
          contentDescription = null,
          tint = Color(0xFF475569),
          modifier = Modifier.size(14.dp),
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(
          fontWeight = if (done || active) FontWeight.Bold else FontWeight.Medium,
        ),
        color = if (done || active) Color(0xFFF1F5F9) else Color(0xFF64748B),
      )
    }
  }
}
