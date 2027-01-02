package com.oentap.ledger.transfer.lch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.appwidget.AppWidget
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.MemberNamesCache
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.main.MainActivity
import com.oentap.ledger.transfer.ExportImportActivity
import com.oentap.ledger.transfer.TransferUi
import com.oentap.ledger.transfer.backup.LocalBackupStore
import com.oentap.ledger.transfer.import.TableReader
import com.oentap.ledger.ui.AmountLabel
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.MenuGlyph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

class LchImportActivity : GlassPage() {
    private var uri: Uri? = null
    private var name by mutableStateOf("")
    private var preview by mutableStateOf<LchPreview?>(null)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    /** 同一份 .lch 已导入过：预览页提示，再次确认会新增一份账本/明细而不是静默覆盖。 */
    private var alreadyImported by mutableStateOf(false)
    private var encrypted by mutableStateOf(false)
    private var enterPassword by mutableStateOf(false)
    private var pendingImages by mutableStateOf(LchImageNeeds())
    private var photoSource by mutableStateOf<LchPhotoSource?>(null)
    private var photoScan by mutableStateOf<LchPhotoScan?>(null)
    private var photoScanning by mutableStateOf(false)
    private var photoRequest by mutableIntStateOf(0)
    private var photoError by mutableStateOf<String?>(null)
    private val password = TextFieldState()
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) {
            photoSource = null
            select(picked)
        }
    }
    private val photoFolderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
            if (picked != null) choosePhotoSource(LchPhotoSource.Folder(picked))
        }
    private val photoArchivePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
            if (picked != null) {
                val displayName = TableReader.displayName(this, picked, "图片.zip")
                if (!displayName.endsWith(".zip", ignoreCase = true)) {
                    photoError = "请选择 .zip 格式的图片压缩包。"
                } else {
                    choosePhotoSource(LchPhotoSource.Archive(picked, displayName))
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        photoSource = restorePhotoSource(savedInstanceState)
        val selected = savedInstanceState?.getString("uri")?.let { Uri.parse(it) } ?: intent.data
        if (selected != null) {
            select(selected)
        } else {
            name = intent.getStringExtra(LOCAL).orEmpty()
            if (name.isNotBlank()) submit(null)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("uri", uri?.toString())
        when (val source = photoSource) {
            is LchPhotoSource.Folder -> {
                outState.putString("photoKind", "folder")
                outState.putString("photoUri", source.treeUri.toString())
            }
            is LchPhotoSource.Archive -> {
                outState.putString("photoKind", "archive")
                outState.putString("photoUri", source.uri.toString())
                outState.putString("photoName", source.name)
            }
            null -> Unit
        }
        super.onSaveInstanceState(outState)
    }

    private fun restorePhotoSource(state: Bundle?): LchPhotoSource? {
        if (state == null) return null
        val raw = state.getString("photoUri") ?: return null
        val selected = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        return when (state.getString("photoKind")) {
            "folder" -> LchPhotoSource.Folder(selected)
            "archive" -> LchPhotoSource.Archive(selected, state.getString("photoName").orEmpty())
            else -> null
        }
    }

    private fun choosePhotoSource(source: LchPhotoSource) {
        val selected = when (source) {
            is LchPhotoSource.Folder -> source.treeUri
            is LchPhotoSource.Archive -> source.uri
        }
        try {
            contentResolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        photoError = null
        photoScan = null
        photoSource = source
        // 同一个文件夹补齐图片后也需要重新匹配。
        photoRequest++
        photoScanning = true
    }

    private fun select(picked: Uri) {
        password.edit { replace(0, length, "") }
        preview = null
        encrypted = false
        enterPassword = false
        error = null
        alreadyImported = false
        pendingImages = LchImageNeeds()
        photoScanning = false
        photoScan = null
        photoError = null
        uri = picked
        name = if (picked.scheme == "content") TableReader.displayName(this, picked, "备份.lch") else ""
        if (!name.endsWith(".lch", true)) {
            uri = null
            name = ""
            error = "请选择 .lch 备份文件。"
        } else {
            submit(null)
        }
    }

    @Composable
    override fun Content() {
        val data = preview
        val colors = MiuixTheme.colorScheme
        val group = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)
        LaunchedEffect(data?.fingerprint, photoSource, photoRequest) {
            val source = photoSource
            val wanted = pendingImages.names
            if (data == null || source == null || wanted.isEmpty()) {
                photoScan = null
                photoScanning = false
                return@LaunchedEffect
            }
            photoScan = null
            photoScanning = true
            try {
                photoScan = withContext(Dispatchers.IO) {
                    LchPhotoScanner.scan(this@LchImportActivity, source, wanted)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                photoError = "读取所选图片失败，请重新选择。"
            } finally {
                photoScanning = false
            }
        }
        Page(if (data != null) "备份预览" else getString(R.string.import_lch), bottomBar = {
            ImportAction(data)
        }) {
            item {
                Card(group.padding(top = 10.dp)) {
                    ArrowPreference(
                        title = if (name.isBlank()) "选择备份文件" else getString(R.string.import_lch),
                        summary = name.ifBlank { "从本机或云盘选取 .lch 文件" },
                        startAction = {
                            Box(Modifier.padding(end = 6.dp)) { MenuGlyph(R.drawable.ot_archive, Color(0xFF5968EA)) }
                        },
                        endActions = {
                            if (name.isNotBlank()) Text("更换", Modifier.padding(end = 4.dp),
                                color = colors.primary, fontSize = 15.sp)
                        },
                        enabled = !busy,
                        onClick = { picker.launch(arrayOf("*/*")) }
                    )
                    if (enterPassword && data == null) {
                        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                            Text("备份密码", fontSize = 17.sp)
                            BasicSecureTextField(state = password, enabled = !busy,
                                textObfuscationMode = TextObfuscationMode.Hidden,
                                textStyle = TextStyle(fontSize = 17.sp, color = colors.onSurface),
                                cursorBrush = SolidColor(colors.primary),
                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                                    .background(colors.surface, RoundedCornerShape(14.dp)).padding(16.dp)
                                    .semantics { contentDescription = "备份密码" })
                        }
                    }
                }
                error?.let { LedgerNotice(it, group, error = !encrypted || enterPassword) }
                if (data != null && alreadyImported) {
                    LedgerNotice(
                        "这份备份已经导入过。继续导入会新增一份账本和明细，不会删除上次导入的数据。",
                        group
                    )
                }
                if (encrypted && data == null && !busy) {
                    TextButton(text = "改用小星记账 .xls 导入", modifier = group.fillMaxWidth(),
                        colors = if (enterPassword) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            startActivity(Intent(this@LchImportActivity, ExportImportActivity::class.java)
                                .putExtra(ExportImportActivity.EXTRA_XLS, true))
                            finish()
                        })
                    if (!enterPassword) {
                        TextButton(text = "我有备份密码", modifier = group.fillMaxWidth(), onClick = {
                            error = null
                            enterPassword = true
                        })
                    }
                }
            }
            if (data != null) {
                item {
                    SmallTitle("${data.sourceBookIds.size} 个账本 · ${data.count} 笔明细")
                    Card(group) {
                        for (id in data.sourceBookIds) {
                            BookRow(data.name(id), data.books[id].orEmpty())
                        }
                    }
                    if (data.deleted > 0) {
                        Text("将一并恢复回收站中的 ${data.deleted} 笔记录", group.padding(horizontal = 8.dp),
                            fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                    }
                }
                if (pendingImages.names.isNotEmpty()) {
                    item {
                        SmallTitle("待匹配的图片")
                        Card(group) { PhotoOptions(pendingImages) }
                    }
                }
                if (data.remotePhotoCount > 0) {
                    item {
                        Text("将保留 ${data.remotePhotoCount} 张网络图片的链接。", group.padding(horizontal = 8.dp),
                            fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                    }
                }
                item {
                    Text("优先复用空的默认账本和默认现金账户，其余账本按原账本新增，已有账本会保留。会同时迁移周期记账、模板、预算、标签/商家分组和自动记账规则。",
                        group.padding(horizontal = 8.dp), color = colors.onSurfaceVariantSummary,
                        fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
    }

    @Composable
    private fun ImportAction(data: LchPreview?) {
        if (name.isBlank() || (data == null && encrypted && !enterPassword && !busy)) return
        val label = when {
            photoScanning && data != null -> "正在匹配图片…"
            busy && data != null -> "正在导入…"
            busy -> "正在读取…"
            data == null -> "读取并预览"
            else -> "确认导入 ${data.count} 笔"
        }
        Box(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface)
            .navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            TextButton(text = label, modifier = Modifier.fillMaxWidth(),
                enabled = !busy && !photoScanning && (data != null || !enterPassword || password.text.isNotEmpty()),
                colors = ButtonDefaults.textButtonColorsPrimary(), onClick = { submit(data) })
        }
    }

    @Composable
    private fun BookRow(title: String, rows: List<LchRow>) {
        val colors = MiuixTheme.colorScheme
        val dates = remember(rows) {
            var first = Long.MAX_VALUE
            var last = 0L
            for (row in rows) {
                val time = row.long("time")
                if (time <= 0L) continue
                first = minOf(first, time)
                last = maxOf(last, time)
            }
            if (last == 0L) null else {
                val from = TransferUi.dateText(first)
                val to = TransferUi.dateText(last)
                if (from == to) from else "$from 至 $to"
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ot_book), null, Modifier.size(34.dp)
                .background(colors.primary.copy(.11f), CircleShape).padding(7.dp), tint = colors.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                if (dates != null) Text(dates, color = colors.onSurfaceVariantSummary, fontSize = 13.sp)
            }
            AmountLabel("${rows.size} 笔", size = 16.sp, color = MiuixTheme.colorScheme.primary)
        }
    }

    @Composable
    private fun PhotoOptions(needs: LchImageNeeds) {
        val colors = MiuixTheme.colorScheme
        val selected = photoSource
        val scan = photoScan
        Column(Modifier.fillMaxWidth().padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val summary = buildList {
                if (needs.bills.isNotEmpty()) add("账单图片 ${needs.bills.size} 张")
                if (needs.categories.isNotEmpty()) add("分类图标 ${needs.categories.size} 个")
                if (needs.accounts.isNotEmpty()) add("账户图标 ${needs.accounts.size} 个")
                if (needs.covers.isNotEmpty()) add("账本封面 ${needs.covers.size} 张")
            }.joinToString(" · ")
            Text(summary, Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 22.sp)
            PhotoChoice(R.drawable.ot_camera, "选择图片文件夹", selected is LchPhotoSource.Folder,
                scan?.displayName?.takeIf { selected is LchPhotoSource.Folder }) {
                photoFolderPicker.launch(null)
            }
            PhotoChoice(R.drawable.ot_archive, "选择图片压缩包（.zip）", selected is LchPhotoSource.Archive,
                (selected as? LchPhotoSource.Archive)?.name) {
                photoArchivePicker.launch(arrayOf(
                    "application/zip", "application/x-zip-compressed", "application/octet-stream"
                ))
            }
            val failed = photoError != null || scan?.let { !it.readable || it.matched.isEmpty() } == true
            Text(photoStatus(needs.names.size), Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                color = if (failed) colors.error else colors.onSurfaceVariantSummary,
                fontSize = 14.sp, lineHeight = 20.sp)
        }
    }

    @Composable
    private fun PhotoChoice(icon: Int, title: String, active: Boolean, file: String?, onClick: () -> Unit) {
        val colors = MiuixTheme.colorScheme
        val accent = MiuixTheme.colorScheme.primary
        val shape = RoundedCornerShape(13.dp)
        val highlight = if (active) Modifier.background(accent.copy(.15f)).border(1.5.dp, accent, shape) else Modifier
        Row(Modifier.fillMaxWidth().clip(shape).then(highlight).semantics { selected = active }
            .clickable(enabled = !busy && !photoScanning, role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = accent)
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                if (!file.isNullOrBlank()) Text(file, color = colors.onSurfaceVariantSummary, fontSize = 13.sp)
            }
            if (active) {
                Text("更换", color = accent, fontSize = 14.sp)
                Icon(painterResource(R.drawable.ot_check), null,
                    Modifier.size(23.dp).background(accent, CircleShape).padding(3.dp),
                    tint = MiuixTheme.colorScheme.onPrimary)
            } else {
                Icon(painterResource(R.drawable.ot_arrow), null, Modifier.size(16.dp), tint = colors.onSurfaceVariantSummary)
            }
        }
    }

    private fun photoStatus(total: Int): String {
        photoError?.let { return it }
        if (photoSource == null) {
            return "可选含原图的文件夹或未加密的 ZIP，按文件名匹配。也可以直接导入账本。"
        }
        if (photoScanning) return "正在匹配图片…"
        val scan = photoScan ?: return "正在准备…"
        return when {
            !scan.readable -> "无法读取所选内容，请重新选择。"
            scan.matched.isEmpty() -> "未找到匹配图片（0/$total）。"
            scan.missing.isEmpty() -> "已匹配全部 $total 张图片，确认导入时会复制到一点记。"
            else -> "已匹配 ${scan.matched.size}/$total 张，缺少 ${scan.missing.size} 张。"
        }
    }

    private fun submit(data: LchPreview?) {
        if (busy || (data != null && photoScanning)) return
        busy = true
        error = null
        val selected = uri
        val fileName = name
        val selectedPhotos = if (data != null) photoScan else null
        val key = CharArray(password.text.length) { password.text[it] }
        password.edit { replace(0, length, "") }
        lifecycleScope.launch {
            try {
                val db = AppDatabase.get(applicationContext)
                if (data == null) {
                    val loaded = withContext(Dispatchers.IO) {
                        val stream = if (selected != null) contentResolver.openInputStream(selected)
                            else LocalBackupStore.openInput(applicationContext, fileName)
                        if (stream == null) throw ImportProblem("无法打开文件，请重新选择。")
                        stream.use { LchArchive.read(cacheDir, it, key) }
                    }
                    alreadyImported = withContext(Dispatchers.IO) {
                        LchImporter(db, loaded, context = this@LchImportActivity).isAlreadyImported()
                    }
                    pendingImages = withContext(Dispatchers.IO) {
                        LchPhotoImporter(applicationContext, null, loaded.fingerprint).pendingImages(loaded.imageNeeds)
                    }
                    if (pendingImages.names.isEmpty()) photoSource = null
                    photoScanning = photoSource != null
                    preview = loaded
                } else {
                    val photoSink = LchPhotoImporter(applicationContext, selectedPhotos, data.fingerprint)
                    val result = withContext(Dispatchers.IO) {
                        LchImporter(db, data, photoSink, this@LchImportActivity).save(allowDuplicate = alreadyImported)
                    }
                    Settings.get(this@LchImportActivity).currentBookId = result.bookId
                    MemberNamesCache.refreshAsync(applicationContext)
                    runCatching { AppWidget.refresh(applicationContext) }
                    val message = buildString {
                        append("已导入 ").append(result.details).append(" 笔账单")
                        if (result.photos > 0) append("，").append(result.photos).append(" 张图片")
                        if (result.missingPhotos > 0) {
                            if (selectedPhotos == null) {
                                if (photoSource != null) {
                                    append("，图片匹配失败（").append(result.missingPhotos).append(" 张未导入）")
                                } else {
                                    append("，未选择图片文件夹或压缩包（")
                                        .append(result.missingPhotos).append(" 张未导入）")
                                }
                            } else {
                                append("，缺少 ").append(result.missingPhotos).append(" 张图片")
                            }
                        }
                    }
                    Toast.makeText(this@LchImportActivity, message, Toast.LENGTH_LONG).show()
                    startActivity(Intent(this@LchImportActivity, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_IMPORTED_BOOK, true))
                    finish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportProblem) {
                if (e.encrypted) encrypted = true
                error = e.message
            } catch (e: Exception) {
                error = if (data == null) "读取备份失败，请检查文件和授权。" else "导入失败，请检查剩余存储空间。"
            } finally {
                key.fill(0.toChar())
                busy = false
            }
        }
    }

    companion object {
        private const val LOCAL = "localBackup"
        fun start(context: Context, uri: Uri? = null, local: String? = null) {
            val intent = Intent(context, LchImportActivity::class.java).apply {
                if (uri != null) {
                    data = uri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (local != null) putExtra(LOCAL, local)
            }
            context.startActivity(intent)
        }
    }
}
