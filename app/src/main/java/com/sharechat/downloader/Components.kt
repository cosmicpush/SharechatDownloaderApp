package com.sharechat.downloader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* ---- media-hue helpers (video=violet, image=sky, audio=amber) ------------ */
@Composable
fun hueFor(type: MediaType): Color = when (type) {
    MediaType.VIDEO -> DsTheme.colors.hueViolet
    MediaType.IMAGE -> DsTheme.colors.hueSky
    MediaType.AUDIO -> DsTheme.colors.hueAmber
}

fun iconFor(type: MediaType): ImageVector = when (type) {
    MediaType.VIDEO -> Icons.Rounded.Movie
    MediaType.IMAGE -> Icons.Rounded.Image
    MediaType.AUDIO -> Icons.Rounded.MusicNote
}

@Composable
fun labelFor(type: MediaType): String = when (type) {
    MediaType.VIDEO -> stringResource(R.string.media_video)
    MediaType.IMAGE -> stringResource(R.string.media_image)
    MediaType.AUDIO -> stringResource(R.string.media_audio)
}

/* ---- Soft card: white surface, generous radius, pillowy shadow ----------- */
@Composable
fun SoftCard(
    modifier: Modifier = Modifier,
    radius: Int = 28,
    elevation: Int = 8,
    padding: Int = 20,
    content: @Composable () -> Unit,
) {
    val c = DsTheme.colors
    val shape = RoundedCornerShape(radius.dp)
    Box(
        modifier
            .fillMaxWidth()
            .shadow(elevation.dp, shape, clip = false, spotColor = Color(0x14203020), ambientColor = Color(0x14203020))
            .clip(shape)
            .background(c.surface)
            .then(if (c.isDark) Modifier.border(1.dp, c.border, shape) else Modifier)
            .padding(padding.dp),
    ) { content() }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(start = 4.dp, bottom = 10.dp),
        style = TextStyle(
            fontFamily = BodyFont, fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp, letterSpacing = 1.2.sp, color = DsTheme.colors.textMuted,
        ),
    )
}

/* ---- Badge (hue-tinted pill) --------------------------------------------- */
@Composable
fun Badge(text: String, hue: Color) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(hue.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, color = hue))
    }
}

/* ---- LinkInput: the hero paste field ------------------------------------- */
@Composable
fun LinkInput(
    value: String,
    onChange: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    state: String, // "default" | "valid" | "error"
    modifier: Modifier = Modifier,
) {
    val c = DsTheme.colors
    val shape = RoundedCornerShape(28.dp)
    val borderColor = when (state) {
        "valid" -> c.brand; "error" -> c.danger; else -> c.border
    }
    Row(
        modifier
            .fillMaxWidth()
            .shadow(10.dp, shape, clip = false, spotColor = Color(0x1A203020))
            .clip(shape)
            .background(c.surface)
            .border(1.5.dp, borderColor, shape)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Link, null, tint = c.textFaint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (value.isEmpty()) {
                Text(
                    stringResource(R.string.link_hint),
                    style = TextStyle(fontFamily = MonoFont, fontSize = 14.sp, color = c.textFaint),
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(fontFamily = MonoFont, fontSize = 14.sp, color = c.textStrong),
                cursorBrush = Brush.linearGradient(0f to c.brand, 1f to c.brand),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.width(8.dp))
        if (value.isEmpty()) {
            PasteButton(onPaste)
        } else {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(c.surfaceTint)
                    .clickable(onClick = onClear),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Close, "Clear", tint = c.textMuted, modifier = Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun PasteButton(onPaste: () -> Unit) {
    val c = DsTheme.colors
    Row(
        Modifier
            .clip(CircleShape)
            .background(c.brandTint)
            .clickable(onClick = onPaste)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.ContentPaste, null, tint = c.brandStrong, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(stringResource(R.string.action_paste), style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.brandStrong))
    }
}

/* ---- MediaCard: hue-coded downloadable media tile ------------------------ */
@Composable
fun MediaCard(
    type: MediaType,
    title: String,
    meta: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    thumbnail: androidx.compose.ui.graphics.ImageBitmap? = null,
) {
    val c = DsTheme.colors
    val hue = hueFor(type)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(if (compact) 4.dp else 8.dp, shape, clip = false, spotColor = Color(0x14203020))
            .clip(shape)
            .background(c.surface)
            .then(if (c.isDark) Modifier.border(1.dp, c.border, shape) else Modifier),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (compact) Modifier.aspectRatio(1f) else Modifier.height(160.dp))
                .background(
                    Brush.linearGradient(
                        0f to hue.copy(alpha = 0.24f), 1f to hue.copy(alpha = 0.08f),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            // Real poster thumbnail if we have it, else the hue placeholder.
            if (thumbnail != null) {
                androidx.compose.foundation.Image(
                    bitmap = thumbnail,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Play glyph overlay (video/audio only — an image needs no affordance).
            if (type != MediaType.IMAGE) {
                Box(
                    Modifier.size(if (compact) 40.dp else 52.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = if (thumbnail != null) 0.88f else 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (type == MediaType.VIDEO) Icons.Rounded.PlayArrow else Icons.Rounded.GraphicEq,
                        null, tint = hue, modifier = Modifier.size(26.dp),
                    )
                }
            } else if (thumbnail == null) {
                Box(
                    Modifier.size(if (compact) 40.dp else 46.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Image, null, tint = hue, modifier = Modifier.size(24.dp)) }
            }
            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.TopStart) {
                Badge(labelFor(type), hue)
            }
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.textStrong),
            )
            Spacer(Modifier.height(2.dp))
            Text(meta, style = TextStyle(fontFamily = BodyFont, fontSize = 12.sp, color = c.textMuted))
        }
    }
}

/* ---- Progress ring (circular %) ------------------------------------------ */
@Composable
fun ProgressRing(value: Float, size: Int = 62) {
    val c = DsTheme.colors
    val animated by animateFloatAsState(value, tween(360), label = "ring")
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val stroke = 6.dp.toPx()
            drawCircle(color = c.brandSoft, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            drawArc(
                brush = Brush.sweepGradient(listOf(Color(0xFF10C9AE), Color(0xFF049783), Color(0xFF10C9AE))),
                startAngle = -90f, sweepAngle = 360f * animated, useCenter = false,
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
        }
        Text(
            "${(animated * 100).toInt()}%",
            style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = c.brandStrong),
        )
    }
}

/* ---- Progress bar (linear) ----------------------------------------------- */
@Composable
fun ProgressLine(value: Float, label: String? = null) {
    val c = DsTheme.colors
    val animated by animateFloatAsState(value, tween(360), label = "bar")
    Column(Modifier.fillMaxWidth()) {
        if (label != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = TextStyle(fontFamily = BodyFont, fontSize = 13.sp, color = c.textMuted))
                Text("${(animated * 100).toInt()}%", style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.brandStrong))
            }
            Spacer(Modifier.height(8.dp))
        }
        Box(
            Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.brandSoft),
        ) {
            Box(
                Modifier.fillMaxWidth(animated).height(8.dp).clip(CircleShape)
                    .background(Brush.linearGradient(0f to Color(0xFF10C9AE), 1f to Color(0xFF049783))),
            )
        }
    }
}
