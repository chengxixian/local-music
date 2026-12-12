// SPDX-License-Identifier: GPL-3.0-or-later
package com.localmusic.app

import com.localmusic.app.R
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CancellationException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Text
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import com.kyant.backdrop.backdrops.layerBackdrop
import com.liquidmiuix.glass.*
import com.liquidmiuix.theme.LiquidMotion
import com.liquidmiuix.theme.LiquidTheme
import com.localmusic.app.ui.*
import com.localmusic.audio.playback.PlaybackDiagnostics
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        askForPermissions()
        // 套用上次选择的界面语言（跟随系统时不设置）
    com.localmusic.app.data.LanguagePref.applyStored(this)

    // 套用上次选择的播放页风格（液态玻璃 / 波浪）。PlayerStyleState 是 Compose 可观察的，
    // 播放页那两个分支读它来分叉；只读偏好不写这里的话，冷启动会回到默认（玻璃）那套。
    com.localmusic.app.data.PlayerStyleState.load(this)
    com.localmusic.app.data.UiSettings.load(this)

    setContent { com.localmusic.app.ui.AppTheme { AppShell() } }

    // 自研 UAC 驱动的阶段 0 探针：先申请该 USB 设备权限（系统弹一次窗），
    // 拿到权限后再跑探针 —— 那时 claimInterface(force=true) 会给出决定性结论
    //（能否抢掉内核的 snd-usb-audio）。结果都打在 logcat 的 LMUsb 里。
    runCatching {
        com.localmusic.app.data.UsbAudioPermission.ensure(this) { granted ->
            android.util.Log.i("LMUsb", "USB 权限已授予 = $granted")
            com.localmusic.audio.playback.UsbAudioProbe.probe(this) { }
            // ⚠️ 不再"打开 App 就自动播放"。
            // 之前那样做，一旦数据有问题就是把大噪音直接送进 DAC（实测吓到用户，
            // 也可能伤耳朵/伤设备）。现在必须显式触发：
            //   adb shell am start -n com.localmusic.app/.MainActivity --ez usbtest true
            // ⚠️ 安全诊断通道（**完全不碰 USB / 不出声**）：
            //   把"最大且采样率被 DAC 支持的那个文件"解码成 32bit PCM 写到
            //   /sdcard/Download/lmflac/_pcm_dump.raw，供在电脑上逐字节比对。
            //   触发：adb shell am start -n com.localmusic.app/.MainActivity --ez pcmdump true
            if (intent?.getBooleanExtra("pcmdump", false) == true) runCatching {
                Thread {
                    runCatching {
                        val dirs = listOf(
                            "/storage/emulated/0/Download/lmflac",
                            "/storage/emulated/0/Music",
                        )
                        val exts = listOf(".flac", ".mp3", ".m4a", ".wav")
                        // 优先用**固定的测试文件**（由电脑推上来，文件名无空格）——
                        // 这样电脑侧的参考解码可以逐样本对齐，避开设备端文件名/通配的地狱。
                        val fixed = java.io.File("/storage/emulated/0/Download/_usbtest.flac")
                        val f = if (fixed.isFile && fixed.length() > 0) fixed else
                            dirs.map { java.io.File(it) }.filter { it.isDirectory }
                                .flatMap { d -> (d.listFiles() ?: emptyArray()).toList() }
                                .filter { it.isFile && it.length() > 3_000_000L && exts.any { e -> it.name.lowercase().endsWith(e) } }
                                .maxByOrNull { it.length() }
                        if (f == null) {
                            android.util.Log.i("LMUsb", "PCM导出：没找到文件")
                        } else {
                            val out = java.io.File("/storage/emulated/0/Download/lmflac/_pcm_dump.raw")
                            val n = java.io.FileOutputStream(out).use { os ->
                                android.util.Log.i("LMUsb", "PCM导出：开始 " + f.absolutePath)
                                val w = com.localmusic.audio.playback.UsbPcmDecoder.decodeTo(f.absolutePath, os)
                                w
                            }
                            android.util.Log.i("LMUsb", "PCM导出：完成 $n 字节 -> ${out.absolutePath}")
                        }
                    }
                }.start()
            }
        }
    }
    }
    private fun askForPermissions() {
        // 曲库只读用户通过系统目录选择器授权的文件夹（SAF），所以**不再申请**
        // READ_MEDIA_AUDIO —— 那是"读取整机媒体库"的权限，与现在的取用范围不符。
        // 仍然需要通知权限（前台播放通知）。
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }
}

/** 「问名字」请求：标题 + 初始值 + 确认回调。放进 state，由**浮层**渲染对话框。 */
private data class NamingRequest(val title: String, val initial: String, val onConfirm: (String) -> Unit)

/**
 * 问名字对话框（玻璃版）。
 *
 * 两个要点：
 *  1. 必须画在浮层：页面在采集层内，而滚轮/顶栏在浮层 —— 画在页面里会被滚轮盖住"确定/取消"。
 *  2. 玻璃与内容必须是兄弟（玻璃 Box 里不能有子内容），否则就是自引用 backdrop。
 */
@Composable
private fun NameDialogGlass(
    backdrop: com.kyant.backdrop.backdrops.LayerBackdrop?,
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial) }
    val scheme = MiuixTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f)).clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxWidth(0.86f)) {
            Box(
                Modifier.matchParentSize().liquidGlass(
                    backdrop = backdrop,
                    shape = RoundedCornerShape(24.dp),
                )
            )
            Column(Modifier.padding(20.dp)) {
                Text(title, style = MiuixTheme.textStyles.title3)
                Spacer(Modifier.height(12.dp))
                // 输入框本身也做成液态玻璃
                Box(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.matchParentSize().liquidGlass(
                            backdrop = backdrop,
                            shape = RoundedCornerShape(14.dp),
                        )
                    )
                    androidx.compose.foundation.text.BasicTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        textStyle = MiuixTheme.textStyles.body1.copy(color = scheme.onSurface),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(scheme.primary),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    androidx.compose.material3.TextButton(
                        onClick = onDismiss,
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                            contentColor = scheme.onSurfaceVariantSummary,
                        ),
                    ) { Text(stringResource(R.string.pl_cancel)) }
                    androidx.compose.material3.TextButton(
                        onClick = { onConfirm(text) },
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = scheme.primary),
                    ) { Text(stringResource(R.string.pl_confirm)) }
                }
            }
        }
    }
}

private enum class Page(@androidx.annotation.StringRes val titleRes: Int, val icon: ImageVector) {    Library(R.string.nav_library, Icons.Rounded.LibraryMusic),
    Playlists(R.string.nav_playlists, Icons.Rounded.QueueMusic),
    Favorites(R.string.nav_favorites, Icons.Rounded.Favorite),
    Settings(R.string.nav_settings, Icons.Rounded.Settings),
}

/** 滚轮单击切页的顺序（与 dock 从左到右一致：曲库 → 乐单 → 喜欢 → 设置）。 */
private fun nextPage(current: Page): Page = when (current) {
    Page.Library -> Page.Playlists
    Page.Playlists -> Page.Favorites
    Page.Favorites -> Page.Settings
    Page.Settings -> Page.Library
}

private val BarMargin = 16.dp
private val BarHeight = 60.dp
private val BarPressedScale = 1.04f
private val TopBarHeight = 56.dp
private val TopBarMargin = 8.dp

/**
 * 网易云音乐的下载目录。授权选择器（SAF）会**直接打开这一层**，
 * 省得在 DocumentsUI 的文件夹网格里翻半天；目录不存在时选择器自动回落到根目录。
 *
 * 注意 Download 根目录本身被系统禁止授权（"无法使用此文件夹"），
 * 所以只能授权它的子目录 —— 而 ncm 正好都在 netease/cloudmusic/Music 这层。
 */
private val NeteaseTreeUri: Uri = Uri.parse(
    "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fnetease%2Fcloudmusic%2FMusic"
)

/**
 * 选导出位置时，把选择器直接开到 Download 这一层：用户在这里点「新建文件夹」建一个
 * （Download 根目录本身不允许授权，必须进到子目录里）。
 */
private val ExportInitialUri: Uri = Uri.parse(
    "content://com.android.externalstorage.documents/document/primary%3ADownload"
)

/**
 * 采集层 / 玻璃层结构**必须照抄** liquid-miuix 的 AppShell —— 这是库的绘制顺序决定的：
 *
 * 1. 玻璃元素必须在采集层（`layerBackdrop`）**之外**。backdrop 默认 `onDraw = drawContent()`，
 *    挂在包含玻璃的祖先上会自引用 → 渲染树无限递归 → RenderThread 栈溢出闪退。
 * 2. 玻璃修饰符只能挂在**不含子内容**的 Box 上，内容层做它的**兄弟**，
 *    否则超出栏体的子元素会被裁掉。
 */
@Composable
private fun AppShell() {
    val context = LocalContext.current
    val app = context.applicationContext as LocalMusicApplication
    val library = app.library
    val player = app.player
    val prefs = remember { context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE) }

    val songs by library.songs.collectAsState()
    val status by library.status.collectAsState()
    val playback by player.state.collectAsState()
    val diagnostics by PlaybackDiagnostics.status.collectAsState()
    val eqState by com.localmusic.audio.playback.EqualizerController.state.collectAsState()
    // 我喜欢的音乐：DB 是一份，内存里缓存一份，改了之后 revision +1 → 这里重算
    val favoritesRevision by com.localmusic.app.data.FavoritesStore.revision.collectAsState()
    val favorites = remember(favoritesRevision, context) { com.localmusic.app.data.FavoritesStore.all(context) }
    // 乐单：同样 revision 驱动；`openPlaylist` 是当前打开的乐单（null = 乐单列表页）
    val playlistsRevision by com.localmusic.app.data.PlaylistStore.revision.collectAsState()
    val playlists = remember(playlistsRevision, context) { com.localmusic.app.data.PlaylistStore.all(context) }
    var openPlaylist by remember { mutableStateOf<com.localmusic.app.data.Playlist?>(null) }
    // "加入乐单"面板正在为哪首歌打开；以及"换乐单封面"正在等哪张图
    var pickerSong by remember { mutableStateOf<com.localmusic.app.data.Song?>(null) }
    var playlistCoverTarget by remember { mutableStateOf<Long?>(null) }

    var playerOpen by remember { mutableStateOf(false) }
    // ── 缩放转场（见 ui/Zoom.kt）──
    // 播放页：从被点的那张卡片 / 乐单里那一行 / 迷你播放条"长"出来，关闭时缩回**当前这首**所在的位置。
    // 乐单详情：从乐单卡片长出来。
    val playerZoom = remember { com.localmusic.app.ui.ZoomState() }
    val playlistZoom = remember { com.localmusic.app.ui.ZoomState() }
    var showQueue by remember { mutableStateOf(false) }
    // 点卡片的那一刻播放器还没切到新歌：转场用的封面与页面先按"被点的这首"来，播放器跟上后自动交还
    var zoomSong by remember { mutableStateOf<com.localmusic.app.data.Song?>(null) }
    val zoomDensity = androidx.compose.ui.platform.LocalDensity.current
    fun zoomSourceFor(key: String): com.localmusic.app.ui.ZoomSource {
        val (r, cr) = when {
            key == com.localmusic.app.ui.MiniZoomKey -> 24.dp to 14.dp
            key.startsWith("plrow:") -> 16.dp to 12.dp
            else -> 18.dp to 0.dp
        }
        return with(zoomDensity) { com.localmusic.app.ui.ZoomRegistry.source(key, r.toPx(), cr.toPx()) }
    }
    /** 这首歌此刻在屏幕上的"实体"：乐单详情里的那一行 > 曲库 / 喜欢里的卡片 > 迷你播放条。 */
    fun bestZoomKeyFor(uri: String?): String? {
        val screen = playerZoom.open.takeIf { it.width > 0f }
            ?: androidx.compose.ui.geometry.Rect(0f, 0f, 1e5f, 1e5f)
        val candidates = buildList {
            if (uri != null) {
                if (playlistZoom.restful) add("plrow:$uri")
                if (!playlistZoom.active) add(com.localmusic.app.ui.cardZoomKey(uri))
            }
            add(com.localmusic.app.ui.MiniZoomKey)
        }
        return candidates.firstOrNull { k ->
            com.localmusic.app.ui.ZoomRegistry.rectOf(k)?.visibleIn(screen) == true
        }
    }
    fun openPlayerFrom(key: String?) {
        playerZoom.source = key?.let { zoomSourceFor(it) }
        showQueue = false
        playerOpen = true
    }

    /**
     * 统一的"播这首歌"入口。
     *
     * DSD（.dsf/.dff）Media3 解不了，所以先把 1bit 码流抽成 176.4kHz/24bit PCM WAV（结果缓存），
     * 再把转好的那份交给播放链 —— 这样它也能继续走 USB bit-perfect。
     */
    val uiScope = rememberCoroutineScope()
    val playSong: (List<com.localmusic.app.data.Song>, com.localmusic.app.data.Song) -> Unit = play@{ list, song ->
        // ── 点的就是**当前这首**：不要重头再播 ──
        // 之前的代码无条件走 `player.play(list, song)`，而 PlayerConnection.play 会重建
        // 媒体项并 prepare → 正在听的歌被"从 0:00 重来"。用户明确要求：点当前这首不要重启。
        // 现在的语义：暂停中就继续播，正在播就什么都不做，两种都把播放页打开。
        if (song.uri == playback.id) {
            zoomSong = song
            openPlayerFrom(bestZoomKeyFor(song.uri))
            if (!playback.playing) player.toggle()
            return@play
        }

        // ── 点歌：界面只负责"播哪首"，声音走哪条路由由播放服务决定 ──────────────
        // 旧实现是：先 player.play()（被服务静音），再在这里开一个裸 Thread 调
        // UsbUac2Stream.playFile()。后果有三个，用户都能碰到：
        //  ① 暂停 / 拖动进度 / 下一首 / 自动续播 都不会停那条原生流 → DAC 继续放上一首；
        //  ② 「USB Bit-perfect」只是在设置里打开、并没有 DAC 时，界面这条路照样把
        //     ExoPlayer 静音了 → 进度条在走、一点声音没有；
        //  ③ DSD 分支被放在 bitPerfect 之后，开着直通点 .dsf 时用的是"先直通再判断"，
        //     永远走不到转码，直接交给 ExoPlayer 解 .dsf → 解码失败。
        // 现在直通通道由 PlaybackService.syncPassthrough() 跟随播放状态启动/停止，
        // 这里只剩两件事：DSD 先转码、然后交给播放器。
        if (!com.localmusic.app.data.Dsd.isDsd(song.uri)) {
            player.play(list, song)
            zoomSong = song
            openPlayerFrom(bestZoomKeyFor(song.uri))
            return@play
        }
        // DSD（.dsf/.dff）：Media3 解不了，必须先抽成 176.4kHz/24bit PCM WAV。
        // 转好的那份用它的 URI 播 —— 之后系统输出和 USB 直通都能直接用。
        android.widget.Toast.makeText(context, context.getString(R.string.toast_dsd_converting), android.widget.Toast.LENGTH_SHORT).show()
        uiScope.launch {
            val playable: java.io.File? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val uri = android.net.Uri.parse(song.uri)
                    val name = song.title.ifBlank { "dsd" }.take(40) +
                        if (song.uri.lowercase().endsWith(".dff")) ".dff" else ".dsf"
                    val src = com.localmusic.app.data.Dsd.copyToLocal(context, uri, name) ?: return@runCatching null
                    val info = com.localmusic.app.data.Dsd.probe(src) ?: return@runCatching null
                    val out = com.localmusic.app.data.Dsd.cacheFile(context, src)
                    if (out.isFile && out.length() > 0L) out
                    else if (com.localmusic.app.data.Dsd.convertToWav(src, out, info)) out
                    else null
                }.getOrNull()
            }
            if (playable == null) {
                android.widget.Toast.makeText(context, context.getString(R.string.toast_dsd_failed), android.widget.Toast.LENGTH_LONG).show()
            } else {
                // 规格必须换成"转码后的 PCM"：Song 的 sampleRate/bitDepth 会进 MediaItem extras，
                // 而 USB 直通正是按它去申请源规格的。不换的话会拿 DSD 的 2822400Hz/1bit 去申请，
                // 任何 DAC 都不可能支持，等于直通失效。
                val converted = song.copy(
                    uri = android.net.Uri.fromFile(playable).toString(),
                    format = "wav",
                    sampleRate = com.localmusic.app.data.Dsd.PCM_RATE,
                    bitDepth = 24,
                )
                player.play(list.map { if (it.uri == song.uri) converted else it }, converted)
                zoomSong = song
                openPlayerFrom(bestZoomKeyFor(song.uri))
            }
        }
    }
    // "问名字"对话框：必须画在**浮层**（滚轮在浮层、页面在采集层，画在页面里会被滚轮盖住按钮）
    var naming by remember { mutableStateOf<NamingRequest?>(null) }
    var showPlaylistMenu by remember { mutableStateOf(false) }
    val askName: (String, String, (String) -> Unit) -> Unit = { title, initial, confirm ->
        naming = NamingRequest(title, initial, confirm)
    }
    val scrapeStatus by com.localmusic.app.data.Scraper.status.collectAsState()
    val scrapeScope = rememberCoroutineScope()
    /** 正在跑的刮削任务（界面上要能"停止"）。 */
    var scrapeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    /** PC 有线音箱自己的状态流（不再和 USB / 睡眠定时器抢同一行诊断）。 */
    val pcSpeakerStatus by com.localmusic.audio.playback.PcWiredSpeakerServer.status.collectAsState()
    val updateState by com.localmusic.app.data.UpdateChecker.status.collectAsState()
    var autoScrape by remember { mutableStateOf(prefs.getBoolean("autoScrape", true)) }
    var scrapeCover by remember { mutableStateOf(prefs.getBoolean("scrapeCover", true)) }
    var scrapeLyrics by remember { mutableStateOf(prefs.getBoolean("scrapeLyrics", true)) }
    // 刮削是否使用网易云音乐源（非官方接口，默认开）
    var neteaseSource by remember { mutableStateOf(prefs.getBoolean("neteaseSource", true)) }
    var neteaseCookie by remember { mutableStateOf(prefs.getString("neteaseCookie", "") ?: "") }
    /** Cookie 输入的防抖落盘任务（见 onNeteaseCookie）。 */
    var cookieSaveJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var fadeDurationMs by remember { mutableLongStateOf(prefs.getLong("fadeDurationMs", 900L)) }
    var normalizeVolume by remember { mutableStateOf(prefs.getBoolean("normalizeVolume", true)) }
    var floatingLyrics by remember { mutableStateOf(prefs.getBoolean("floatingLyrics", false)) }
    var pcWiredSpeaker by remember { mutableStateOf(prefs.getBoolean("pcWiredSpeaker", false)) }
    var sleepTimerEnd by remember { mutableLongStateOf(prefs.getLong("sleepTimerEnd", 0L)) }
    // 睡眠定时器到点后，PlaybackService 会 pause 并把 `sleepTimerEnd` 偏好删掉；
    // 但这里的状态只是一次性的 remember 初值（`System.currentTimeMillis()` 也不是快照源），
    // 不主动刷就会永远显示「N 分钟后暂停」——以前就是这样。
    // 这里按到期时间挂一个协程：到点把状态清零，设置页立刻回到「未设置」。
    LaunchedEffect(sleepTimerEnd) {
        val remaining = sleepTimerEnd - System.currentTimeMillis()
        if (remaining > 0) kotlinx.coroutines.delay(remaining)
        if (sleepTimerEnd > 0L && sleepTimerEnd <= System.currentTimeMillis()) sleepTimerEnd = 0L
    }
    // 滚轮圆环的玻璃颜色：预设下标（-1 = 自定义）+ 色相/饱和度/透光率
    var tintState by remember {
        mutableStateOf(
            com.localmusic.app.ui.WheelTintState(
                index = prefs.getInt("wheelGlassTint", 0),
                hue = prefs.getFloat("wheelGlassHue", 215f),
                level = prefs.getFloat("wheelGlassLevel", 0.55f),
                sat = prefs.getFloat("wheelGlassSat", 0.62f),
            )
        )
    }
    fun saveTint(state: com.localmusic.app.ui.WheelTintState) {
        tintState = state
        prefs.edit()
            .putInt("wheelGlassTint", state.index)
            .putFloat("wheelGlassHue", state.hue)
            .putFloat("wheelGlassLevel", state.level)
            .putFloat("wheelGlassSat", state.sat)
            .apply()
    }

    var page by rememberSaveable { mutableStateOf(Page.Library) }
    // 搜索词提到顶层：输入框在顶栏（额头）里，曲库/喜欢两页共用它
    var searchQuery by remember { mutableStateOf("") }
    // 滚轮选中的下标（换页时归零）
    var wheelIndex by remember(page) { mutableStateOf(0) }
    // 播放页不再是 dock 里的一栏（用户觉得多余）：点歌 / 点迷你播放条才进播放页
    var showAbout by remember { mutableStateOf(false) }
    var showLanguage by remember { mutableStateOf(false) }
    // 设置页的滚动位置：放在 AnimatedContent 之外，切语言重建 Activity 后不会弹回顶部
    val settingsListState = androidx.compose.foundation.lazy.rememberLazyListState()
    var showEq by remember { mutableStateOf(false) }
    var bitPerfect by remember { mutableStateOf(prefs.getBoolean("bitPerfect", false)) }
    var autoNcm by remember { mutableStateOf(prefs.getBoolean("autoNcm", true)) }
    var trees by remember(status) { mutableStateOf(library.treeUris().toList()) }
    var exportLabel by remember { mutableStateOf(prefs.getString("exportLabel", null)) }
    // 首次打开（或还没选过导出位置）时，用玻璃弹窗让用户建/选一个文件夹。
    // 用状态初值而不是 LaunchedEffect：判定必须在**首次组合**就成立，晚一帧弹窗就会
    // 闪一下才出现（实测偶尔整帧不出现）。
    var showExportPrompt by remember { mutableStateOf(prefs.getString("exportTree", null) == null) }

    val backdrop = rememberGlassBackdrop()
    var barPressed by remember { mutableStateOf(false) }
    val barScale by animateFloatAsState(if (barPressed) BarPressedScale else 1f, LiquidMotion.press(), label = "barScale")

    val nowPlaying = remember(songs, playback.id) { songs.firstOrNull { it.uri == playback.id } }
    val songsByUri = remember(songs) { songs.associateBy { it.uri } }
    // 播放器跟上"被点的那首"后，转场的临时歌曲就交还给 nowPlaying
    LaunchedEffect(playback.id, zoomSong) {
        val z = zoomSong ?: return@LaunchedEffect
        if (playback.id == z.uri) zoomSong = null
        else { kotlinx.coroutines.delay(1500); zoomSong = null }   // DSD 转码后 uri 会变：兜底交还
    }
    LaunchedEffect(playerOpen) { if (!playerOpen) showQueue = false }
    // 共享封面：先同步取内存里卡片那张，取不到再去 IO 线程加载
    val sharedSong = zoomSong ?: nowPlaying
    val playerShared by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        sharedSong?.let { com.localmusic.app.ui.ArtworkStore.peek(it, 420)?.asImageBitmap() }, sharedSong?.uri,
    ) {
        val s = sharedSong ?: run { value = null; return@produceState }
        com.localmusic.app.ui.ArtworkStore.peek(s, 420)?.let { value = it.asImageBitmap(); return@produceState }
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            (com.localmusic.app.data.CoverStore.decode(context.applicationContext, s.uri, 420)
                ?: com.localmusic.app.ui.ArtworkStore.load(context.applicationContext, s, 420))?.asImageBitmap()
        }
    }
    // 乐单详情：关闭动画期间 openPlaylist 已经是 null，内容要靠"最后一次打开的那个"撑住
    var lastPlaylist by remember { mutableStateOf<com.localmusic.app.data.Playlist?>(null) }
    if (openPlaylist != null && openPlaylist?.id != lastPlaylist?.id) lastPlaylist = openPlaylist
    val livePlaylist = lastPlaylist?.let { lp -> playlists.firstOrNull { it.id == lp.id } ?: lp }
    val playlistListState = remember(lastPlaylist?.id) { androidx.compose.foundation.lazy.LazyListState() }
    var playlistUndo by remember { mutableStateOf<Triple<Long, com.localmusic.app.data.Song, List<String>>?>(null) }
    val playlistCover by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, livePlaylist?.id, livePlaylist?.cover, playlistsRevision) {
        val pl = livePlaylist ?: run { value = null; return@produceState }
        val first = com.localmusic.app.data.PlaylistStore.songIds(context, pl.id).firstNotNullOfOrNull { songsByUri[it] }
        if (pl.cover == null && first != null) {
            com.localmusic.app.ui.ArtworkStore.peek(first, 420)?.let { value = it.asImageBitmap(); return@produceState }
        }
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (pl.cover != null) {
                runCatching {
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(pl.cover, o)
                    var sample = 1
                    while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 720) sample *= 2
                    android.graphics.BitmapFactory.decodeFile(pl.cover, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }.getOrNull()
            } else first?.let { com.localmusic.app.ui.ArtworkStore.load(context.applicationContext, it, 420)?.asImageBitmap() }
        }
    }
    // 切 tab 时乐单详情直接收起（乐单卡片已不在屏幕上，没有地方可以"缩回去"）
    LaunchedEffect(page) { if (page != Page.Playlists) playlistZoom.snapClosed() }
    // dock 仅在播放页跟随封面（主界面用主题色）
    // dock 选中色：跟随当前歌曲封面（取不到则回落到主题色）

    // ── 滚轮导航：曲库/喜欢用过滤后的歌曲列表，设置用下面这张动作表 ──
    // 过滤上提到这里，是为了让"滚轮选中的下标"和页面真正显示的列表永远一致。
    fun matches(song: com.localmusic.app.data.Song): Boolean =
        searchQuery.isBlank() ||
            song.title.contains(searchQuery, true) ||
            song.artist.contains(searchQuery, true) ||
            song.album.contains(searchQuery, true)

    val libraryList = remember(songs, searchQuery) { songs.filter { matches(it) } }
    val favoriteList = remember(songs, favorites, searchQuery) {
        songs.filter { favorites.contains(it.uri) && matches(it) }
    }
    // 当前打开的乐单里的歌（按加入顺序；乐单里已不存在的歌自动忽略）
    val playlistSongs = remember(lastPlaylist, songs, playlistsRevision) {
        val pl = lastPlaylist ?: return@remember emptyList()
        val byUri = songs.associateBy { it.uri }
        com.localmusic.app.data.PlaylistStore.songIds(context, pl.id).mapNotNull { byUri[it] }
    }

    // 自动扫描：进入应用扫一次，之后每分钟复查一次。
    // 曲库**只扫用户在设置里选定的文件夹**（SAF 目录），不再扫整机媒体库；
    // SAF 目录没有系统级变更通知，所以靠这个周期扫描兜住"用户往文件夹里拷了新歌"。
    LaunchedEffect(Unit) {
        com.localmusic.app.data.Scraper.setNeteaseCookie(neteaseCookie)
        library.scan()
        while (true) { kotlinx.coroutines.delay(60_000); library.scan() }
    }
    LaunchedEffect(neteaseCookie) { com.localmusic.app.data.Scraper.setNeteaseCookie(neteaseCookie) }

    // 自动刮削：按批次慢慢补齐（每批 40 首，批间 3 分钟），关掉开关就完全不发请求。
    // 首次启动等 20 秒再开始，避免和扫描/首帧抢网络与 IO。
    LaunchedEffect(autoScrape, scrapeCover, scrapeLyrics) {
        if (!autoScrape) return@LaunchedEffect
        var first = true
        while (true) {
            kotlinx.coroutines.delay(if (first) 20_000 else 180_000)
            first = false
            if (com.localmusic.app.data.Scraper.status.value.running) continue
            val list = library.songs.value
            if (list.isEmpty()) continue
            com.localmusic.app.data.Scraper.scrape(context, list, scrapeCover, scrapeLyrics, limit = 40, wantNetease = neteaseSource)
        }
    }

    // 启动**不**自动检查更新：改成用户手动触发（关于页的「检查更新」）。
    // 这样既是用户要求的行为，也去掉了"应用自己联网检查/自我更新"这类商店禁项。
    // 需要恢复自动检查时，取消下面这段的注释即可。
    // LaunchedEffect(Unit) {
    //     kotlinx.coroutines.delay(3_000)
    //     com.localmusic.app.data.UpdateChecker.check(context, silent = true)
    // }

    // 网易云源自检：结果只写 logcat（标签 LMNetease）。手机 shell 没有网络出口，
    // 所以"能不能用"只能靠应用自己跑一遍来看。
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(5_000)
        runCatching { com.localmusic.app.data.Scraper.neteaseProbe() }
    }

    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            library.addTree(uri)
            trees = library.treeUris().toList()
            page = Page.Library
        }
    }

    // 导出位置：要读**和**写权限，而且写入的授权要持久化（下次启动还要能继续导出）。
    val pickExportFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val label = android.provider.DocumentsContract.getTreeDocumentId(uri).substringAfter(':')
            prefs.edit().putString("exportTree", uri.toString()).putString("exportLabel", label).apply()
            exportLabel = label
            // 导出的 FLAC 也要进曲库 → 把它加进被扫描的目录集合
            library.addTree(uri)
            trees = library.treeUris().toList()
            showExportPrompt = false
        }
    }

    val pickLrcFiles = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) scrapeScope.launch {
            // 结果分三类上报：导入成功 / 没匹配上歌 / 读不出来。
            // 以前只有一句「已导入 N 个」，用户不知道 N 为什么小。
            val r = com.localmusic.app.data.LrcImporter.importDetailed(context, songs, uris)
            val msg = buildString {
                append(context.getString(R.string.toast_lrc_imported, r.imported))
                if (r.unmatched > 0) append(context.getString(R.string.toast_lrc_unmatched, r.unmatched))
                if (r.failed > 0) append(context.getString(R.string.toast_lrc_failed, r.failed))
            }
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val createBackup = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            // 打包要读数据库 + 上千个文件：放在 IO 线程，主线程只更新一句提示。
            // 以前是同步跑在回调里 → 界面直接卡住（大库接近 ANR）。
            scrapeScope.launch {
                android.widget.Toast.makeText(context, "正在打包备份…", android.widget.Toast.LENGTH_SHORT).show()
                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.localmusic.app.data.BackupManager.export(context, uri)
                }
                android.widget.Toast.makeText(context, if (ok) "备份已导出" else "备份导出失败（目标不可写或数据库正忙）", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    val restoreBackup = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            // 恢复是两阶段的：这里只解包到私有暂存目录，真正的落盘在**下次启动**时
            // （BackupManager.applyPendingRestore）。旧实现直接覆盖正在使用的 library.db，
            // 会被 SQLite 连接反写回去，表现就是"提示恢复成功但什么都没变"。
            scrapeScope.launch {
                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.localmusic.app.data.BackupManager.restore(context, uri)
                }
                android.widget.Toast.makeText(
                    context,
                    if (ok) "备份已解包 · 完全退出并重新打开应用后生效" else "备份恢复失败（包不完整或不是本应用的备份）",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    // 用户自选封面：拿到图片后复制进应用目录（原图被删/权限失效也不怕）
    val coverScope = rememberCoroutineScope()
    val coverPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = nowPlaying
        if (uri != null && target != null) {
            coverScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.localmusic.app.data.CoverStore.set(context, target.uri, uri)
            }
        }
    }

    // 乐单封面：和歌曲封面一样复制进应用目录，原图被删也不怕
    val playlistCoverPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = playlistCoverTarget
        if (uri != null && target != null) {
            coverScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.localmusic.app.data.PlaylistStore.importCover(context, uri)?.let { path ->
                    com.localmusic.app.data.PlaylistStore.setCover(context, target, path)
                }
            }
        }
        playlistCoverTarget = null
    }

    // 返回键：先关播放页，再收均衡器面板
    BackHandler(enabled = showEq) { showEq = false }
    // 播放页 / 乐单详情的返回由各自的 ZoomHost 接管（预测性返回：页面跟着手势缩小）
    // 以前缺这三个：在「关于」页 / 语言弹窗 / 乐单菜单上按返回键会**直接退出 App**，
    // 因为没有任何 BackHandler 把系统返回事件接住。
    BackHandler(enabled = showPlaylistMenu) { showPlaylistMenu = false }
    BackHandler(enabled = showLanguage) { showLanguage = false }
    BackHandler(enabled = showAbout) { showAbout = false }
    BackHandler(enabled = pickerSong != null) { pickerSong = null }

    // 页签的预测性返回：不在「曲库」时，返回手势会先预览回到曲库（页面跟手缩小淡出），
    // 松手才真正切页；中途取消弹回原位。任一浮层开着时让位给浮层自己的返回逻辑。
    var backPreview by remember { mutableFloatStateOf(0f) }
    val pageBackBlocked = showEq || showPlaylistMenu || showLanguage || showAbout || pickerSong != null
    androidx.activity.compose.PredictiveBackHandler(enabled = page != Page.Library && !pageBackBlocked) { progress ->
        try {
            progress.collect { backPreview = it.progress.coerceIn(0f, 1f) }
            backPreview = 0f
            page = Page.Library
        } catch (e: kotlinx.coroutines.CancellationException) {
            backPreview = 0f
            throw e
        }
    }

    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
            // 正文默认色。Material3 的 Text 取的是 LocalContentColor，而它的默认值是**黑色**——
            // 我们大量文字放在 miuix Card 里（不是 material3 Surface，没人给它赋值），
            // 所以深色模式下会是黑字黑底。这里统一给成 miuix 的 onSurface：
            // 浅色主题=黑，深色主题=白，与主题同步。
            CompositionLocalProvider(LocalContentColor provides MiuixTheme.colorScheme.onSurface) {
            Scaffold(
                containerColor = Color.Transparent,
            ) { padding ->
                val ld = LocalLayoutDirection.current
                val contentPadding = PaddingValues(
                    start = padding.calculateStartPadding(ld),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(ld),
                    bottom = padding.calculateBottomPadding(),
                )
                // 页面内容的顶部留白 = 状态栏 + 玻璃顶栏高度。顶栏浮在内容之上，
                // 列表滚动时会从它下面穿过去（那正是玻璃能折射到的东西）。
                val pageTopPadding = contentPadding.calculateTopPadding() + TopBarHeight + TopBarMargin + 8.dp
                // 滚轮在设置页能做的事，顺序就是转动顺序；标题显示在中间键下方。
                // 放在这里是因为要用到上面定义的 SAF launcher（局部声明必须先于使用）。
                val wheelActions: List<Pair<Int, () -> Unit>> = listOf(
                    R.string.wheel_usb_bitperfect to { bitPerfect = !bitPerfect; prefs.edit().putBoolean("bitPerfect", bitPerfect).apply() },
                    R.string.settings_equalizer to { showEq = true },
                    R.string.settings_auto_convert2 to { autoNcm = !autoNcm; prefs.edit().putBoolean("autoNcm", autoNcm).apply() },
                    R.string.wheel_export to { pickExportFolder.launch(ExportInitialUri) },
                    R.string.set_add_folder to { pickFolder.launch(NeteaseTreeUri) },
                    R.string.settings_scrape to { autoScrape = !autoScrape; prefs.edit().putBoolean("autoScrape", autoScrape).apply() },
                    R.string.settings_scrape_cover to { scrapeCover = !scrapeCover; prefs.edit().putBoolean("scrapeCover", scrapeCover).apply() },
                    R.string.settings_scrape_lyrics to { scrapeLyrics = !scrapeLyrics; prefs.edit().putBoolean("scrapeLyrics", scrapeLyrics).apply() },
                    R.string.settings_scrape_now to {
                        scrapeScope.launch {
                            com.localmusic.app.data.Scraper.scrape(context, songs, scrapeCover, scrapeLyrics, limit = 400, wantNetease = neteaseSource)
                        }
                    },
                    R.string.settings_netease to { neteaseSource = !neteaseSource; prefs.edit().putBoolean("neteaseSource", neteaseSource).apply() },
                    R.string.settings_restore_covers to {
                        scrapeScope.launch {
                            val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.localmusic.app.data.CoverStore.restoreOriginals(context, songs)
                            }
                            android.widget.Toast.makeText(context, if (n > 0) context.getString(R.string.toast_restored_covers, n) else context.getString(R.string.toast_nothing_restore), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    R.string.wheel_tint to {
                        val next = if (tintState.index < 0) 0 else (tintState.index + 1) % com.localmusic.app.ui.WheelGlassTints.size
                        saveTint(tintState.copy(index = next))
                    },
                    R.string.wheel_clear_scraped to {
                        scrapeScope.launch {
                            val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.localmusic.app.data.CoverStore.clearScraped(context)
                            }
                            android.widget.Toast.makeText(context, context.getString(R.string.toast_cleared_scraped, n), android.widget.Toast.LENGTH_SHORT).show()
                            com.localmusic.app.data.Scraper.scrape(context, songs, true, false, limit = 400, wantNetease = neteaseSource)
                        }
                    },
                    R.string.settings_rescan to { library.scan() },
                )
                val wheelList = when (page) {
                    Page.Library -> libraryList
                    Page.Playlists -> playlistSongs
                    Page.Favorites -> favoriteList
                    Page.Settings -> emptyList()
                }
                // 每个乐单的第一首歌（没设自定义封面时，卡片/工具栏就用它的封面）
    val playlistFirstSongs = remember(playlists, songs) {
        val byUri = songs.associateBy { it.uri }
        playlists.associate { pl ->
            pl.id to com.localmusic.app.data.PlaylistStore.songIds(context, pl.id).firstNotNullOfOrNull { byUri[it] }
        }
    }

    val wheelCount = if (page == Page.Settings) wheelActions.size else wheelList.size
                val wheelCaption = if (page == Page.Settings) wheelActions.getOrNull(wheelIndex)?.first?.let { stringResource(it) }
                    else wheelList.getOrNull(wheelIndex)?.title
                Box(Modifier.fillMaxSize()) {
                    // ── 采集层：背景 + 全部页面内容（玻璃唯一能采样到的东西）──
                    Box(
                        Modifier.fillMaxSize().layerBackdrop(backdrop).graphicsLayer {
                            // 预测性返回预览：跟手缩到 96% 并淡出到 85%
                            val s = 1f - 0.04f * backPreview
                            scaleX = s
                            scaleY = s
                            alpha = 1f - 0.15f * backPreview
                        }
                    ) {
                        AppBackground()
                        val pageShiftPx = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.roundToPx() }
                        AnimatedContent(
                            targetState = page,
                            transitionSpec = {
                                val forward = targetState.ordinal > initialState.ordinal
                                // FlClash 式 fade-through：旧页 90ms 内先淡出，新页再淡入 + 0.92→1 放大，
                                // 两页不会同时半透明叠在一起（原来 260ms/200ms 交叉淡化时能看到两页重影）。
                                // 另叠 24dp 的同向位移保留"往左/往右"的方向感。
                                springPageThrough(slidePx = if (forward) pageShiftPx else -pageShiftPx)
                            },
                            label = "page",
                        ) { p ->
                            Box(Modifier.fillMaxSize()) {
                                when (p) {
                                    // 播放页不在这里渲染 —— 带玻璃的界面必须待在采集层之外，
                                    // 否则玻璃会采样"正在录制自己"的层 → 渲染树自引用 → RenderThread 栈溢出闪退。
                                    Page.Library -> LibraryPage(
                                        songs = libraryList, nowPlaying = playback.id,
                                        favorites = favorites,
                                        highlightIndex = if (page == Page.Library) wheelIndex else -1,
                                        favoritesOnly = false,
                                        filtering = searchQuery.isNotBlank(),
                                        onToggleFavorite = { song ->
                                            com.localmusic.app.data.FavoritesStore.set(context, song.uri, !favorites.contains(song.uri))
                                        },
                                        // 同理：队列用页面上显示的 libraryList（含搜索过滤），
                                        // 不传未过滤的 songs —— 否则"搜索结果里点歌 → 下一曲"
                                        // 会跑到搜索条件之外的歌上。
                                        onPlay = { song -> playSong(libraryList, song) },
                                        onAddToQueue = { song ->
                                            player.appendToQueue(listOf(song))
                                            android.widget.Toast.makeText(context, context.getString(R.string.toast_added_queue, song.title), android.widget.Toast.LENGTH_SHORT).show()
                                        },
                                        onAddToPlaylist = { song -> pickerSong = song },
                                        topPadding = pageTopPadding,
                                        // 空曲库时那个「选择音乐文件夹」按钮：拉起系统目录选择器
                                        onPickFolder = { pickFolder.launch(NeteaseTreeUri) },
                                    )
                                    Page.Favorites -> LibraryPage(
                                        songs = favoriteList, nowPlaying = playback.id,
                                        favorites = favorites,
                                        highlightIndex = if (page == Page.Favorites) wheelIndex else -1,
                                        favoritesOnly = true,
                                        filtering = searchQuery.isNotBlank(),
                                        onToggleFavorite = { song ->
                                            com.localmusic.app.data.FavoritesStore.set(context, song.uri, !favorites.contains(song.uri))
                                        },
                                        // ⚠️ 队列必须用**页面上显示的那个列表**（favoriteList），
                                        // 以前这里传的是 songs（全曲库）→ 在"喜欢"里点歌后按"下一曲"
                                        // 会跳到曲库里的歌（常常不是喜欢的歌）——用户实测就是这个现象。
                                        onPlay = { song -> playSong(favoriteList, song) },
                                        onAddToQueue = { song ->
                                            player.appendToQueue(listOf(song))
                                            android.widget.Toast.makeText(context, context.getString(R.string.toast_added_queue, song.title), android.widget.Toast.LENGTH_SHORT).show()
                                        },
                                        onAddToPlaylist = { song -> pickerSong = song },
                                        topPadding = pageTopPadding,
                                    )
                                    Page.Playlists -> {
                                        // 乐单列表一直在这里；详情页是盖在它上面的缩放转场（见下方 ZoomHost）
                                        run {
                                            PlaylistPage(
                                                playlists = playlists,
                                                firstSongs = playlistFirstSongs.filterValues { it != null }.mapValues { it.value!! },
                                                topPadding = pageTopPadding,
                                                onCreate = { name -> com.localmusic.app.data.PlaylistStore.create(context, name) },
                                                onOpen = { pl ->
                                                    playlistZoom.source = zoomSourceFor(com.localmusic.app.ui.playlistZoomKey(pl.id))
                                                    openPlaylist = pl
                                                },
                                                onAskName = askName,
                                            )
                                        }
                                    }
                                    Page.Settings -> SettingsPage(
                                        listState = settingsListState,
                                        status = status, bitPerfect = bitPerfect, autoNcm = autoNcm,
                                        diagnostics = diagnostics, trees = trees,
                                        exportLabel = exportLabel,
                                        eq = eqState,
                                        onOpenEq = { showEq = true },
                                        autoScrape = autoScrape,
                                        scrapeCover = scrapeCover,
                                        scrapeLyrics = scrapeLyrics,
                                        scrapeStatus = scrapeStatus,
                                        onAutoScrape = { autoScrape = it; prefs.edit().putBoolean("autoScrape", it).apply() },
                                        onScrapeCover = { scrapeCover = it; prefs.edit().putBoolean("scrapeCover", it).apply() },
                                        onScrapeLyrics = { scrapeLyrics = it; prefs.edit().putBoolean("scrapeLyrics", it).apply() },
                                        onScrapeNow = {
                                            // 记住这个 Job：刮削可能跑几分钟，界面上要能"停止"。
                                            scrapeJob = scrapeScope.launch {
                                                com.localmusic.app.data.Scraper.scrape(context, songs, scrapeCover, scrapeLyrics, limit = 400, wantNetease = neteaseSource)
                                            }
                                        },
                                        onScrapeCancel = { scrapeJob?.cancel() },
                                        onClearScrapedCovers = {
                                            scrapeScope.launch {
                                                val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    com.localmusic.app.data.CoverStore.clearScraped(context)
                                                }
                                                android.widget.Toast.makeText(
                                                    context,
                                                    context.getString(R.string.toast_cleared_scraped2, n),
                                                    android.widget.Toast.LENGTH_LONG,
                                                ).show()
                                                com.localmusic.app.data.Scraper.scrape(context, songs, true, false, limit = 400, wantNetease = neteaseSource)
                                            }
                                        },
                                        neteaseSource = neteaseSource,
                                        onNeteaseSource = { neteaseSource = it; prefs.edit().putBoolean("neteaseSource", it).apply() },
                                        onRestoreCovers = {
                                            scrapeScope.launch {
                                                val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    com.localmusic.app.data.CoverStore.restoreOriginals(context, songs)
                                                }
                                                android.widget.Toast.makeText(
                                                    context,
                                                    if (n > 0) context.getString(R.string.toast_restored_covers, n) else context.getString(R.string.toast_nothing_restore2),
                                                    android.widget.Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                        onBitPerfect = {
                                            bitPerfect = it
                                            prefs.edit().putBoolean("bitPerfect", it).apply()
                                            // 开关只**写偏好**，不在这里启动任何音频流：
                                            // 以前这里调 `UsbUac2Stream.playFile(context)`（没有指定曲目），
                                            // 会去 /sdcard 三个目录里挑一个最大的文件直接播进 DAC ——
                                            // 等于"打开开关就放一首用户没点过的歌"。现在由
                                            // PlaybackService 的偏好监听 → syncPassthrough() 接管：
                                            // 当前正在播的那首才走直通，没有 DAC 就继续走系统输出（有声）。
                                            if (it) {
                                                // DAC 可能是启动后才插上的：顺手把 USB 授权要一遍，
                                                // 免得直通开始后卡在"没有权限"。
                                                com.localmusic.app.data.UsbAudioPermission.ensure(context) { }
                                            } else {
                                                com.localmusic.audio.playback.UsbUac2Stream.stop()
                                            }
                                        },
                                        onAutoNcm = { autoNcm = it; prefs.edit().putBoolean("autoNcm", it).apply() },
                                        onPickTree = { pickFolder.launch(NeteaseTreeUri) },
                                        onPickExport = { pickExportFolder.launch(ExportInitialUri) },
                                        onRemoveTree = { library.removeTree(it); trees = library.treeUris().toList(); exportLabel = prefs.getString("exportLabel", null) },
                                        onScan = { library.scan() },
                                        onOpenAbout = { showAbout = true },
                                        onOpenLanguage = { showLanguage = true },
                                        onCancel = { library.cancel() },
                                        tintState = tintState,
                                        wheelIndex = wheelIndex,
                                        onGlassTint = { saveTint(it) },
                                        topPadding = pageTopPadding,
                                        playerStyle = com.localmusic.app.data.PlayerStyleState.current,
                                        onCyclePlayerStyle = { com.localmusic.app.data.PlayerStyleState.cycleAndWrite(context) },
                                        fadeDurationMs = fadeDurationMs,
                                        normalizeVolume = normalizeVolume,
                                        floatingLyrics = floatingLyrics,
                                        pcWiredSpeaker = pcWiredSpeaker,
                                        neteaseCookie = neteaseCookie,
                                        sleepTimerEnd = sleepTimerEnd,
                                        // 「音量标准化」这一行要显示**当前曲目**的真实增益，
                                        // 否则开关点了也看不出有没有生效（以前就是这么个死开关）。
                                        normalizeGainDb = nowPlaying?.replayGainDb,
                                        pcSpeakerStatus = pcSpeakerStatus,
                                        onFadeDuration = { value -> fadeDurationMs = value; prefs.edit().putLong("fadeDurationMs", value).apply() },
                                        onNormalizeVolume = { value -> normalizeVolume = value; prefs.edit().putBoolean("normalizeVolume", value).apply() },
                                        onFloatingLyrics = { value -> floatingLyrics = value; prefs.edit().putBoolean("floatingLyrics", value).apply() },
                                        onPcWiredSpeaker = { value -> pcWiredSpeaker = value; prefs.edit().putBoolean("pcWiredSpeaker", value).apply() },
                                        // Cookie 输入框：**每次按键只有输入法组词结束才落盘**，
                                        // 以前 onValueChange 里直接 apply()，敲 30 个字符就写 30 次磁盘。
                                        onNeteaseCookie = { value -> neteaseCookie = value; cookieSaveJob?.cancel(); cookieSaveJob = scrapeScope.launch { kotlinx.coroutines.delay(600); prefs.edit().putString("neteaseCookie", value).apply() } },
                                        onSleepTimer = { end -> sleepTimerEnd = end; prefs.edit().putLong("sleepTimerEnd", end).apply() },
                                        onImportLrc = { pickLrcFiles.launch(arrayOf("text/plain", "application/octet-stream", "text/*")) },
                                        onBackupExport = { createBackup.launch("local-music-backup.zip") },
                                        onBackupRestore = { restoreBackup.launch(arrayOf("application/zip", "application/octet-stream")) },
                                    )
                                }
                            }
                        }

                        // 播放页的背景：当前封面放大 + 高斯模糊（画在**采集层之内**，
                        // 这样播放页的玻璃折射到的就是这张封面，而不是背后的曲库页）
                        // ── 乐单详情：从乐单卡片放大出来（内容在采集层里，顶部玻璃栏才折射得到它）──
                        com.localmusic.app.ui.ZoomHost(
                            state = playlistZoom,
                            visible = openPlaylist != null && page == Page.Playlists,
                            fill = MiuixTheme.colorScheme.surface,
                            scrim = true,
                            backEnabled = !playerOpen && !showQueue && pickerSong == null && !showPlaylistMenu && naming == null,
                            onDismiss = { openPlaylist = null; showPlaylistMenu = false },
                            closingSource = {
                                lastPlaylist?.let { pl ->
                                    val key = com.localmusic.app.ui.playlistZoomKey(pl.id)
                                    if (com.localmusic.app.ui.ZoomRegistry.rectOf(key)?.visibleIn(playlistZoom.open) == true) zoomSourceFor(key) else null
                                }
                            },
                            sharedImage = { playlistCover },
                            sharedTargetRadius = with(zoomDensity) { 28.dp.toPx() },
                        ) {
                            livePlaylist?.let { pl ->
                                com.localmusic.app.ui.PlaylistDetailPage(
                                    playlist = pl,
                                    songs = playlistSongs,
                                    nowPlaying = playback.id,
                                    playing = playback.playing,
                                    favorites = favorites,
                                    cover = playlistCover,
                                    zoom = playlistZoom,
                                    listState = playlistListState,
                                    topInset = contentPadding.calculateTopPadding(),
                                    bottomInset = 230.dp,
                                    accent = MiuixTheme.colorScheme.primary,
                                    onPlay = { song -> playSong(playlistSongs, song) },
                                    onPlayAll = { playlistSongs.firstOrNull()?.let { player.play(playlistSongs, it, shuffle = false); zoomSong = it; openPlayerFrom(bestZoomKeyFor(it.uri)) } },
                                    onShuffleAll = { if (playlistSongs.isNotEmpty()) { val first = playlistSongs.random(); player.play(playlistSongs, first, shuffle = true); zoomSong = first; openPlayerFrom(bestZoomKeyFor(first.uri)) } },
                                    onToggleFavorite = { song -> com.localmusic.app.data.FavoritesStore.set(context, song.uri, !favorites.contains(song.uri)) },
                                    onAddToQueue = { song ->
                                        player.appendToQueue(listOf(song))
                                        android.widget.Toast.makeText(context, context.getString(R.string.toast_added_queue, song.title), android.widget.Toast.LENGTH_SHORT).show()
                                    },
                                    onReorder = { uris -> com.localmusic.app.data.PlaylistStore.reorder(context, pl.id, uris) },
                                    onRemove = { song ->
                                        val before = playlistSongs.map { it.uri }
                                        com.localmusic.app.data.PlaylistStore.setSong(context, pl.id, song.uri, false)
                                        playlistUndo = Triple(pl.id, song, before)
                                    },
                                )
                            }
                        }

                        // 播放页的背景：裁成转场容器的形状、随进度填满（采集层之内，玻璃才折射得到）
                        if (playerZoom.active) {
                            PlayerBackdrop(
                                song = zoomSong ?: nowPlaying,
                                monochrome = com.localmusic.app.data.UiSettings.skin == com.localmusic.app.data.UiSkin.NOTHING,
                                modifier = Modifier.matchParentSize().zoomFill(playerZoom),
                            )
                        }

                        // 关于页：它是**独立一页**，不是浮在设置页上的弹层。
                        // 所以这里把设置内容整页盖掉（重画一次 App 背景），
                        // 玻璃卡片就浮在这页自己的背景上，背后不会透出设置列表。
                        if (showAbout) {
                            AppBackground()
                        }

                        // 注意：这里**不压暗背景**。用户要的是"周围亮、玻璃暗"——
                        // 压暗画在玻璃自己的 surfaceTint 上（见 ui/Glass.kt 的 DarkGlassTint），
                        // 背景保持原亮度，玻璃采样到的也就还是亮的页面，折射依然成立。
                    }

                    // ── 玻璃浮层：播放页 + 顶栏 + 迷你播放条 + dock，都在采集层之外 ──
                    Box(Modifier.fillMaxSize().padding(contentPadding)) {
                        // 乐单详情：顶部玻璃工具栏（浮层 → 真玻璃；同时这个状态收起滚轮）
                        livePlaylist?.let { opened ->
                            if (playlistZoom.active && !showAbout) {
                                com.localmusic.app.ui.PlaylistDetailBar(
                                    backdrop = backdrop,
                                    title = opened.name,
                                    listState = playlistListState,
                                    zoom = playlistZoom,
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(start = 12.dp, end = 12.dp, top = 8.dp)
                                        .fillMaxWidth(),
                                    onBack = { openPlaylist = null; showPlaylistMenu = false },
                                    onMenu = { showPlaylistMenu = true },
                                )
                                // 重命名 / 换封面 / 删除：收在一个按钮弹出的面板里
                                PopIn(visible = showPlaylistMenu) {
                                    PlaylistActionsSheet(
                                        backdrop = backdrop,
                                        playlist = opened,
                                        onRename = {
                                            showPlaylistMenu = false
                                            askName(context.getString(R.string.pl_rename), opened.name) { name ->
                                                com.localmusic.app.data.PlaylistStore.rename(context, opened.id, name)
                                            }
                                        },
                                        onChangeCover = {
                                            showPlaylistMenu = false
                                            playlistCoverTarget = opened.id
                                            playlistCoverPicker.launch(arrayOf("image/*"))
                                        },
                                        onDelete = {
                                            showPlaylistMenu = false
                                            com.localmusic.app.data.PlaylistStore.delete(context, opened.id)
                                            openPlaylist = null
                                        },
                                        onDismiss = { showPlaylistMenu = false },
                                    )
                                }
                            }
                        }
                        // 语言选择：液态玻璃弹窗（必须在浮层，设置页在采集层内）
                        PopIn(visible = showLanguage) {
                            LanguageDialog(
                                backdrop = backdrop,
                                currentTag = com.localmusic.app.data.LanguagePref.currentTag(context),
                                onPick = { tag -> com.localmusic.app.data.LanguagePref.set(context, tag); showLanguage = false },
                                onDismiss = { showLanguage = false },
                            )
                        }
                        // 关于页：独立页面（原本平铺在设置页里，现在只有一个入口）
                        // 进出用 fade-through（淡入 + 0.92→1 放大），和切页同一节拍
                        AnimatedVisibility(
                            visible = showAbout,
                            enter = fadeIn(tween(210, delayMillis = 60, easing = com.localmusic.app.ui.Motion.FadeThroughIn)) +
                                scaleIn(tween(270, delayMillis = 30, easing = com.localmusic.app.ui.Motion.FadeThroughIn), initialScale = 0.92f),
                            exit = fadeOut(tween(120, easing = com.localmusic.app.ui.Motion.FadeThroughOut)) +
                                scaleOut(tween(150, easing = com.localmusic.app.ui.Motion.FadeThroughOut), targetScale = 0.96f),
                        ) {
                            AboutPage(onBack = { showAbout = false })
                        }
                        // 设置里写的是「**在曲库页面**显示当前歌词行」，但这里以前没有页面判断：
                        // 乐单 / 喜欢 / 设置页也会浮出来，正好压在页面标题上（设置页第一张卡被挡）。
                        // 现在按文案只在曲库页显示。
                        if (floatingLyrics && page == Page.Library && !showAbout && !playerOpen && playback.id != null) {
                            FloatingLyricsOverlay(
                                backdrop = backdrop,
                                song = nowPlaying,
                                positionFlow = player.position,
                                onClick = { openPlayerFrom(null) },
                                modifier = Modifier.align(Alignment.TopCenter)
                                    .padding(start = 44.dp, end = 44.dp, top = TopBarMargin + TopBarHeight + 8.dp)
                                    .fillMaxWidth(),
                            )
                        }
                        // 问名字（新建 / 重命名乐单）：在浮层里，滚轮之上
                        PopInData(naming) { req ->
                            NameDialogGlass(
                                backdrop = backdrop,
                                title = req.title,
                                initial = req.initial,
                                onDismiss = { naming = null },
                                onConfirm = { name -> req.onConfirm(name); naming = null },
                            )
                        }
                        // 「加入乐单」面板（和喜欢一样：点一下即加/去，不需要确认）
                        PopInData(pickerSong) { song ->
                            val memberOf = remember(song.uri, playlistsRevision, context) {
                                com.localmusic.app.data.PlaylistStore.playlistsOf(context, song.uri)
                            }
                            AddToPlaylistSheet(
                                backdrop = backdrop,
                                song = song,
                                playlists = playlists,
                                memberOf = memberOf,
                                onToggle = { id, member ->
                                    com.localmusic.app.data.PlaylistStore.setSong(context, id, song.uri, member)
                                },
                                onCreate = { name ->
                                    val id = com.localmusic.app.data.PlaylistStore.create(context, name)
                                    if (id > 0) com.localmusic.app.data.PlaylistStore.setSong(context, id, song.uri, true)
                                },
                                onDismiss = { pickerSong = null },
                                onAskName = askName,
                            )
                        }
                        // 顶栏：乐单详情展开时随转场淡出（详情页有自己的玻璃栏）；播放页打开时同样淡出
                        if (!showAbout && !(playlistZoom.restful)) {
                            GlassTopBar(
                                backdrop = backdrop,
                                title = stringResource(page.titleRes),
                                // 曲库/喜欢：顶栏直接当搜索框；设置页还是标题
                                query = searchQuery,
                                onQueryChange = if (page == Page.Settings) null else { q -> searchQuery = q },
                                modifier = Modifier.align(Alignment.TopCenter)
                                    .padding(start = BarMargin, end = BarMargin, top = TopBarMargin)
                                    .fillMaxWidth()
                                    .height(TopBarHeight)
                                    .graphicsLayer {
                                        val a = if (playlistZoom.active) playlistZoom.progress.value.coerceIn(0f, 1f) else 0f
                                        val b = if (playerZoom.active) playerZoom.progress.value.coerceIn(0f, 1f) else 0f
                                        alpha = (1f - a) * (1f - b)
                                        translationY = -a * 12.dp.toPx()
                                    },
                            )
                        }
                        // 滚轮：转一圈选一项；单击中间键切页；双击中间键确认。
                        // 先放在 dock 上方（确认可用后再去掉 dock、把它挪到 dock 的位置）。
                        if (!playerOpen && !playerZoom.active && !playlistZoom.active && !showAbout && !showLanguage && !showPlaylistMenu && naming == null && pickerSong == null && openPlaylist == null) {
                            ClickWheel(
                                backdrop = backdrop,
                                onTick = { dir ->
                                    wheelIndex = (wheelIndex + dir).coerceIn(0, (wheelCount - 1).coerceAtLeast(0))
                                },
                                onCenterTap = { page = nextPage(page); wheelIndex = 0 },
                                onCenterDoubleTap = {
                                    if (page == Page.Settings) {
                                        wheelActions.getOrNull(wheelIndex)?.second?.invoke()
                                    } else {
                                        wheelList.getOrNull(wheelIndex)?.let { song -> playSong(wheelList, song) }
                                    }
                                },
                                modifier = Modifier.align(Alignment.BottomEnd)
                                    .padding(end = BarMargin + 6.dp, bottom = BarMargin + BarHeight + 96.dp)
                                    .size(190.dp),
                                ringTint = tintState.color,
                            )
                        }
                        Column(
                            Modifier.align(Alignment.BottomCenter)
                                .padding(start = BarMargin, end = BarMargin, bottom = BarMargin)
                                .fillMaxWidth()
                                // 播放页展开时 dock / 迷你条随进度淡出（迷你条若是起点，则由转场容器"变成"它）
                                .graphicsLayer {
                                    alpha = 1f - (if (playerZoom.active) playerZoom.progress.value.coerceIn(0f, 1f) else 0f)
                                },
                        ) {
                            // 播放页本身就是播放界面，所以只在别的页面显示迷你播放条。
                            // 出现/消失用滑入滑出，而不是"啪"地出现。
                            AnimatedVisibility(
                                visible = playback.id != null && !showAbout,
                                // 入场用位移弹簧（有一点点回弹），退场加速滑出
                                enter = slideInVertically(com.localmusic.app.ui.Motion.travel(androidx.compose.ui.unit.IntOffset.VisibilityThreshold)) { it / 2 } +
                                    fadeIn(tween(220, easing = com.localmusic.app.ui.Motion.FadeThroughIn)),
                                exit = slideOutVertically(tween(200, easing = com.localmusic.app.ui.Motion.FadeThroughOut)) { it / 2 } +
                                    fadeOut(tween(160)),
                            ) {
                                Column {
                                    MiniPlayerBar(
                                        backdrop = backdrop, song = nowPlaying, player = playback,
                                        onToggle = { player.toggle() },
                                        onOpen = { openPlayerFrom(com.localmusic.app.ui.MiniZoomKey) },
                                        onQueue = { showQueue = true },
                                    )
                                    Spacer(Modifier.height(12.dp))
                                }
                            }
                            // 关于页 / 播放页：下面都不挂 dock（导航栏）。
                            // 播放页自己的控件已经占满底部，再叠一条导航栏只会挡住它 ——
                            // 用户要求"播放页去掉 dock，把按钮疏散"，所以这里也收起来。
                            // 迷你播放条留着 —— 它算播放控制，不算导航。
                            if (!showAbout) {
                                Box(
                                    // 设计说明（按设计规范修正）：dock 是**悬浮胶囊**，宜窄于内容宽度，
                                    // 且应比顶栏窄一档才有层次。
                                    // 我先前把它加宽到 0.90 是**把每项宽度算错了** —— 411dp 屏上
                                    // 0.78 已经约 73dp/项，点击区完全够，加宽反而丢掉了胶囊感。
                                    // 现取 0.72 且不超过 320dp：每项约 74dp，四周留白均衡。
                                    Modifier.align(Alignment.CenterHorizontally)
                                        .fillMaxWidth(0.72f)
                                        .widthIn(max = 320.dp)
                                        .height(BarHeight).graphicsLayer {
                                        scaleX = barScale; scaleY = barScale
                                    }
                                ) {
                                    // ① 玻璃底板：不含任何子内容。全 app 用同一档玻璃（库默认填充），不额外压暗。
                                    Box(
                                        Modifier.matchParentSize().liquidGlass(
                                            backdrop = backdrop,
                                            shape = RoundedCornerShape(50),
                                        )
                                    )
                                    // ② 内容层：与玻璃是兄弟
                                    GlassNavBarContent(
                                        items = Page.entries.map { it.icon to stringResource(it.titleRes) },
                                        selectedIndex = Page.entries.indexOf(page),
                                        selectedColor = null,
                                        onSelect = { page = Page.entries[it]; playerOpen = false; showQueue = false; showAbout = false; openPlaylist = null; showPlaylistMenu = false; pickerSong = null; naming = null },
                                        modifier = Modifier.matchParentSize(),
                                        backdrop = backdrop,
                                        contentHeight = BarHeight,
                                        onBarPressedChange = { barPressed = it },
                                    )
                                }
                            }
                            // 设计说明：Scaffold 的 contentPadding 只把内容抬到系统手势栏之上，
                            // 于是 dock **紧贴**手势栏、没有呼吸空间（悬浮感被压掉）。
                            // 这里补 14dp：dock 与手势栏之间形成明确的"悬浮层"间距。
                            Spacer(Modifier.height(14.dp))
                        }
                    }

                    // ── 播放页：缩放转场宿主（铺满整个窗口，状态栏也在容器里）──
                    val waveStyle = com.localmusic.app.data.PlayerStyleState.current == com.localmusic.app.data.PlayerStyle.WAVE
                    val pageSong = zoomSong ?: nowPlaying
                    CompositionLocalProvider(com.localmusic.app.ui.LocalPlayerZoom provides playerZoom) {
                        com.localmusic.app.ui.ZoomHost(
                            state = playerZoom,
                            visible = playerOpen,
                            scrim = true,
                            backEnabled = !showEq && !showQueue,
                            onDismiss = { playerOpen = false },
                            closingSource = { bestZoomKeyFor(nowPlaying?.uri)?.let { zoomSourceFor(it) } },
                            sharedImage = { playerShared },
                            sharedTargetRadius = with(zoomDensity) { (if (waveStyle) 22.dp else 34.dp).toPx() },
                        ) {
                            Box(Modifier.fillMaxSize().padding(contentPadding)) {
                                val isFavorite = pageSong != null && favorites.contains(pageSong.uri)
                                val onFavorite = {
                                    pageSong?.let { song ->
                                        com.localmusic.app.data.FavoritesStore.set(context, song.uri, !favorites.contains(song.uri))
                                    }
                                    Unit
                                }
                                if (waveStyle) {
                                    WavePlayerPage(
                                        backdrop = backdrop,
                                        song = pageSong,
                                        player = playback,
                                        favorite = isFavorite,
                                        topPadding = 8.dp,
                                        bottomPadding = BarMargin + 16.dp,
                                        positionFlow = player.position,
                                        onToggle = { player.toggle() },
                                        onNext = { player.next() },
                                        onPrev = { player.previous() },
                                        onSeek = { player.seek(it) },
                                        onShuffle = { player.shuffle() },
                                        onRepeat = { player.repeat() },
                                        onClose = { playerOpen = false },
                                        onFavorite = onFavorite,
                                        onChangeCover = { coverPicker.launch(arrayOf("image/*")) },
                                        onOpenEq = { showEq = true },
                                        onOpenQueue = { showQueue = true },
                                    )
                                } else {
                                    PlayerPage(
                                        backdrop = backdrop,
                                        song = pageSong,
                                        player = playback,
                                        favorite = isFavorite,
                                        topPadding = 8.dp,
                                        bottomPadding = BarMargin + 24.dp,
                                        positionFlow = player.position,
                                        onToggle = { player.toggle() },
                                        onNext = { player.next() },
                                        onPrev = { player.previous() },
                                        onSeek = { player.seek(it) },
                                        onShuffle = { player.shuffle() },
                                        onRepeat = { player.repeat() },
                                        onClose = { playerOpen = false },
                                        onFavorite = onFavorite,
                                        onChangeCover = { coverPicker.launch(arrayOf("image/*")) },
                                        onOpenEq = { showEq = true },
                                        onOpenQueue = { showQueue = true },
                                    )
                                }
                            }
                        }
                    }

                    // ── 播放队列编辑页（从播放页或迷你条打开）──
                    com.localmusic.app.ui.QueueSheet(
                        visible = showQueue,
                        queue = playback.queue,
                        playing = playback.playing,
                        shuffle = playback.shuffle,
                        repeat = playback.repeat,
                        songsByUri = songsByUri,
                        accent = if (com.localmusic.app.data.UiSettings.skin == com.localmusic.app.data.UiSkin.NOTHING) Color(0xFFE1191F) else MiuixTheme.colorScheme.primary,
                        onJump = { player.jumpTo(it) },
                        onMove = { from, to -> player.moveInQueue(from, to) },
                        onRemove = { player.removeFromQueue(it) },
                        onInsert = { i, song -> player.insertAt(i, song) },
                        onShuffle = { player.shuffle() },
                        onRepeat = { player.repeat() },
                        onClearOthers = { player.clearUpcoming() },
                        onDismiss = { showQueue = false },
                    )

                    // 乐单里移除歌曲后的「撤销」
                    com.localmusic.app.ui.UndoBar(
                        message = playlistUndo?.second?.title?.let { stringResource(R.string.pl_removed, it) },
                        actionLabel = stringResource(R.string.action_undo),
                        onAction = {
                            playlistUndo?.let { (id, song, before) ->
                                com.localmusic.app.data.PlaylistStore.setSong(context, id, song.uri, true)
                                com.localmusic.app.data.PlaylistStore.reorder(context, id, before)
                            }
                            playlistUndo = null
                        },
                        onTimeout = { playlistUndo = null },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(contentPadding)
                            .padding(start = 16.dp, end = 16.dp, bottom = BarHeight + BarMargin + 24.dp),
                    )

                    // ── 首次打开：选 FLAC 导出位置（玻璃浮层，和采集层同一个窗口，折射才成立）──
                    if (showExportPrompt) {
                        ExportFolderPrompt(
                            backdrop = backdrop,
                            onPick = { pickExportFolder.launch(ExportInitialUri) },
                            onDismiss = { showExportPrompt = false },
                        )
                    }

                    // 新版本提示（采集层之外的同窗口玻璃浮层）
                    updateState.update?.let { update ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            com.localmusic.app.ui.UpdatePrompt(
                                backdrop = backdrop,
                                update = update,
                                downloading = updateState.downloading,
                                progress = updateState.progress,
                                downloadedBytes = updateState.downloadedBytes,
                                totalBytes = updateState.totalBytes,
                                error = updateState.error,
                                onUpdate = {
                                    com.localmusic.app.data.UpdateChecker.startDownload(context, update) { apk ->
                                        com.localmusic.app.data.UpdateChecker.install(context, apk)
                                    }
                                },
                                onDismiss = { com.localmusic.app.data.UpdateChecker.dismiss() },
                            )
                        }
                    }

                    // 播放界面已经不在采集层里渲染（见上面的说明）。

                    // ── 均衡器：独立的液态玻璃面板（同窗口浮层，玻璃才折射得到东西）──
                    PopIn(visible = showEq) {
                        EqualizerSheet(
                            backdrop = backdrop,
                            eq = eqState,
                            presets = com.localmusic.audio.playback.EqualizerController.presetNames,
                            onEnabled = { com.localmusic.audio.playback.EqualizerController.setEnabled(it) },
                            onBand = { index, level -> com.localmusic.audio.playback.EqualizerController.setBand(index, level) },
                            onBass = { com.localmusic.audio.playback.EqualizerController.setBass(it) },
                            onLoudness = { com.localmusic.audio.playback.EqualizerController.setLoudness(it) },
                            onPreset = { com.localmusic.audio.playback.EqualizerController.applyPreset(it) },
                            onClose = { showEq = false },
                        )
                    }
                }
            }
            }
        }
    }
}
