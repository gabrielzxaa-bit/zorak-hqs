package com.example.ui.components

import android.annotation.SuppressLint
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.ui.theme.NewChaptersBadgeDarkBg
import com.example.ui.theme.NewChaptersBadgeDarkBorder
import com.example.ui.theme.NewChaptersBadgeDarkText
import com.example.ui.theme.NewChaptersBadgeLightBg
import com.example.ui.theme.NewChaptersBadgeLightBorder
import com.example.ui.theme.NewChaptersBadgeLightText
import java.io.File

@Composable
fun MangaCoverImage(
    coverUrl: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    headers: Map<String, String> = emptyMap(),
    contentScale: ContentScale = ContentScale.Crop,
    isAdult: Boolean = false,
    discreetMode: Boolean = false
) {
    val context = LocalContext.current
    val shouldObscure = isAdult && discreetMode
    val modelData: Any? = when {
        coverUrl.isBlank() -> null
        coverUrl.startsWith("/") -> File(coverUrl)
        else -> {
            ImageRequest.Builder(context)
                .data(coverUrl)
                .apply {
                    headers.forEach { (k, v) -> addHeader(k, v) }
                }
                .crossfade(true)
                .build()
        }
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.MenuBook,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.size(32.dp)
        )
        if (modelData != null) {
            if (shouldObscure && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AsyncImage(
                    model = modelData,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(16.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x5516100E)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = "Capa ocultada no modo discreto",
                        tint = Color(0xFFEFEBE9).copy(alpha = 0.78f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else if (shouldObscure) {
                // Mandatory fallback for API < 31 (Android 10/11): opaque frosted dark overlay so no image leaks
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xF516100E)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VisibilityOff,
                            contentDescription = "Capa ocultada no modo discreto",
                            tint = Color(0xFFD48C46),
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = "18+",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFFEFEBE9)
                        )
                    }
                }
            } else {
                AsyncImage(
                    model = modelData,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else if (shouldObscure) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF016100E)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.VisibilityOff,
                    contentDescription = "Capa ocultada no modo discreto",
                    tint = Color(0xFFD48C46),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun AdultContentBadge(modifier: Modifier = Modifier) {
    Surface(
        color = Color(0xD93E1B18),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, Color(0xFFE57373).copy(alpha = 0.65f)),
        modifier = modifier.testTag("adult_badge_18")
    ) {
        Text(
            text = "18+",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = Color(0xFFFFCDD2),
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
fun newChaptersAccentColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) NewChaptersBadgeDarkBg else NewChaptersBadgeLightBg
}

@Composable
fun NewChaptersBadge(
    count: Int,
    compact: Boolean = true,
    modifier: Modifier = Modifier
) {
    if (count <= 0) return
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bgColor = if (isDark) NewChaptersBadgeDarkBg else NewChaptersBadgeLightBg
    val textColor = if (isDark) NewChaptersBadgeDarkText else NewChaptersBadgeLightText
    val borderColor = if (isDark) {
        NewChaptersBadgeDarkBorder.copy(alpha = 0.88f)
    } else {
        NewChaptersBadgeLightBorder.copy(alpha = 0.92f)
    }
    val label = when {
        compact && count > 99 -> "+99"
        compact -> "+$count"
        count > 99 -> "+99 novos"
        count == 1 -> "1 novo"
        else -> "$count novos"
    }
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 3.dp,
        modifier = modifier.testTag("new_chapters_badge")
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
            color = textColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = if (compact) 7.dp else 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun MangaGridCard(
    title: String,
    coverUrl: String,
    sourceLabel: String,
    unreadCount: Int = 0,
    newChaptersCount: Int = 0,
    downloadedCount: Int = 0,
    readProgressLabel: String? = null,
    lastReadSubtitle: String? = null,
    readingStatus: com.example.data.local.ReadingStatus? = null,
    headers: Map<String, String> = emptyMap(),
    isAdult: Boolean = false,
    discreetMode: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasNewChapters = newChaptersCount > 0
    val cardBorder = if (hasNewChapters) {
        BorderStroke(1.5.dp, newChaptersAccentColor().copy(alpha = 0.88f))
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = cardBorder,
        elevation = CardDefaults.cardElevation(defaultElevation = if (hasNewChapters) 4.dp else 2.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.68f)
                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
            ) {
                MangaCoverImage(
                    coverUrl = coverUrl,
                    contentDescription = title,
                    headers = headers,
                    isAdult = isAdult,
                    discreetMode = discreetMode,
                    modifier = Modifier.fillMaxSize()
                )

                // Subtle bottom gradient for crisp cover depth
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0xCC16100E))
                            )
                        )
                )

                // Top-left Source Tag
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Top-right Copper/Caramel Unread & New Chapters Badge
                if (unreadCount > 0 || newChaptersCount > 0) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    ) {
                        if (newChaptersCount > 0) {
                            NewChaptersBadge(
                                count = newChaptersCount,
                                compact = true
                            )
                        }
                        if (unreadCount > 0 && unreadCount != newChaptersCount) {
                            Surface(
                                color = if (newChaptersCount > 0) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
                                } else {
                                    MaterialTheme.colorScheme.tertiary
                                },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (newChaptersCount > 0) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onTertiary
                                    },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                // Bottom-left 18+ badge for adult titles
                if (isAdult) {
                    AdultContentBadge(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp)
                    )
                }

                // Discreet reading status badge (does not overlap unread/new badges at top-right)
                if (readingStatus != null) {
                    ReadingStatusBadge(
                        status = readingStatus,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = if (isAdult) 38.dp else 6.dp, bottom = 6.dp)
                    )
                }

                // Bottom-right Offline downloaded count badge
                if (downloadedCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DownloadDone,
                                contentDescription = "Capítulos baixados",
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = downloadedCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!readProgressLabel.isNullOrBlank()) {
                    Text(
                        text = readProgressLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!lastReadSubtitle.isNullOrBlank()) {
                    Text(
                        text = lastReadSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun MangaListRow(
    title: String,
    coverUrl: String,
    sourceLabel: String,
    subtitle: String,
    unreadCount: Int = 0,
    newChaptersCount: Int = 0,
    downloadedCount: Int = 0,
    readProgressLabel: String? = null,
    readingStatus: com.example.data.local.ReadingStatus? = null,
    headers: Map<String, String> = emptyMap(),
    isAdult: Boolean = false,
    discreetMode: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasNewChapters = newChaptersCount > 0
    val rowBorder = if (hasNewChapters) {
        BorderStroke(1.5.dp, newChaptersAccentColor().copy(alpha = 0.88f))
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = rowBorder,
        elevation = CardDefaults.cardElevation(defaultElevation = if (hasNewChapters) 3.dp else 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MangaCoverImage(
                coverUrl = coverUrl,
                contentDescription = title,
                headers = headers,
                isAdult = isAdult,
                discreetMode = discreetMode,
                modifier = Modifier
                    .width(58.dp)
                    .height(82.dp)
                    .clip(MaterialTheme.shapes.small)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = sourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (isAdult) {
                        AdultContentBadge()
                    }
                    if (readingStatus != null) {
                        ReadingStatusBadge(status = readingStatus)
                    }
                    if (!readProgressLabel.isNullOrBlank()) {
                        Text(
                            text = readProgressLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    if (downloadedCount > 0) {
                        Text(
                            text = "$downloadedCount offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (unreadCount > 0 || newChaptersCount > 0) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (newChaptersCount > 0) {
                        NewChaptersBadge(
                            count = newChaptersCount,
                            compact = false
                        )
                    }
                    if (unreadCount > 0 && unreadCount != newChaptersCount) {
                        Surface(
                            color = if (newChaptersCount > 0) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (newChaptersCount > 0) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onTertiary
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SourceErrorCard(
    message: String,
    onRetry: () -> Unit,
    webViewUrl: String? = null,
    onOpenWebView: ((String) -> Unit)? = null,
    isAntiBotError: Boolean = false,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = "Erro de conexão",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = if (isAntiBotError) "Verificação anti-bot necessária" else "Não foi possível carregar",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (isAntiBotError && !webViewUrl.isNullOrBlank() && onOpenWebView != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = { onOpenWebView(webViewUrl) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier.testTag("error_webview_button")
                    ) {
                        Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Resolver no WebView")
                    }
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag("error_retry_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tentar novamente")
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onRetry,
                        modifier = Modifier.testTag("error_retry_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tentar novamente")
                    }
                    if (!webViewUrl.isNullOrBlank() && onOpenWebView != null) {
                        OutlinedButton(
                            onClick = { onOpenWebView(webViewUrl) },
                            modifier = Modifier.testTag("error_webview_button")
                        ) {
                            Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("WebView")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyStateBanner(
    title: String,
    subtitle: String,
    showArtwork: Boolean = false,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (showArtwork) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_bookshelf_1797438964290),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .aspectRatio(4f / 3f)
                    .clip(MaterialTheme.shapes.large)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (!primaryActionLabel.isNullOrBlank() && onPrimaryAction != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onPrimaryAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("empty_primary_action")
                ) {
                    Text(primaryActionLabel)
                }
                if (!secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null) {
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        modifier = Modifier.testTag("empty_secondary_action")
                    ) {
                        Text(secondaryActionLabel)
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewBypassDialog(
    url: String,
    userAgent: String,
    onDismiss: () -> Unit,
    onCompleted: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Verificação WebView",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = url,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = {
                            runCatching { CookieManager.getInstance().flush() }
                            onCompleted()
                        },
                        modifier = Modifier.testTag("webview_done_button")
                    ) {
                        Text("Recarregar")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fechar WebView",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.userAgentString = userAgent
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase()
                                    return scheme != "http" && scheme != "https"
                                }
                            }
                            if (url.startsWith("http://") || url.startsWith("https://")) {
                                loadUrl(url)
                            }
                        }
                    }
                )
            }
        }
    }
}
