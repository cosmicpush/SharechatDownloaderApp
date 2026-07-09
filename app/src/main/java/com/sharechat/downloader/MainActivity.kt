package com.sharechat.downloader

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    private val vm: DownloadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = extractSharedUrl(intent)
        setContent {
            var dark by rememberSaveable { mutableStateOf(false) }
            SharechatTheme(darkTheme = dark) {
                App(vm = vm, dark = dark, onDark = { dark = it }, initialSharedUrl = shared)
            }
        }
    }

    /**
     * Auto-paste hook. Android 10+ only lets us read the clipboard once the
     * window actually has input focus — which is HERE, not in ON_RESUME. This
     * fires whenever we return to the foreground (fresh open or from background).
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        vm.maybeAutoPaste(text)
    }

    /** Apply the user's chosen language (per-app locale) before views inflate. */
    override fun attachBaseContext(newBase: Context) {
        val lang = newBase
            .getSharedPreferences("sharechat_settings", Context.MODE_PRIVATE)
            .getString("lang", null)
        if (lang.isNullOrEmpty()) {
            super.attachBaseContext(newBase)
            return
        }
        val locale = Locale(lang)
        Locale.setDefault(locale)
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(locale)
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
        return Regex("https?://\\S*sharechat\\S*").find(text)?.value ?: text.takeIf { it.contains("sharechat") }
    }
}

@Composable
fun App(vm: DownloadViewModel, dark: Boolean, onDark: (Boolean) -> Unit, initialSharedUrl: String?) {
    val c = DsTheme.colors
    var tab by rememberSaveable { mutableStateOf("home") }

    LaunchedEffect(initialSharedUrl) {
        if (!initialSharedUrl.isNullOrBlank() && ShareChat.looksLikeLink(initialSharedUrl)) {
            tab = "home"
            vm.setUrlAndDetect(initialSharedUrl)
        }
    }

    // When auto-paste fires (from the Activity's onWindowFocusChanged), jump to Home.
    LaunchedEffect(vm.jumpToHome) {
        if (vm.jumpToHome) {
            tab = "home"
            vm.consumeJumpToHome()
        }
    }

    Box(Modifier.fillMaxSize().background(c.canvas)) {
        Box(Modifier.fillMaxSize().padding(bottom = 78.dp)) {
            when (tab) {
                "home" -> HomeScreen(vm)
                "library" -> LibraryScreen(vm)
                else -> SettingsScreen(vm, dark, onDark)
            }
        }
        BottomNav(
            tab = tab, onTab = { tab = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/* ============================================================ Home screen */
@Composable
fun HomeScreen(vm: DownloadViewModel) {
    val c = DsTheme.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pasteFromClipboard = {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        if (text.isNotBlank()) vm.setUrlAndDetect(text)  // normalize() cleans it
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hero()
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 0.dp)) {
            Spacer(Modifier.height(0.dp))
            Box(Modifier.padding(top = 0.dp).offsetHero()) {
                LinkInput(
                    value = vm.url,
                    onChange = vm::onUrlChange,
                    onPaste = pasteFromClipboard,
                    onClear = { vm.onUrlChange("") },
                    state = when {
                        vm.url.isNotEmpty() && !vm.isValidLink -> "error"
                        vm.isValidLink -> "valid"
                        else -> "default"
                    },
                )
            }

            if (vm.url.isNotEmpty() && !vm.isValidLink) {
                Row(Modifier.padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ErrorOutline, null, tint = c.danger, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.error_not_link), style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = c.danger))
                }
            }

            Spacer(Modifier.height(22.dp))

            when (vm.phase) {
                Phase.EMPTY, Phase.ERROR -> {
                    if (vm.isValidLink && vm.phase != Phase.ERROR) {
                        DetectPrompt(vm)
                    } else {
                        TypeChips()
                        Spacer(Modifier.height(20.dp))
                        HowItWorks()
                        if (vm.phase == Phase.ERROR) {
                            Spacer(Modifier.height(16.dp))
                            ErrorCard(vm.error ?: DlError.GENERIC)
                        }
                    }
                }
                Phase.DETECTING -> {
                    SectionLabel(stringResource(R.string.sec_reading))
                    SoftCard(radius = 20, elevation = 8) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProgressRing(0.15f, size = 48)
                            Spacer(Modifier.width(14.dp))
                            Text(stringResource(R.string.detecting), style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.textStrong))
                        }
                    }
                }
                Phase.DETECTED -> {
                    val d = vm.detected!!
                    SectionLabel(stringResource(R.string.sec_ready))
                    MediaCard(
                        type = d.type,
                        title = stringResource(R.string.media_title_fmt, labelFor(d.type)),
                        meta = "${labelFor(d.type)} · ${humanSize(d.sizeBytes)}",
                        thumbnail = d.thumbnail,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row {
                        SecondaryButton(stringResource(R.string.action_cancel), Icons.Rounded.Close, onClick = { vm.onUrlChange("") })
                        Spacer(Modifier.width(10.dp))
                        GradientButton(stringResource(R.string.action_download), Icons.Rounded.Download, modifier = Modifier.weight(1f), onClick = vm::download)
                    }
                }
                Phase.DOWNLOADING -> {
                    val d = vm.detected
                    SectionLabel(stringResource(R.string.sec_downloading))
                    SoftCard(radius = 20, elevation = 8) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ProgressRing(vm.progress, size = 62)
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.saving_to_gallery), style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.textStrong))
                                    Text(
                                        d?.let { "${labelFor(it.type)} · ${humanSize(it.sizeBytes)}" } ?: "",
                                        style = TextStyle(fontFamily = BodyFont, fontSize = 13.sp, color = c.textMuted),
                                    )
                                }
                                if (d != null) Badge(labelFor(d.type), hueFor(d.type))
                            }
                            Spacer(Modifier.height(16.dp))
                            ProgressLine(vm.progress, stringResource(R.string.fetching_quality))
                        }
                    }
                }
                Phase.DONE -> {
                    val saved = vm.lastSaved
                    SectionLabel(stringResource(R.string.sec_saved))
                    SoftCard(radius = 20, elevation = 8) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.size(68.dp).clip(CircleShape).background(c.successSoft),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Rounded.CheckCircle, null, tint = c.success, modifier = Modifier.size(38.dp)) }
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.download_complete), style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = c.textStrong))
                            Spacer(Modifier.height(4.dp))
                            Text(
                                saved?.let { stringResource(R.string.saved_suffix, it.meta) } ?: stringResource(R.string.saved_generic),
                                style = TextStyle(fontFamily = BodyFont, fontSize = 14.sp, color = c.textMuted),
                            )
                            Spacer(Modifier.height(18.dp))
                            Row(Modifier.fillMaxWidth()) {
                                GradientButton(stringResource(R.string.action_new), Icons.Rounded.Add, modifier = Modifier.weight(1f), onClick = { vm.onUrlChange("") })
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DetectPrompt(vm: DownloadViewModel) {
    Column {
        GradientButton(stringResource(R.string.action_detect), Icons.Rounded.Download, modifier = Modifier.fillMaxWidth(), onClick = vm::detect)
    }
}

@Composable
private fun Hero() {
    val c = DsTheme.colors
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
            .background(c.gradBrand),
    ) {
        Column(
            Modifier.statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 62.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Download, null, tint = c.brand, modifier = Modifier.size(22.dp)) }
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.app_name), style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White))
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.HelpOutline, stringResource(R.string.help), tint = Color.White, modifier = Modifier.size(22.dp)) }
            }
            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.hero_headline), style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 32.sp, letterSpacing = (-0.02).sp, color = Color.White))
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.hero_subtitle), style = TextStyle(fontFamily = BodyFont, fontSize = 14.sp, lineHeight = 21.sp, color = Color.White.copy(alpha = 0.92f)))
        }
    }
}

/** Lift the LinkInput up so it overlaps the hero (design shows -46px). */
private fun Modifier.offsetHero(): Modifier = this.padding(top = 0.dp).then(
    Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height - 46.dp.roundToPx().coerceAtMost(placeable.height)) {
            placeable.placeRelative(0, -46.dp.roundToPx())
        }
    },
)

@Composable
private fun TypeChips() {
    val c = DsTheme.colors
    val chips = listOf(
        Triple(stringResource(R.string.chip_images), Icons.Rounded.PhotoLibrary, c.hueSky),
        Triple(stringResource(R.string.chip_videos), Icons.Rounded.Movie, c.hueViolet),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        chips.forEach { (label, icon, hue) ->
            Row(
                Modifier.weight(1f).clip(CircleShape).background(c.surface).shadow(2.dp, CircleShape, clip = false)
                    .background(c.surface).padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = hue, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(label, style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = c.textBody))
            }
        }
    }
}

@Composable
private fun HowItWorks() {
    val c = DsTheme.colors
    val steps = listOf(
        Triple(stringResource(R.string.how_1_title), stringResource(R.string.how_1_body), Icons.Rounded.ContentPaste),
        Triple(stringResource(R.string.how_2_title), stringResource(R.string.how_2_body), Icons.Rounded.Download),
        Triple(stringResource(R.string.how_3_title), stringResource(R.string.how_3_body), Icons.Rounded.CheckCircle),
    )
    SoftCard(radius = 20, elevation = 4, padding = 18) {
        Column {
            Text(stringResource(R.string.how_title), style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = c.textStrong))
            Spacer(Modifier.height(14.dp))
            steps.forEachIndexed { i, (title, desc, icon) ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.brandTint),
                        contentAlignment = Alignment.Center,
                    ) { Icon(icon, null, tint = c.brandStrong, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${i + 1}. $title", style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.textStrong))
                        Text(desc, style = TextStyle(fontFamily = BodyFont, fontSize = 13.sp, lineHeight = 19.sp, color = c.textMuted))
                    }
                }
                if (i < steps.lastIndex) Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun ErrorCard(error: DlError) {
    val c = DsTheme.colors
    val res = when (error) {
        DlError.PRIVATE -> R.string.err_private
        DlError.NOT_FOUND -> R.string.err_not_found
        DlError.OFFLINE -> R.string.err_offline
        DlError.TIMEOUT -> R.string.err_timeout
        DlError.NOT_A_LINK -> R.string.error_not_link
        DlError.GENERIC -> R.string.err_generic
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.dangerSoft).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.ErrorOutline, null, tint = c.danger, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(res), style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = c.danger))
    }
}

/* ============================================================ Library */
@Composable
fun LibraryScreen(vm: DownloadViewModel) {
    val c = DsTheme.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Re-read from MediaStore whenever the tab is opened (catches external changes).
    LaunchedEffect(Unit) { vm.refreshLibrary() }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.background(c.surface).fillMaxWidth()) {
            Column(Modifier.statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)) {
                Text(stringResource(R.string.library_title), style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = c.textStrong))
                Text(stringResource(R.string.library_count, vm.library.size), style = TextStyle(fontFamily = BodyFont, fontSize = 13.sp, color = c.textMuted))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
        }
        if (vm.library.isEmpty()) {
            EmptyLibrary()
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(vm.library, key = { it.uri.toString() }) { item ->
                    MediaCard(
                        type = item.type, title = item.title, meta = item.meta,
                        compact = true, thumbnail = item.thumbnail,
                        modifier = Modifier.clickable { openMedia(ctx, item) },
                    )
                }
            }
        }
    }
}

/** Open a saved item in the system gallery / player via its MediaStore URI. */
private fun openMedia(ctx: android.content.Context, item: SavedItem) {
    val mime = when (item.type) {
        MediaType.VIDEO -> "video/*"; MediaType.IMAGE -> "image/*"; MediaType.AUDIO -> "audio/*"
    }
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(item.uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { ctx.startActivity(Intent.createChooser(view, ctx.getString(R.string.open_with)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun EmptyLibrary() {
    val c = DsTheme.colors
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(c.brandTint),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Inbox, null, tint = c.brandStrong, modifier = Modifier.size(34.dp)) }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.empty_title), style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = c.textStrong))
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.empty_body),
            style = TextStyle(fontFamily = BodyFont, fontSize = 14.sp, lineHeight = 21.sp, color = c.textMuted),
        )
    }
}

/* ============================================================ Settings */
@Composable
fun SettingsScreen(vm: DownloadViewModel, dark: Boolean, onDark: (Boolean) -> Unit) {
    val c = DsTheme.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.background(c.surface).fillMaxWidth()) {
            Column(Modifier.statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)) {
                Text(stringResource(R.string.settings_title), style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = c.textStrong))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
        }
        Column(Modifier.padding(20.dp)) {
            SoftCard(radius = 20, elevation = 4, padding = 8) {
                Column {
                    SettingRow(Icons.Rounded.ContentPaste, c.hueSky, stringResource(R.string.set_autopaste_title), stringResource(R.string.set_autopaste_sub)) {
                        DsSwitch(vm.autoPaste) { vm.updateAutoPaste(it) }
                    }
                    Divider()
                    SettingRow(Icons.Rounded.DarkMode, c.hueRose, stringResource(R.string.set_dark_title), stringResource(R.string.set_dark_sub)) {
                        DsSwitch(dark) { onDark(it) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            // Language selector — English / हिंदी. Applies immediately.
            LanguageCard(vm)
            Spacer(Modifier.height(16.dp))
            SoftCard(radius = 20, elevation = 4, padding = 8) {
                Column {
                    SettingRow(
                        Icons.Rounded.Folder, c.brand, stringResource(R.string.set_savelocation_title),
                        stringResource(R.string.set_savelocation_sub),
                        modifier = Modifier.clickable { openSaveFolder(ctx) },
                    ) { Chevron() }
                }
            }
            Spacer(Modifier.height(16.dp))
            // Clean-by-default reassurance — matches the "no watermark" promise.
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.successSoft).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.CheckCircle, null, tint = c.success, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.set_clean_banner),
                    style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = c.textBody),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                stringResource(R.string.app_version),
                modifier = Modifier.fillMaxWidth(),
                style = TextStyle(fontFamily = BodyFont, fontSize = 12.sp, color = c.textFaint),
            )
        }
    }
}

/** Language picker: English / हिंदी. Persists the choice and recreates the Activity to apply it. */
@Composable
private fun LanguageCard(vm: DownloadViewModel) {
    val c = DsTheme.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    SoftCard(radius = 20, elevation = 4, padding = 16) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.hueLime.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Language, null, tint = c.hueLime, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.set_language_title), style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.textStrong))
                    Text(stringResource(R.string.set_language_sub), style = TextStyle(fontFamily = BodyFont, fontSize = 13.sp, color = c.textMuted))
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LangPill(stringResource(R.string.lang_english), vm.language == "en") { setLanguage(ctx, vm, "en") }
                LangPill(stringResource(R.string.lang_hindi), vm.language == "hi") { setLanguage(ctx, vm, "hi") }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.LangPill(label: String, active: Boolean, onClick: () -> Unit) {
    val c = DsTheme.colors
    Box(
        Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
            .background(if (active) c.brand else c.surfaceTint)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = TextStyle(
                fontFamily = DisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                color = if (active) Color.White else c.textBody,
            ),
        )
    }
}

private fun setLanguage(ctx: android.content.Context, vm: DownloadViewModel, code: String) {
    if (vm.language == code) return
    vm.updateLanguage(code)
    (ctx as? android.app.Activity)?.recreate()
}

/** Open the device Files app at the Sharechat Downloads folder; toast the path if unavailable. */
private fun openSaveFolder(ctx: android.content.Context) {
    val dirUri = android.provider.DocumentsContract.buildDocumentUri(
        "com.android.externalstorage.documents", "primary:Movies/Sharechat Downloads",
    )
    val opened = runCatching {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(dirUri, android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        true
    }.getOrDefault(false)
    if (!opened) {
        android.widget.Toast.makeText(
            ctx,
            ctx.getString(R.string.toast_saved_path),
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }
}

@Composable
private fun SettingRow(icon: ImageVector, hue: Color, title: String, sub: String?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    val c = DsTheme.colors
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).padding(horizontal = 4.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(hue.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = hue, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.textStrong))
            if (sub != null) Text(sub, style = TextStyle(fontFamily = BodyFont, fontSize = 13.sp, color = c.textMuted))
        }
        trailing()
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(1.dp).background(DsTheme.colors.border))
}

@Composable
private fun Chevron() {
    Icon(Icons.Rounded.ChevronRight, null, tint = DsTheme.colors.textFaint, modifier = Modifier.size(20.dp))
}

@Composable
private fun DsSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = DsTheme.colors
    Switch(
        checked = checked, onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = c.brand,
            checkedBorderColor = c.brand,
            uncheckedThumbColor = Color.White,
            uncheckedTrackColor = c.borderStrong,
            uncheckedBorderColor = c.borderStrong,
        ),
    )
}

/* ============================================================ Buttons */
@Composable
fun GradientButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = DsTheme.colors
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier
            .height(52.dp)
            .shadow(10.dp, shape, clip = false, spotColor = Color(0x5906B39B), ambientColor = Color(0x3306B39B))
            .clip(shape)
            .background(c.gradBrand)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White))
    }
}

@Composable
fun SecondaryButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = DsTheme.colors
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier
            .height(52.dp)
            .clip(shape)
            .background(c.surfaceTint)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.textBody, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.textBody))
    }
}

/* ============================================================ Bottom nav */
@Composable
fun BottomNav(tab: String, onTab: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = DsTheme.colors
    val items = listOf(
        Triple("home", stringResource(R.string.nav_download), Icons.Rounded.Download),
        Triple("library", stringResource(R.string.nav_library), Icons.Rounded.PhotoLibrary),
        Triple("settings", stringResource(R.string.nav_settings), Icons.Rounded.Settings),
    )
    Box(
        modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .shadow(16.dp, RoundedCornerShape(24.dp), clip = false, spotColor = Color(0x1A203020))
                .clip(RoundedCornerShape(24.dp))
                .background(c.surface)
                .then(if (c.isDark) Modifier.border(1.dp, c.border, RoundedCornerShape(24.dp)) else Modifier)
                .padding(6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            items.forEach { (key, label, icon) ->
                val active = key == tab
                Row(
                    Modifier.weight(1f).clip(CircleShape)
                        .background(if (active) c.brandTint else Color.Transparent)
                        .clickable { onTab(key) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, label, tint = if (active) c.brandStrong else c.textFaint, modifier = Modifier.size(22.dp))
                    if (active) {
                        Spacer(Modifier.width(6.dp))
                        Text(label, maxLines = 1, overflow = TextOverflow.Clip, style = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.brandStrong))
                    }
                }
            }
        }
    }
}
