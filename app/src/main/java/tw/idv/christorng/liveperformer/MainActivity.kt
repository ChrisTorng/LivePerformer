package tw.idv.christorng.liveperformer

import android.os.Bundle
import android.net.Uri
import android.view.WindowManager
import android.os.Handler
import android.os.Looper
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.os.Build
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A performer can play without touching the display for minutes at a time.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enterImmersiveMode()
        // Android 15 enforces edge-to-edge; Compose applies the safe insets explicitly.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContent {
            val context = LocalContext.current
            val darkMode = isSystemInDarkTheme()
            val colors = remember(darkMode) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (darkMode) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                } else {
                    if (darkMode) darkColorScheme() else lightColorScheme()
                }
            }
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !darkMode
                bars.isAppearanceLightNavigationBars = !darkMode
            }
            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PerformerScreen()
                }
            }
        }
    }

    private fun enterImmersiveMode() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }
}

private fun loadBundledFont(context: Context): File {
    val dst = File(context.filesDir, "GeneralUser-GS.sf2")
    if (!dst.exists() || dst.length() < 10_000_000) {
        val temp = File(context.filesDir, "GeneralUser-GS.part")
        context.assets.open("GeneralUser-GS.sf2").use { source ->
            temp.outputStream().use { source.copyTo(it) }
        }
        if (!temp.renameTo(dst)) error("Cannot install bundled GM SoundFont")
    }
    return dst
}

private fun audioOutputName(device: AudioDeviceInfo): String {
    val type = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "手機喇叭"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "3.5mm 耳機"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "3.5mm 耳麥"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB 音訊介面"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB 耳機"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "藍牙音訊"
        else -> "輸出裝置"
    }
    return "$type · ${device.productName}（ID ${device.id}）"
}

private enum class SettingsPage { PROJECT, PROJECT_BEAT, MIDI, SYSTEM, SYSTEM_AUDIO, SYSTEM_MIDI, SYSTEM_FONTS }

private data class SoundFontImportOutcome(val title: String, val details: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PerformerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember(context) { SoundFontLibrary(context) }
    val settings = remember(context) { context.getSharedPreferences("performer", Context.MODE_PRIVATE) }
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val looper = remember(context) { LoopController(context) }
    val projectStorage = remember(context) { ProjectStorage(context) }
    val cloud = remember(context) { CloudProjects(File(context.filesDir, "cloud-sync"), AndroidCloudCredentials(context)) }
    var showCloud by remember { mutableStateOf(false) }
    var projectSession by remember(projectStorage) { mutableStateOf(projectStorage.session()) }
    val loopState by looper.state.collectAsState()
    var lastMidiMessage by remember { mutableStateOf("MIDI —") }
    val midiSourceNumbers = remember { mutableMapOf<Int, Int>() }
    val keyboard = remember(context, looper) {
        PianoKeyboardView(context).apply {
            sendMidi = { type, channel, note, velocity ->
                looper.onMidi(type, channel, note, velocity)
                lastMidiMessage = "觸 " + MidiDiagnostics.compact(MidiEvent(
                    "touch", "觸控鍵盤", 0, 0,
                    (if (type == NativeEngine.NOTE_ON) 0x90 else 0x80) or channel,
                    note, velocity))
            }
        }
    }
    val fonts = remember { mutableStateListOf<SoundFontItem>() }
    var keyboardMode by remember {
        mutableStateOf(runCatching {
            KeyboardMode.valueOf(settings.getString("keyboardMode", "PLAY") ?: "PLAY")
        }.getOrDefault(KeyboardMode.PLAY))
    }
    var keyboardOverride by remember {
        mutableStateOf(settings.getBoolean("keyboardOverride", false))
    }
    var exportSettingsOnly by remember { mutableStateOf(false) }

    val presets = remember { mutableStateListOf<InstrumentPreset>() }
    var selectedFontId by remember { mutableStateOf("gm") }
    var presetIndex by remember { mutableIntStateOf(0) }
    var showFonts by remember { mutableStateOf(false) }
    var showPresets by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf<SettingsPage?>(null) }
    var addingInstrument by remember { mutableStateOf(false) }
    var showAddTrackChoice by remember { mutableStateOf(false) }
    var showLoadChoices by remember { mutableStateOf(false) }
    var pendingLoadAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var saveBeforeLoad by remember { mutableStateOf(false) }
    var showInstrumentPicker by remember { mutableStateOf(false) }
    var showBarsMenu by remember { mutableStateOf(false) }
    var showDemoConfirmation by remember { mutableStateOf(false) }
    var showNewChoices by remember { mutableStateOf(false) }
    var showProjectLibrary by remember { mutableStateOf(false) }
    var projectLibraryVersion by remember { mutableIntStateOf(0) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saveName by remember { mutableStateOf(ProjectStorage.suggestedName()) }
    var saveAsTemplate by remember { mutableStateOf(false) }
    var pendingStructure by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }
    var pendingTrackClear by remember { mutableStateOf<Int?>(null) }
    var renameTrackId by remember { mutableStateOf<Int?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var openTrackMenu by remember { mutableStateOf<Int?>(null) }
    var deleteCandidate by remember { mutableStateOf<SoundFontItem?>(null) }
    var renameFontCandidate by remember { mutableStateOf<SoundFontItem?>(null) }
    var drumMapTargetFontId by remember { mutableStateOf<String?>(null) }
    var renameFontValue by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf<SoundFontImportProgress?>(null) }
    var importOutcome by remember { mutableStateOf<SoundFontImportOutcome?>(null) }
    var showManagedImport by remember { mutableStateOf(false) }
    val importUiHandler = remember { Handler(Looper.getMainLooper()) }
    var message by remember { mutableStateOf("啟動音訊中…") }
    var audioStatus by remember { mutableStateOf("Audio: starting…") }
    var midiStatus by remember { mutableStateOf("USB MIDI: scanning…") }
    var midiDevices by remember { mutableStateOf(emptyList<MidiDeviceView>()) }
    val midiLogs = remember { mutableStateMapOf<Int, List<String>>() }
    var masterPeak by remember { mutableFloatStateOf(0f) }
    var midiClockTarget by remember { mutableStateOf<Int?>(null) }
    val midiInputRef = remember { mutableStateOf<MidiInput?>(null) }
    var systemMonitorOctaves by remember { mutableIntStateOf(settings.getInt("monitorOctaves", 2).coerceIn(2, 4)) }
    var baseNote by remember { mutableIntStateOf(settings.getInt("baseNote", 48).coerceIn(0, 127)) }
    var velocity by remember { mutableFloatStateOf(settings.getFloat("velocity", 100f).coerceIn(1f, 127f)) }
    var gain by remember { mutableFloatStateOf(settings.getFloat("gain", 0.8f).coerceIn(0f, 1.5f)) }
    var routeRevision by remember { mutableIntStateOf(0) }
    var requestedOutputId by remember { mutableIntStateOf(0) } // Device IDs are ephemeral: do not persist.
    var outputs by remember { mutableStateOf(emptyList<AudioDeviceInfo>()) }
    var showOutputs by remember { mutableStateOf(false) }
    val actualOutputId = remember(audioStatus) { Regex("""outputId (\d+) ·""").find(audioStatus)?.groupValues?.get(1)?.toIntOrNull() }
    val actualOutputName = outputs.firstOrNull { it.id == actualOutputId }?.let(::audioOutputName)
    var inputs by remember { mutableStateOf(emptyList<AudioDeviceInfo>()) }
    var inputId by remember { mutableIntStateOf(0) }
    var showInputs by remember { mutableStateOf(false) }
    var inputMeter by remember { mutableStateOf(false) }
    var monitor by remember { mutableStateOf(false) }
    var monitorGain by remember { mutableFloatStateOf(.5f) }
    var manualOffset by remember { mutableFloatStateOf(0f) }
    var calibratedOffset by remember { mutableFloatStateOf(0f) }
    var routeKey by remember { mutableStateOf("") }
    fun calibrationKey(): String {
        fun key(device: AudioDeviceInfo?) = device?.let { "${it.type}:${it.productName}:${if (android.os.Build.VERSION.SDK_INT >= 28) it.address else ""}" } ?: "automatic"
        val inputKey = if (inputId == 0) "automatic:" + inputs.map { key(it) }.sorted().joinToString("|") else key(inputs.firstOrNull { it.id == inputId })
        val outputKey = if (requestedOutputId == 0) "automatic:" + outputs.map { key(it) }.sorted().joinToString("|") else key(outputs.firstOrNull { it.id == requestedOutputId })
        return "$inputKey → $outputKey"
    }
    fun applyInputSettings() {
        val key = calibrationKey()
        if (routeKey != key) {
            routeKey = key
            calibratedOffset = settings.getFloat("audioCal:$key", 0f)
            manualOffset = settings.getFloat("audioManual:$key", 0f)
        }
        looper.configureAudioInput(inputs.firstOrNull { it.id == inputId }, inputMeter,
            monitor, monitorGain, calibratedOffset + manualOffset)
    }
    var restarting by remember { mutableStateOf(false) }
    var measuring by remember { mutableStateOf(false) }
    var testCount by remember { mutableIntStateOf(3) }
    var measurement by remember { mutableStateOf("尚未量測。需以喇叭或有線 Loopback 讓麥克風收到測試訊號。") }

    /** Rebuild the synth off the audio thread with every imported font loaded at once. */
    suspend fun activate(item: SoundFontItem? = null): Boolean {
        if (loading) return false
        loading = true
        message = "載入音色庫…"
        try {
            val all = withContext(Dispatchers.IO) { library.all() }
            require(all.isNotEmpty()) { "找不到音色庫" }
            require(all.size <= 16) { "音色庫最多 16 套" }
            val ok = withContext(Dispatchers.IO) {
                NativeEngine.loadFontCollection(all.map { it.file.absolutePath }.toTypedArray())
            }
            if (!ok) {
                message = "音色庫載入失敗：FluidSynth 無法載入全部音色（可能格式不相容或記憶體不足）；保留原有音色"
                return false
            } else {
                fonts.clear()
                fonts.addAll(all)
                looper.configureFonts(all)
                if (item != null) {
                    looper.setFont(item.id)
                    selectedFontId = item.id
                }
                val current = all.firstOrNull { it.id == (item?.id ?: "gm") } ?: all.first()
                val info = withContext(Dispatchers.IO) {
                    SoundFontPresets.read(current.file)
                }
                presets.clear()
                presets.addAll(info.presets.ifEmpty {
                    if (current.isBundled) GmPrograms.names.mapIndexed { i, n ->
                        InstrumentPreset(0, i, n)
                    } else emptyList()
                })
                message = "音色庫已就緒（${all.size}）"
            }
            return true
        } catch (ex: Exception) {
            message = "音色庫載入失敗：${ex.message}"
            return false
        } finally { loading = false }
    }

    fun scanAudioOutputs() {
        scope.launch {
            val (newInputs, newOutputs) = withContext(Dispatchers.IO) {
                audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.isSource }.sortedBy { it.id } to
                    audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.isSink }.sortedBy { it.id }
            }
            inputs = newInputs
            outputs = newOutputs
            if (inputId != 0 && inputs.none { it.id == inputId }) { inputId = 0; monitor = false }
            if (requestedOutputId != 0 && outputs.none { it.id == requestedOutputId }) {
                monitor = false
                requestedOutputId = 0
            }
            applyInputSettings()
        }
    }

    // Audio route hotplug and AAudio stream disconnect are handled outside the audio callback.
    suspend fun reconnectAudio() {
        if (restarting) return
        restarting = true
        try {
            while (loading || importing || measuring) delay(100)
            keyboard.allNotesOff()
            val ready = withContext(Dispatchers.IO) { NativeEngine.restart(requestedOutputId) }
            if (!ready) {
                message = "音訊重新連線失敗，請選擇自動輸出或重新連接。"
                return
            }
            NativeEngine.setGain(gain)
            activate()
        } catch (ex: Exception) {
            message = "音訊重新連線失敗：${ex.message}"
        } finally {
            restarting = false
        }
    }

    fun runMeasurement() {
        if (measuring) return
        val explicitRoutes = inputId != 0 && requestedOutputId != 0
        val outputConfirmed = NativeEngine.status().contains("outputId $requestedOutputId ·")
        if (!looper.pauseInputForCalibration()) { measurement = "請先停止播放及錄音。"; return }
        val device = inputs.firstOrNull { it.id == inputId }
        val key = calibrationKey()
        scope.launch {
            measuring = true
            val before = NativeEngine.xrunCount()
            val results = mutableListOf<String>()
            try {
                delay(150)
                for (i in 1..testCount) {
                    measurement = "正在量測 $i / $testCount 次…（測試期間可能增加 xRuns）"
                    results += withContext(Dispatchers.IO) { PulseLatencyTester.measure(device) }
                }
                val after = NativeEngine.xrunCount()
                measurement = PulseLatencyTester.summarize(results, before, after)
                val median = PulseLatencyTester.compensationMedian(results)
                if (median != null && explicitRoutes && outputConfirmed && key == calibrationKey()) {
                    calibratedOffset = median
                    settings.edit().putFloat("audioCal:$key", median).apply()
                    measurement += "\n已套用自動補償 ${median} ms。"
                } else measurement += if (!explicitRoutes || !outputConfirmed) "\n僅供診斷：請先指定並確認輸入、輸出裝置才能儲存校正值。" else "\n未取得穩定且可信的校正值，保留原設定。"
            } catch (ex: Exception) {
                measurement = "量測失敗：${ex.message}"
            } finally { measuring = false; applyInputSettings(); looper.resumeInputAfterCalibration() }
        }
    }
    fun guardedLoad(action: () -> Unit) {
        if (looper.needsSaveBeforeReplace()) pendingLoadAction = action else action()
    }

    fun refreshProjectLibrary() {
        projectSession = projectStorage.session()
        projectLibraryVersion++
    }

    fun loadProjectEntry(entry: ProjectStorage.Entry) {
        guardedLoad {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) { projectStorage.read(entry) }
                    looper.importDocument(json)
                    if (entry.isTemplate) looper.markSessionUnsaved()
                    projectStorage.activate(entry)
                    refreshProjectLibrary()
                    settingsPage = null
                    message = "已讀取 " + entry.fileName
                } catch (e: Exception) { message = "讀取失敗：" + e.message }
            }
        }
    }

    fun loadBuiltinTemplate(template: String) {
        guardedLoad {
            if (template == ProjectStorage.DEMO_TEMPLATE) looper.loadDemo()
            else looper.newProject(true)
            projectStorage.beginNew(template)
            refreshProjectLibrary()
            settingsPage = null
        }
    }

    // Capture each saved revision in the durable local queue before attempting network I/O.
    fun enqueueSavedProject(entry: ProjectStorage.Entry): String? {
        if (!cloud.connected || entry.isTemplate) return null
        return runCatching { cloud.enqueue(entry.fileName, projectStorage.read(entry)) }
            .exceptionOrNull()?.let { "本機已儲存；無法加入同步佇列：" + it.message }
    }

    fun flushCloudQueue() {
        if (!cloud.connected) return
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { cloud.flushPending() }
                if (result.uploaded > 0) message = result.message
            } catch (e: Exception) { message = "本機已儲存；稍後重試雲端同步：" + e.message }
        }
    }

    fun importCloudRevision(revision: CloudProjects.Revision, content: String): String =
        projectStorage.importExternal(revision.displayName.take(56) + " (" + revision.digest.take(12) + ").lvp", content).fileName

    fun updateCurrentProject(continueLoad: Boolean = false) {
        scope.launch {
            try {
                val content = looper.exportDocument(false)
                val (saved, queueError) = withContext(Dispatchers.IO) {
                    val entry = projectStorage.updateCurrent(content)
                    entry to enqueueSavedProject(entry)
                }
                looper.markSavedIfUnchanged(content)
                refreshProjectLibrary()
                message = queueError ?: ("已更新 " + saved.fileName)
                if (queueError == null) flushCloudQueue()
                if (continueLoad && !looper.needsSaveBeforeReplace()) {
                    val resume = pendingLoadAction
                    pendingLoadAction = null
                    saveBeforeLoad = false
                    resume?.invoke()
                }
            } catch (e: Exception) { message = "更新失敗：" + e.message }
        }
    }

    val createJson = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri == null) {
            saveBeforeLoad = false
        } else scope.launch {
            try {
                val original = looper.exportDocument(exportSettingsOnly)
                val content = if (exportSettingsOnly) original
                    else projectStorage.withProjectMetadata(original)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(content)
                    } ?: error("無法寫入檔案")
                }
                // Exporting a copy does not update the current .lvp file.
                message = "已儲存"
                if (saveBeforeLoad && !looper.needsSaveBeforeReplace()) {
                    val resume = pendingLoadAction
                    pendingLoadAction = null
                    saveBeforeLoad = false
                    resume?.invoke()
                }
            } catch (e: Exception) {
                saveBeforeLoad = false
                message = "儲存失敗：${e.message}"
            }
        }
    }
    fun handleProjectSelection(uri: Uri?) {
        if (uri != null) scope.launch {
            try {
                require(ImportFileTypes.isProjectFileName(ImportFileTypes.displayName(context, uri))) {
                    "只接受 .lvp 專案與 .lvpt 範本"
                }
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText()
                    } ?: error("無法開啟檔案")
                }
                looper.importDocument(content)
                val importedName = ImportFileTypes.displayName(context, uri)
                val libraryEntry = withContext(Dispatchers.IO) {
                    projectStorage.importExternal(importedName, content)
                }
                if (libraryEntry.isTemplate) looper.markSessionUnsaved()
                projectStorage.activate(libraryEntry)
                refreshProjectLibrary()
                val missing = looper.state.value.tracks.map { it.fontId }
                    .filter { id -> fonts.none { it.id == id } }.distinct()
                message = if (missing.isEmpty())
                    "已匯入並存入 LivePerformer 專案／範本：${libraryEntry.fileName}"
                else "已匯入並存入 LivePerformer：${libraryEntry.fileName}；" +
                    "缺少音色庫 ${missing.joinToString()}（暫用 GM）"
            } catch (e: Exception) { message = "載入失敗：${e.message}" }
        }
    }
    val openJson = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { handleProjectSelection(it) }

    val importMidiRoutes = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            try {
                val name = ImportFileTypes.displayName(context, uri)
                require(name.endsWith(".json", ignoreCase = true)) { "請選擇 .json 路由設定檔" }
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText()
                    } ?: error("無法讀取 MIDI 路由 JSON")
                }
                looper.importMidiRouting(text)
                message = "已載入 MIDI 路由：$name"
            } catch (e: Exception) { message = "MIDI 路由匯入失敗：${e.message}" }
        }
    }
    var midiInputProfile by remember { mutableStateOf(looper.inputProfile()) }
    val importInputProfile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val profile = withContext(Dispatchers.IO) {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        val chars = CharArray(4097)
                        var used = 0
                        while (used < chars.size) {
                            val n = it.read(chars, used, chars.size - used)
                            if (n < 0) break
                            used += n
                        }
                        String(chars, 0, used)
                    } ?: error("無法讀取 MIDI 輸入設定")
                    MidiInputProfile.parse(raw)
                }
                looper.setInputProfile(profile)
                midiInputProfile = profile
                message = "已套用 MIDI 輸入設定"
            } catch (e: Exception) { message = "輸入設定匯入失敗：${e.message}" }
        }
    }
    val exportMidiRoutes = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) scope.launch {
            try {
                val content = looper.exportMidiRouting()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(content)
                    } ?: error("無法匯出 MIDI 路由 JSON")
                }
                message = "已匯出 MIDI 路由 JSON"
            } catch (e: Exception) { message = "MIDI 路由匯出失敗：${e.message}" }
        }
    }

    val openDrumMap = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val fontId = drumMapTargetFontId
        if (uri != null && fontId != null) scope.launch {
            try {
                val fileName = ImportFileTypes.displayName(context, uri)
                require(fileName.endsWith(".drummap.json", ignoreCase = true)) {
                    "只接受 .drummap.json 鼓組對應檔"
                }
                val json = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val text = StringBuilder()
                        val buffer = CharArray(2048)
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            require(text.length + count <= 16384) { "鼓組對應檔超過 16 KiB" }
                            text.append(buffer, 0, count)
                        }
                        text.toString()
                    } ?: error("無法讀取鼓組對應檔")
                }
                val name = looper.importDrumMap(fontId, json)
                message = "已為音色庫匯入鼓組對應：$name"
            } catch (e: Exception) {
                message = "鼓組對應匯入失敗：${e.message}"
            } finally {
                drumMapTargetFontId = null
            }
        } else drumMapTargetFontId = null
    }

    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) runMeasurement() else measurement = "未授予麥克風權限，無法回錄。"
    }
    val inputPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) applyInputSettings() else { inputMeter = false; monitor = false; applyInputSettings() }
    }
    fun enableInput() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) applyInputSettings()
        else inputPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) looper.recordPause() else message = "未授予麥克風權限"
    }
    fun handleFontSelection(uri: Uri?) {
        if (uri != null && !loading && !importing) {
            importing = true
            importOutcome = null
            importProgress = SoundFontImportProgress("準備匯入音色檔")
            scope.launch {
                var newItem: SoundFontItem? = null
                try {
                    val (item, created) = withContext(Dispatchers.IO) {
                        val fileName = ImportFileTypes.displayName(context, uri)
                        require(ImportFileTypes.isSoundFontFileName(fileName)) {
                            "只接受 .sf2、.sf3、.zip 或 .xz 檔案，您選擇的是：$fileName"
                        }
                        val existing = library.existingFor(uri)
                        if (existing != null) {
                            existing to false
                        } else {
                            val importedFile = SoundFontImporter.extract(context, uri) { step ->
                                importUiHandler.post { importProgress = step }
                            }
                            try {
                                importUiHandler.post {
                                    importProgress = SoundFontImportProgress("建立音色庫索引")
                                }
                                library.register(uri, importedFile) to true
                            } catch (ex: Exception) {
                                importedFile.delete()
                                throw ex
                            }
                        }
                    }
                    if (created) newItem = item
                    importProgress = SoundFontImportProgress(
                        "載入全部音色庫到 FluidSynth（可能需要較長時間）")
                    val loaded = activate(item)
                    if (loaded) {
                        importOutcome = SoundFontImportOutcome(
                            if (created) "音色匯入完成" else "音色庫已載入",
                            "${item.title} 已可供選擇與演奏。" +
                                if (item.file.extension.equals("sf2", ignoreCase = true) &&
                                    ImportFileTypes.displayName(context, uri).endsWith(".sf3", ignoreCase = true))
                                    "\n此 SF3 已在匯入時以 Android Vorbis 解碼轉為 SF2，App 內檔案可能比原始 SF3 大。"
                                else "")
                    } else {
                        if (created) {
                            withContext(Dispatchers.IO) { library.remove(item) }
                            newItem = null
                        }
                        importOutcome = SoundFontImportOutcome(
                            "音色載入失敗",
                            message + if (created) "\n新匯入的 App 內副本已移除，原始檔案不受影響。" else "")
                    }
                } catch (ex: Exception) {
                    val failedItem = newItem
                    if (failedItem != null) {
                        withContext(Dispatchers.IO) { library.remove(failedItem) }
                    }
                    message = "匯入失敗：${ex.message}"
                    importOutcome = SoundFontImportOutcome("匯入失敗", message)
                } finally {
                    importing = false
                    importProgress = null
                }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        handleFontSelection(it)
    }
    DisposableEffect(audioManager) {
        scanAudioOutputs()
        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (addedDevices.any { it.isSink || it.isSource }) scanAudioOutputs()
                if (addedDevices.any { it.isSink }) routeRevision++
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.any { it.isSink }) monitor = false
                if (removedDevices.any { it.isSink || it.isSource }) scanAudioOutputs()
                if (removedDevices.any { it.isSink }) routeRevision++
            }
        }
        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        onDispose { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    }
    DisposableEffect(Unit) {
        val ready = NativeEngine.start()
        NativeEngine.setGain(gain)
        val uiHandler = Handler(Looper.getMainLooper())
        val input = MidiInput(context, { deviceList ->
            uiHandler.post {
                deviceList.filter { it.outputPorts > 0 }.forEach { device ->
                    midiSourceNumbers.getOrPut(device.id) { midiSourceNumbers.size + 1 }
                }
                midiDevices = deviceList
                midiLogs.keys.toList().filter { id -> deviceList.none { it.id == id } }
                    .forEach { midiLogs.remove(it) }
                midiStatus = if (deviceList.none { it.outputPorts > 0 }) "USB MIDI：尚未連接鍵盤"
                    else "USB MIDI：" + deviceList.filter { it.outputPorts > 0 }
                        .joinToString { it.name }
                if (midiClockTarget != null && deviceList.none { it.id == midiClockTarget }) {
                    midiClockTarget = null
                    midiInputRef.value?.setClockTarget(null)
                }
                if (!keyboardOverride) {
                    keyboardMode = if (deviceList.none { it.outputPorts > 0 }) KeyboardMode.PLAY
                        else KeyboardMode.MONITOR
                }
            }
        }, { event ->
            looper.onExternalMidi(event)
            // Exclude high-rate Clock/Active Sensing from each device's rolling log.
            if (event.status != 0xf8 && event.status != 0xfe) uiHandler.post {
                val previous = midiLogs[event.deviceId].orEmpty()
                val formatted = MidiDiagnostics.format(event)
                midiLogs[event.deviceId] =
                    (listOf(formatted) + previous).take(50)
                val number = midiSourceNumbers.getOrPut(event.deviceId) { midiSourceNumbers.size + 1 }
                lastMidiMessage = MidiDiagnostics.sourceNumber(number) + " " + MidiDiagnostics.compact(event)
            }
        })
        midiInputRef.value = input
        looper.setClockSender(input::sendClock)
        looper.masterVolumeFromMidi = { newGain ->
            NativeEngine.setGain(newGain)
            uiHandler.post {
                gain = newGain
                settings.edit().putFloat("gain", newGain).apply()
            }
        }
        if (ready) scope.launch {
            try {
                withContext(Dispatchers.IO) { loadBundledFont(context) }
                fonts.clear()
                fonts.addAll(withContext(Dispatchers.IO) { library.all() })
                activate()
            } catch (ex: Exception) { message = "啟動失敗：${ex.message}" }
        } else message = "無法開啟低延遲音訊輸出"
        onDispose {
            keyboard.allNotesOff()
            looper.setClockSender(null)
            looper.masterVolumeFromMidi = null
            midiInputRef.value = null
            input.close()
            looper.close()
            NativeEngine.stop()
        }
    }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(75)
            // Actual post-mix PCM peak, smoothed on the UI thread only.
            val newPeak = NativeEngine.outputPeak().coerceIn(0f, 1f)
            masterPeak = maxOf(newPeak, masterPeak * 0.83f)
        }
    }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(500)
            audioStatus = withContext(Dispatchers.IO) { NativeEngine.status() }
            if (NativeEngine.consumeReconnectRequest() && !restarting) routeRevision++
            withContext(Dispatchers.IO) { NativeEngine.collectRetired() }
        }
    }
    LaunchedEffect(routeRevision) {
        if (routeRevision > 0) {
            delay(500) // Collapse short USB / 3.5mm connect/disconnect bursts.
            reconnectAudio()
        }
    }
    val selectedTrack = loopState.tracks.firstOrNull { it.id == loopState.selectedId }
    val selectedPitchRange = selectedTrack?.pitchRange
    // Re-evaluate on instrument changes and after a take, but never shift keys mid-recording.
    LaunchedEffect(loopState.selectedId, selectedTrack?.keyboardBase,
        selectedTrack?.name, selectedTrack?.category,
        if (!loopState.recording && !loopState.armed) selectedPitchRange else null) {
        val track = selectedTrack
        if (track != null) {
            val bassOrDrums = track.channel == 9 ||
                track.name.contains("Bass", ignoreCase = true) ||
                track.category.contains("Bass", ignoreCase = true) ||
                track.category.contains("貝斯") || track.name.contains("貝斯")
            // Saved/manual and recorded pitches both begin at a complete C octave.
            // Without notes: C2 for Bass/Drums, C3 for other instruments.
            baseNote = KeyboardOctaveRange.playBase(
                track.pitchRange, track.keyboardBase, bassOrDrums
            )
        }
    }

    val selectedFont = fonts.firstOrNull { it.id == selectedTrack?.fontId }
    val selectedPreset = selectedTrack?.let { track ->
        presets.firstOrNull { it.bank == track.bank && it.program == track.program }
    } ?: presets.getOrNull(presetIndex)
    var pendingTrackRemoval by remember { mutableStateOf<Int?>(null) }

    pendingTrackClear?.let { id ->
        val name = loopState.tracks.firstOrNull { it.id == id }?.name ?: "音軌"
        AlertDialog(
            onDismissRequest = { pendingTrackClear = null },
            title = { Text("清除 $name 的錄製？") },
            text = { Text("此操作會移除該軌所有錄製內容，保留音軌設定。") },
            confirmButton = { TextButton(onClick = {
                looper.clearTrack(id)
                pendingTrackClear = null
            }) { Text("清除") } },
            dismissButton = { TextButton(onClick = { pendingTrackClear = null }) { Text("取消") } }
        )
    }
    renameTrackId?.let { id ->
        AlertDialog(
            onDismissRequest = { renameTrackId = null },
            title = { Text("重新命名音軌") },
            text = { OutlinedTextField(
                value = renameValue, onValueChange = { renameValue = it },
                singleLine = true, label = { Text("音軌名稱") }
            ) },
            confirmButton = { TextButton(onClick = {
                looper.renameTrack(id, renameValue)
                renameTrackId = null
            }, enabled = renameValue.isNotBlank()) { Text("儲存") } },
            dismissButton = { TextButton(onClick = { renameTrackId = null }) { Text("取消") } }
        )
    }
    pendingStructure?.let { request ->
        AlertDialog(
            onDismissRequest = { pendingStructure = null },
            title = { Text("部分音符會被刪除") },
            text = { Text("縮短小節或變更拍號後，超出新循環範圍的 MIDI 音符將被移除。確定套用？") },
            confirmButton = { TextButton(onClick = {
                looper.setStructure(request.first, request.second, request.third)
                pendingStructure = null
            }) { Text("確認變更") } },
            dismissButton = { TextButton(onClick = { pendingStructure = null }) { Text("取消") } }
        )
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false; saveBeforeLoad = false },
            title = { Text(if (saveAsTemplate) "儲存音軌範本" else "另存新專案") },
            text = {
                Column {
                    OutlinedTextField(value = saveName, onValueChange = { saveName = it },
                        singleLine = true, label = { Text("名稱") })
                    Text("副檔名：" + if (saveAsTemplate) ".lvpt" else ".lvp",
                        style = MaterialTheme.typography.bodySmall)
                    Text("另存不會覆蓋既有同名檔案；請使用「更新」覆寫目前專案。",
                        style = MaterialTheme.typography.bodySmall)
                    saveError?.let { Text(it, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    try {
                        val content = looper.exportDocument(saveAsTemplate)
                        val (saved, queueError) = withContext(Dispatchers.IO) {
                            val entry = if (saveAsTemplate) projectStorage.saveAsTemplate(saveName, content)
                            else projectStorage.saveAsProject(saveName, content)
                            entry to enqueueSavedProject(entry)
                        }
                        refreshProjectLibrary()
                        if (!saveAsTemplate) looper.markSavedIfUnchanged(content)
                        message = queueError ?: ("已儲存 " + saved.fileName)
                        if (queueError == null && !saveAsTemplate) flushCloudQueue()
                        saveError = null
                        showSaveDialog = false
                        if (saveBeforeLoad && !looper.needsSaveBeforeReplace()) {
                            val resume = pendingLoadAction
                            pendingLoadAction = null
                            resume?.invoke()
                        }
                        saveBeforeLoad = false
                    } catch (e: Exception) {
                        saveError = "儲存失敗：" + e.message
                        message = saveError ?: "儲存失敗"
                    }
                }
            }) { Text("儲存") } },
            dismissButton = { TextButton(onClick = {
                showSaveDialog = false
                saveBeforeLoad = false
            }) { Text("取消") } }
        )
    }
    LaunchedEffect(showProjectLibrary, showCloud, loopState.playing) {
        if (!showCloud && !loopState.playing && cloud.connected) {
            try {
                val result = withContext(Dispatchers.IO) { cloud.synchronize(::importCloudRevision) }
                if (result.downloaded > 0) refreshProjectLibrary()
                if (result.downloaded + result.uploaded > 0) message = result.message
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message = "雲端暫時無法同步；本機可正常使用：" + e.message }
        }
    }
    if (showCloud) {
        CloudSyncDialog(cloud, onDismiss = { showCloud = false },
            upload = {
                val entry = projectStorage.list(false).firstOrNull { it.fileName == projectSession.currentProject } ?: error("請先儲存專案")
                Triple(entry.fileName, projectStorage.readForCloud(entry), entry.fileName)
            },
            download = ::importCloudRevision,
            onDownloaded = { refreshProjectLibrary() })
    }
    if (showProjectLibrary) {
        val entries = remember(projectLibraryVersion) { projectStorage.list() }
        AlertDialog(
            onDismissRequest = { showProjectLibrary = false },
            title = { Text("所有專案／範本") },
            text = {
                if (entries.isEmpty()) Text("尚未儲存專案。")
                else LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(entries, key = { it.fileName }) { entry ->
                        TextButton(onClick = {
                            showProjectLibrary = false
                            loadProjectEntry(entry)
                        }, modifier = Modifier.fillMaxWidth()) {
                            val type = if (entry.isTemplate) "範本" else "專案"
                            val current = if (entry.fileName == projectSession.currentProject)
                                "目前 · " else ""
                            Text(current + entry.displayName + "（" + type + "）",
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showProjectLibrary = false }) {
                Text("關閉")
            } }
        )
    }
    pendingTrackRemoval?.let { trackId ->
        AlertDialog(
            onDismissRequest = { pendingTrackRemoval = null },
            title = { Text("刪除樂器軌？") },
            text = { Text("將刪除此軌已錄製的 MIDI 音符。") },
            confirmButton = {
                TextButton(onClick = {
                    looper.removeTrack(trackId)
                    pendingTrackRemoval = null
                }) { Text("刪除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingTrackRemoval = null }) { Text("取消") }
            }
        )
    }

    renameFontCandidate?.let { candidate ->
        AlertDialog(
            onDismissRequest = { renameFontCandidate = null },
            title = { Text("重新命名音色庫") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameFontValue, onValueChange = { renameFontValue = it.take(90) },
                        singleLine = true, label = { Text("顯示名稱") }
                    )
                    Text("只修改 LivePerformer 中的顯示名稱，不會更改原始音色檔、預設音色或其他專案資料。",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = renameFontValue.isNotBlank(), onClick = {
                    try {
                        val renamed = library.rename(candidate, renameFontValue)
                        val index = fonts.indexOfFirst { it.id == candidate.id }
                        if (index >= 0) fonts[index] = renamed
                        looper.configureFonts(fonts.toList())
                        scope.launch {
                            val bankPresets = withContext(Dispatchers.IO) {
                                runCatching { SoundFontPresets.read(candidate.file).presets }
                                    .getOrDefault(emptyList())
                            }
                            if (bankPresets.size == 1) {
                                looper.renameSinglePresetTracks(candidate.id,
                                    listOf(candidate.title, bankPresets.single().name), renamed.title)
                            }
                        }
                        message = "音色庫已重新命名：${renamed.title}"
                        renameFontCandidate = null
                    } catch (ex: Exception) { message = "重新命名失敗：${ex.message}" }
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { renameFontCandidate = null }) { Text("取消") } }
        )
    }
    deleteCandidate?.let { candidate ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("刪除音色庫？") },
            text = { Text("將刪除 ${candidate.title} 的 App 內副本（約 ${candidate.sizeMiB} MiB），不會刪除下載資料夾的原檔。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteCandidate = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { library.remove(candidate) }
                        if (ok) {
                            looper.replaceFont(candidate.id)
                            activate()
                        }
                        message = if (ok) "已刪除 ${candidate.title}" else "刪除失敗，請重新嘗試"
                    }
                }) { Text("刪除") }
            },
            dismissButton = { TextButton(onClick = { deleteCandidate = null }) { Text("取消") } }
        )
    }


    BackHandler(enabled = settingsPage != null) { settingsPage = null }

    pendingLoadAction?.let {
        AlertDialog(
            onDismissRequest = { pendingLoadAction = null; saveBeforeLoad = false },
            title = { Text("專案尚未儲存") },
            text = { Text("目前的專案含有尚未儲存至檔案的內容。讀取其他專案或預設範本會覆蓋現有音軌。") },
            confirmButton = {
                TextButton(onClick = {
                    if (projectSession.currentProject != null) {
                        updateCurrentProject(continueLoad = true)
                    } else {
                        saveBeforeLoad = true
                        saveError = null
                        saveName = ProjectStorage.suggestedName()
                        saveAsTemplate = false
                        showSaveDialog = true
                    }
                }) { Text("先儲存再讀取") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val resume = pendingLoadAction
                        pendingLoadAction = null
                        saveBeforeLoad = false
                        resume?.invoke()
                    }) { Text("直接讀取") }
                    TextButton(onClick = {
                        pendingLoadAction = null
                        saveBeforeLoad = false
                    }) { Text("取消") }
                }
            }
        )
    }

    if (showManagedImport) {
        ManagedImportPicker(
            context = context,
            onSelect = { uri ->
                showManagedImport = false
                handleFontSelection(uri)
            },
            onClose = { showManagedImport = false },
            onSystemPicker = {
                showManagedImport = false
                picker.launch(arrayOf("*/*"))
            }
        )
    }
    if (importing) {
        val progress = importProgress ?: SoundFontImportProgress("準備匯入音色檔")
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text("正在匯入 SoundFont") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(progress.stage, style = MaterialTheme.typography.bodyMedium)
                    val fraction = progress.fraction
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (progress.totalItems != null && progress.completedItems != null) {
                            Text("${progress.completedItems} / ${progress.totalItems} 個樣本 " +
                                "（${(fraction * 100).toInt()}%）")
                            Text("已產生 " + String.format(java.util.Locale.US,
                                "%.1f", progress.completedBytes / 1048576.0) +
                                " MiB PCM；樣本數進度不代表剩餘時間",
                                style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text("${(fraction * 100).toInt()}% · " +
                                String.format(java.util.Locale.US, "%.1f", progress.completedBytes / 1048576.0) +
                                " / " + String.format(java.util.Locale.US, "%.1f",
                                    (progress.totalBytes ?: 0L) / 1048576.0) + " MiB")
                        }
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        if (progress.completedBytes > 0L) {
                            Text("已處理 " + String.format(java.util.Locale.US,
                                "%.1f", progress.completedBytes / 1048576.0) +
                                " MiB（解壓縮大小未知，無法計算百分比）",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("請保留 LivePerformer 在前景直到完成。切換其他 App 通常仍會繼續，但 Android 可能回收背景程序；此版本不支援中斷後續傳。",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {}
        )
    }
    importOutcome?.let { result ->
        AlertDialog(
            onDismissRequest = { importOutcome = null },
            title = { Text(result.title) },
            text = { Text(result.details) },
            confirmButton = { TextButton(onClick = { importOutcome = null }) { Text("關閉") } }
        )
    }

    if (showAddTrackChoice) {
        AlertDialog(onDismissRequest = { showAddTrackChoice = false },
            title = { Text("新增音軌") },
            text = {
                Column {
                    TextButton(onClick = {
                        showAddTrackChoice = false
                        addingInstrument = true
                        showInstrumentPicker = true
                    }) { Text("MIDI 樂器軌") }
                    TextButton(onClick = {
                        showAddTrackChoice = false
                        if (!looper.addAudioTrack()) message = "已達 8 個音訊軌上限"
                    }) { Text("Audio 音訊軌") }
                }
            },
            confirmButton = { TextButton(onClick = { showAddTrackChoice = false }) { Text("取消") } })
    }
    if (showInstrumentPicker && (addingInstrument || selectedTrack?.isAudio == false)) {
        SoundFontPicker(
            track = if (addingInstrument) null else selectedTrack,
            fonts = fonts,
            context = context,
            onChoose = { fontId, bank, program, name, category ->
                if (addingInstrument) {
                    if (!looper.addChosenTrack(fontId, bank, program, category, name))
                        message = if (category == "鼓組") "鼓組聲道已使用" else "已達一般樂器聲道上限"
                } else {
                    looper.setInstrument(fontId, bank, program, name, category)
                }
                selectedFontId = fontId
            },
            onClose = { showInstrumentPicker = false }
        )
    }

    if (settingsPage != null) {
        Column(
            modifier = Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val projectTabs = listOf(
                SettingsPage.PROJECT to "專案",
                SettingsPage.PROJECT_BEAT to "節拍",
                SettingsPage.MIDI to "MIDI 路由"
            )
            val systemTabs = listOf(
                SettingsPage.SYSTEM to "映射",
                SettingsPage.SYSTEM_AUDIO to "音訊",
                SettingsPage.SYSTEM_MIDI to "MIDI",
                SettingsPage.SYSTEM_FONTS to "音色"
            )
            val isProjectSettings = settingsPage in projectTabs.map { it.first }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = null }) { Text("‹ 演奏") }
                Text(if (isProjectSettings) "專案設定" else "系統設定",
                    style = MaterialTheme.typography.titleMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (if (isProjectSettings) projectTabs else systemTabs).forEach { (page, label) ->
                    FilterChip(selected = settingsPage == page, onClick = { settingsPage = page },
                        label = { Text(label, fontSize = 12.sp, maxLines = 1) })
                }
            }
            // Keep the tab strip visible when an individual settings page scrolls.
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (settingsPage == SettingsPage.PROJECT_BEAT) {
            Text("速度 / 拍號 / 循環小節", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("${loopState.bpm} BPM")
                Slider(loopState.bpm.toFloat(), { looper.setBpm(it.toInt()) },
                    modifier = Modifier.weight(1f), valueRange = 40f..240f)
            }
            Text("拍號")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2 to 4, 3 to 4, 4 to 4, 6 to 8).forEach { (beats, unit) ->
                    FilterChip(
                        selected = loopState.beatsPerBar == beats && loopState.beatUnit == unit,
                        onClick = {
                            if (looper.wouldTruncate(loopState.bars, beats, unit))
                                pendingStructure = Triple(loopState.bars, beats, unit)
                            else looper.setStructure(loopState.bars, beats, unit)
                        }, label = { Text("$beats/$unit") }
                    )
                }
            }
            Text("循環小節")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 2, 4, 8).forEach { count ->
                    FilterChip(selected = loopState.bars == count,
                        onClick = {
                            if (looper.wouldTruncate(count, loopState.beatsPerBar, loopState.beatUnit))
                                pendingStructure = Triple(count, loopState.beatsPerBar, loopState.beatUnit)
                            else looper.setStructure(count, loopState.beatsPerBar, loopState.beatUnit)
                        }, label = { Text("$count") })
                }
            }
            Text("錄製量化（Quantization）", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LoopMath.supportedQuantization.forEach { division ->
                    FilterChip(selected = loopState.quantizeDivision == division,
                        onClick = { looper.setQuantization(division) },
                        label = { Text("1/$division") })
                }
            }
            Text("錄製時，音符吸附至最近的格線；進入下一輪前半格的提前按鍵也會保留。",
                style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("節拍器")
                Switch(checked = loopState.metronome, onCheckedChange = looper::setMetronome)
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("錄製前預備拍（Count-in）")
                    Switch(checked = loopState.countInEnabled,
                        onCheckedChange = looper::setCountInEnabled)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(1, 2).forEach { count ->
                        FilterChip(selected = loopState.countInBars == count,
                            enabled = loopState.countInEnabled,
                            onClick = { looper.setCountInBars(count) },
                            label = { Text("${count} 小節") })
                    }
                }
            }
            Text("從停止狀態開始錄製時先打預備拍；播放及循環中的下一輪錄製不重複預備拍。",
                style = MaterialTheme.typography.bodySmall)
            } else if (settingsPage == SettingsPage.PROJECT) {
            HorizontalDivider()
            ProjectKeySettings(loopState, looper)
            Text("外接 MIDI 最小力度：${loopState.minMidiVelocity} / 127")
            Slider(loopState.minMidiVelocity.toFloat(), { looper.setMinMidiVelocity(it.toInt()) }, valueRange = 1f..127f)
            Text("鍵盤監控音域")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 2, 3, 4).forEach { count ->
                    FilterChip(selected = loopState.monitorOctaves == count, onClick = { looper.setMonitorOctaves(count) },
                        label = { Text(if (count == 0) "跟隨系統" else "$count 八度") })
                }
            }
            HorizontalDivider()
            Text("目前專案", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { showCloud = true }) { Text("雲端同步") }
            Text((projectSession.currentProject?.removeSuffix(ProjectStorage.PROJECT_EXTENSION)
                ?: "未命名專案（尚未指定儲存檔案）") +
                if (looper.needsSaveBeforeReplace()) " · 尚未儲存變更" else "")
            projectSession.sourceTemplate?.let {
                Text("來源範本：" + it, style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = projectSession.currentProject != null,
                    onClick = { updateCurrentProject() }) { Text("更新") }
                OutlinedButton(onClick = {
                    saveError = null
                    saveName = projectSession.currentProject
                        ?.removeSuffix(ProjectStorage.PROJECT_EXTENSION)
                        ?.plus("-副本") ?: ProjectStorage.suggestedName()
                    saveAsTemplate = false
                    showSaveDialog = true
                }) { Text("另存新檔") }
                OutlinedButton(onClick = {
                    saveError = null
                    saveName = ProjectStorage.suggestedName()
                    saveAsTemplate = true
                    showSaveDialog = true
                }) { Text("儲存範本") }
            }
            HorizontalDivider()
            Text("開啟或建立", style = MaterialTheme.typography.titleMedium)
            FlowRow(Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box {
                    OutlinedButton(onClick = { showNewChoices = true }) { Text("新專案") }
                    DropdownMenu(expanded = showNewChoices,
                        onDismissRequest = { showNewChoices = false }) {
                        DropdownMenuItem(text = { Text("全空白（無樂器軌）") }, onClick = {
                            showNewChoices = false
                            guardedLoad {
                                looper.newProject(false)
                                projectStorage.beginNew()
                                refreshProjectLibrary()
                                settingsPage = null
                            }
                        })
                        DropdownMenuItem(text = { Text(ProjectStorage.TRACK_TEMPLATE) }, onClick = {
                            showNewChoices = false
                            loadBuiltinTemplate(ProjectStorage.TRACK_TEMPLATE)
                        })
                    }
                }
                Box {
                    OutlinedButton(onClick = { showLoadChoices = true }) { Text("讀取") }
                    DropdownMenu(expanded = showLoadChoices,
                        onDismissRequest = { showLoadChoices = false }) {
                        DropdownMenuItem(text = { Text("所有專案／範本") }, onClick = {
                            showLoadChoices = false
                            projectLibraryVersion++
                            showProjectLibrary = true
                        })
                        DropdownMenuItem(text = { Text("從外部檔案匯入") }, onClick = {
                            showLoadChoices = false
                            guardedLoad { openJson.launch(arrayOf("*/*")) }
                        })
                        DropdownMenuItem(text = { Text(ProjectStorage.DEMO_TEMPLATE) }, onClick = {
                            showLoadChoices = false
                            loadBuiltinTemplate(ProjectStorage.DEMO_TEMPLATE)
                        })
                    }
                }
                OutlinedButton(onClick = {
                    exportSettingsOnly = false
                    createJson.launch(ProjectStorage.suggestedName() +
                        ProjectStorage.PROJECT_EXTENSION)
                }) { Text("匯出 .lvp") }
            }
            val recentProjects = remember(projectLibraryVersion) {
                projectStorage.recent(false, 5)
            }
            val recentTemplates = remember(projectLibraryVersion) {
                projectStorage.recent(true, 5)
            }
            val recentBuiltins = remember(projectLibraryVersion) {
                projectStorage.recentBuiltins()
            }
            Text("最近使用的專案", style = MaterialTheme.typography.titleMedium)
            if (recentProjects.isEmpty()) Text("尚無使用紀錄。",
                style = MaterialTheme.typography.bodySmall)
            recentProjects.forEach { entry ->
                OutlinedButton(onClick = { loadProjectEntry(entry) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text((if (entry.fileName == projectSession.currentProject) "目前 · " else "") +
                        entry.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text("最近使用的範本", style = MaterialTheme.typography.titleMedium)
            if (recentTemplates.isEmpty() && recentBuiltins.isEmpty())
                Text("尚無使用紀錄。", style = MaterialTheme.typography.bodySmall)
            recentTemplates.forEach { entry ->
                OutlinedButton(onClick = { loadProjectEntry(entry) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(entry.displayName + "（音軌範本）",
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            recentBuiltins.forEach { template ->
                OutlinedButton(onClick = { loadBuiltinTemplate(template) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(template + "（內建）",
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text("專案與範本均保存在 LivePerformer 專用資料庫；" +
                "可由 Android Files → LivePerformer 存取。更新只覆寫目前的 .lvp 檔案。",
                style = MaterialTheme.typography.bodySmall)
            Text(message, style = MaterialTheme.typography.bodySmall)
            } else if (settingsPage == SettingsPage.MIDI) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { importMidiRoutes.launch(arrayOf("application/json", "*/*")) }) {
                    Text("匯入路由")
                }
                OutlinedButton(onClick = { exportMidiRoutes.launch("Akai-MPK-MKII.routes.json") }) {
                    Text("匯出路由")
                }
            }
            Text(message, style = MaterialTheme.typography.bodySmall)
                MidiRoutingSettings(loopState, looper, midiDevices, onMessage = { message = it })
            } else if (settingsPage == SettingsPage.SYSTEM_MIDI) {
            Text("CC11 表情：${midiInputProfile.deviceNameContains} / Ch${midiInputProfile.channel}")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("反轉 CC11")
                Switch(checked = midiInputProfile.invertExpression, onCheckedChange = {
                    midiInputProfile = midiInputProfile.copy(invertExpression = it)
                    looper.setInputProfile(midiInputProfile)
                })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { importInputProfile.launch(arrayOf("application/json", "*/*")) }) { Text("匯入輸入設定") }
                OutlinedButton(onClick = {
                    midiInputProfile = MidiInputProfile()
                    looper.setInputProfile(midiInputProfile)
                    message = "已恢復 MPK 預設"
                }) { Text("恢復 MPK 預設") }
            }
            Text(message, style = MaterialTheme.typography.bodySmall)
            MidiSystemPanel(midiDevices, midiLogs, midiClockTarget, sourceNumbers = midiSourceNumbers, onClockTarget = { id ->
                midiClockTarget = id
                midiInputRef.value?.setClockTarget(id)
            })
            } else if (settingsPage == SettingsPage.SYSTEM_AUDIO) {
            Text("監控鍵盤預設音域")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2, 3, 4).forEach { count ->
                    FilterChip(selected = systemMonitorOctaves == count, onClick = {
                        systemMonitorOctaves = count
                        settings.edit().putInt("monitorOctaves", count).apply()
                    }, label = { Text("$count 八度") })
                }
            }
            Text("觸控力度：${velocity.toInt()}")
            Slider(value = velocity, onValueChange = {
                velocity = it
                settings.edit().putFloat("velocity", it).apply()
            }, valueRange = 1f..127f)
            Text("主音量：${(gain * 100).toInt()}%")
            Slider(value = gain, onValueChange = {
                gain = it
                NativeEngine.setGain(it)
                settings.edit().putFloat("gain", it).apply()
            }, valueRange = 0f..1.5f)
            Text("音訊輸出", style = MaterialTheme.typography.titleMedium)
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { showOutputs = !showOutputs }, enabled = !restarting,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (requestedOutputId == 0)
                        "自動跟隨系統（${actualOutputName ?: "確認裝置中…"}）"
                        else outputs.firstOrNull { it.id == requestedOutputId }?.let(::audioOutputName) ?: "確認裝置中…",
                        modifier = Modifier.weight(1f))
                    Text(if (showOutputs) "▲" else "▼")
                }
                DropdownMenu(expanded = showOutputs, onDismissRequest = { showOutputs = false }) {
                    DropdownMenuItem(text = { Text("自動跟隨系統（${actualOutputName ?: "確認裝置中…"}）") }, onClick = {
                        showOutputs = false
                        if (requestedOutputId != 0) {
                            monitor = false
                            requestedOutputId = 0
                            applyInputSettings()
                            routeRevision++
                        }
                    })
                    outputs.forEach { output ->
                        DropdownMenuItem(text = { Text(audioOutputName(output)) }, onClick = {
                            showOutputs = false
                            if (requestedOutputId != output.id) {
                                monitor = false
                                requestedOutputId = output.id
                                applyInputSettings()
                                routeRevision++
                            }
                        })
                    }
                }
            }
            OutlinedButton(onClick = { scanAudioOutputs(); routeRevision++ }, enabled = !restarting) {
                Text(if (restarting) "重新連線中…" else "重新連接音訊")
            }
    
            HorizontalDivider()
            Text("音訊輸入", style = MaterialTheme.typography.titleMedium)
            ExposedDropdownMenuBox(expanded = showInputs, onExpandedChange = { showInputs = it && !measuring && !loopState.armed && !loopState.recording }) {
                OutlinedTextField(value = inputs.firstOrNull { it.id == inputId }?.let { "${it.productName}（ID ${it.id}）" } ?: "自動跟隨系統",
                    onValueChange = {}, readOnly = true, singleLine = true,
                    label = { Text("輸入裝置") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(showInputs) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable))
                ExposedDropdownMenu(expanded = showInputs, onDismissRequest = { showInputs = false }) {
                    DropdownMenuItem(text = { Text("自動跟隨系統") }, onClick = {
                        showInputs = false; inputId = 0; applyInputSettings()
                    })
                    inputs.forEach { device ->
                        DropdownMenuItem(text = { Text("${device.productName}（ID ${device.id}，類型 ${device.type}）") },
                            onClick = { showInputs = false; inputId = device.id; applyInputSettings() })
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("輸入音量監測", Modifier.weight(1f))
                Switch(checked = inputMeter, enabled = !measuring, onCheckedChange = {
                    inputMeter = it
                    if (it) enableInput() else applyInputSettings()
                })
            }
            LinearProgressIndicator(progress = { loopState.inputPeak.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("輸入峰值：${if (loopState.inputPeak > 0f) "%.1f dBFS".format(java.util.Locale.US, 20 * kotlin.math.log10(loopState.inputPeak.toDouble())) else "—"} · ${loopState.inputRoute.ifBlank { "未啟用" }}")
            Text(if (loopState.inputTimestampReliable) "硬體錄音時間戳可用" else "尚無可靠時間戳（使用讀取時間估算）")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("即時監聽（建議使用有線耳機）", Modifier.weight(1f))
                Switch(checked = monitor, enabled = !measuring, onCheckedChange = {
                    monitor = it
                    if (it) enableInput() else applyInputSettings()
                })
            }
            Text("監聽音量：${(monitorGain * 100).toInt()}%")
            Slider(monitorGain, { monitorGain = it; applyInputSettings() }, enabled = !measuring)
            Text("錄音延遲補償：${"%.1f".format(java.util.Locale.US, calibratedOffset + manualOffset)} ms")
            Text("自動校正 ${calibratedOffset} ms · 手動微調 ${manualOffset.toInt()} ms")
            Slider(manualOffset, { manualOffset = it; settings.edit().putFloat("audioManual:${calibrationKey()}", it).apply(); applyInputSettings() },
                valueRange = -100f..100f, enabled = !measuring && !loopState.recording && !loopState.armed)
            Row {
                TextButton(onClick = { manualOffset = 0f; settings.edit().putFloat("audioManual:${calibrationKey()}", 0f).apply(); applyInputSettings() }) { Text("微調歸零") }
                TextButton(onClick = { calibratedOffset = 0f; settings.edit().remove("audioCal:${calibrationKey()}").apply(); applyInputSettings() }) { Text("清除校正") }
            }
            Text("請先指定輸入及輸出裝置，再以回錄測試校正。正值讓錄音提前；自動時間戳與校正值不重複扣除。", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("音訊診斷", style = MaterialTheme.typography.titleMedium)
            Text(audioStatus, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { NativeEngine.midi(NativeEngine.TEST_PULSE, 0, 0, 0) }) { Text("播放測試音") }
                OutlinedButton(onClick = { NativeEngine.midi(NativeEngine.ALL_SOUNDS_OFF, 0, 0, 0) }) {
                    Text("全部停止")
                }
            }
            Text("麥克風回錄延遲（非 MIDI 按鍵延遲）", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = testCount == 3, onClick = { testCount = 3 },
                    enabled = !measuring, label = { Text("3 次") })
                FilterChip(selected = testCount == 5, onClick = { testCount = 5 },
                    enabled = !measuring, label = { Text("5 次") })
            }
            Text(measurement, style = MaterialTheme.typography.bodySmall)
            Button(enabled = !measuring && !loading && !restarting, onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED) runMeasurement()
                else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text(if (measuring) "量測中…" else "自動校正錄音延遲") }
            } else if (settingsPage == SettingsPage.SYSTEM_FONTS) {
            Text("音色庫", style = MaterialTheme.typography.titleMedium)
            fonts.forEach { font ->
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(font.title, modifier = Modifier.weight(1f), maxLines = 1)
                        if (!font.isBundled) {
                            TextButton(onClick = {
                                renameFontCandidate = font
                                renameFontValue = font.title
                            }) { Text("更名") }
                            TextButton(onClick = { deleteCandidate = font }) { Text("刪除") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("鼓 Pad：${looper.drumMapName(font.id)}",
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            drumMapTargetFontId = font.id
                            openDrumMap.launch(arrayOf("application/json", "*/*"))
                        }) { Text("匯入 Map") }
                        if (looper.drumMapName(font.id) != DrumMap.GM.name) {
                            TextButton(onClick = {
                                looper.resetDrumMap(font.id)
                                message = "已還原 ${font.title} 的 GM 鼓組對應"
                            }) { Text("還原 GM") }
                        }
                    }
                }
            }
            Text("Pad 1–8 固定：大鼓、小鼓、閉鈸、開鈸、低通鼓、高通鼓、Ride、Crash。" +
                "內建 GM 對應；其他 SoundFont 可匯入 .drummap.json，" +
                "每套音色庫共用於所有專案。Hi-hat 截音仍依 SoundFont 的排他群組決定。",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !loading && !importing,
                onClick = { picker.launch(arrayOf("*/*")) }) {
                Text("從 Downloads／其他位置匯入 SF2 / SF3 / ZIP / XZ")
            }
            TextButton(enabled = !loading && !importing, onClick = {
                showManagedImport = true
            }) { Text("LivePerformer 待匯入音色（依副檔名篩選）") }
            Text(message, style = MaterialTheme.typography.bodySmall)
            } else {
            Text("鍵盤顯示與映射", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    baseNote = (KeyboardOctaveRange.floorC(baseNote) - 12).coerceAtLeast(0)
                    looper.setKeyboardBase(loopState.selectedId, baseNote)
                }) { Text("− 八度") }
                OutlinedButton(onClick = {
                    baseNote = (KeyboardOctaveRange.floorC(baseNote) + 12).coerceAtMost(96)
                    looper.setKeyboardBase(loopState.selectedId, baseNote)
                }) { Text("+ 八度") }
                Text(MidiPitch.name(baseNote), modifier = Modifier.padding(top = 13.dp))
            }
            val version = remember {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
            }
            Text("LivePerformer v$version", style = MaterialTheme.typography.labelSmall)
            }
            }

        }
    } else {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            PerformancePanel(
                state = loopState, looper = looper, keyboard = keyboard,
                keyboardMode = keyboardMode,
                monitorOctaves = loopState.monitorOctaves.takeIf { it in 2..4 } ?: systemMonitorOctaves,
                onKeyboardMode = {
                    keyboardMode = keyboardMode.next()
                    keyboardOverride = true
                    settings.edit().putBoolean("keyboardOverride", true)
                        .putString("keyboardMode", keyboardMode.name).apply()
                },
                baseNote = baseNote,
                onBaseNote = {
                    val aligned = KeyboardOctaveRange.floorC(it).coerceAtMost(96)
                    baseNote = aligned
                    looper.setKeyboardBase(loopState.selectedId, aligned)
                },
                velocity = velocity.toInt(), volume = gain,
                masterPeak = masterPeak,
                onVolume = {
                    gain = it
                    NativeEngine.setGain(it)
                    settings.edit().putFloat("gain", it).apply()
                },
                onProjectSettings = { settingsPage = SettingsPage.PROJECT },
                onMidiSettings = { settingsPage = SettingsPage.MIDI },
                onSystemSettings = { settingsPage = SettingsPage.SYSTEM },
                onInstrument = {
                    addingInstrument = false
                    showInstrumentPicker = true
                },
                onAddTrack = { showAddTrackChoice = true },
                onRecord = {
                    if (looper.audioPermissionNeeded()) recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                    else looper.recordPause()
                },
                onDelete = { id -> pendingTrackRemoval = id },
                onClear = { id -> pendingTrackClear = id },
                midiMessage = loopState.audioError ?: lastMidiMessage,
                showInputMeter = inputMeter || monitor || loopState.tracks.any { it.isAudio && it.id in loopState.recordingInputIds },
                onRename = { id ->
                    renameTrackId = id
                    renameValue = loopState.tracks.firstOrNull { it.id == id }?.name.orEmpty()
                }
            )
        }
    }

}

