package com.oentap.ledger.auto

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import com.oentap.ledger.R
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.core.base.BaseActivity
import com.oentap.ledger.databinding.AutoConfirmPanelBinding
import com.oentap.ledger.misc.DetailPhotoActivity
import com.oentap.ledger.misc.DetailPhotoStore
import com.oentap.ledger.misc.PhotoPickHelper

/**
 * 确认面板的兜底宿主页（透明 Activity）。
 *
 * 原版在 Activity 上下文里 AutoWidget 就是普通 BottomSheetDialog（BaseBottomSheetDialog.isFromActivity），
 * 这里用透明主题 + 同一个面板布局复刻；悬浮窗不可用时由 [AutoConfirmHost] 拉起，
 * 确认通知点开后也落到这个页面。
 */
class AutoConfirmActivity : BaseActivity() {

    private lateinit var binding: AutoConfirmPanelBinding
    private var controller: AutoConfirmPanelController? = null
    private var model: ParserModel? = null
    private var packageName: String = ""
    private var existingDetailId: Long = 0L
    private lateinit var photoHelper: PhotoPickHelper
    private var photos: List<String> = emptyList()
    private var panelReady = false
    private val photoViewer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.getStringArrayListExtra(DetailPhotoActivity.EXTRA_RESULT)?.let(::updatePhotos)
        }
    }

    override fun initContentView() {
        binding = AutoConfirmPanelBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        photoHelper = PhotoPickHelper.create(this, billPhoto = true, onPicked = { path ->
            if (!path.isNullOrBlank()) updatePhotos(photos + path)
        }, onError = { AutoPipeline.toast(this, getString(it)) })
        savedInstanceState?.getString(EXTRA_MODEL)?.let { intent.putExtra(EXTRA_MODEL, it) }
        if (savedInstanceState != null) intent.removeExtra(EXTRA_PHOTOS)
        if (!readModel(intent)) return
        bindPanel()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        controller?.snapshot()?.let { outState.putString(EXTRA_MODEL, AutoPipeline.encodeModel(it)) }
        super.onSaveInstanceState(outState)
    }

    internal fun editPhotos(paths: List<String>) {
        photos = paths
        if (paths.isEmpty()) photoHelper.showDetailPhotoPicker()
        else photoViewer.launch(DetailPhotoActivity.createIntent(this, ArrayList(paths), 0, 0L, true))
    }

    private fun updatePhotos(paths: List<String>) {
        photos = paths
        if (panelReady) controller?.setPhotos(paths)
    }

    internal fun onPanelReady() {
        panelReady = true
        controller?.setPhotos(photos)
        if (intent.getBooleanExtra(EXTRA_PHOTOS, false)) {
            intent.removeExtra(EXTRA_PHOTOS)
            editPhotos(photos)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!readModel(intent)) return
        controller?.onHostDestroyed()
        controller = null
        // 下一笔可能从收起态、重复账单或编辑面板进入，重新绑定干净的视图树。
        initContentView()
        bindPanel()
        showOverlayTipIfNeeded()
    }

    override fun onBackPressedCompat(): Boolean = controller?.dismissPicker() == true || super.onBackPressedCompat()

    override fun onDestroy() {
        controller?.onHostDestroyed()
        controller = null
        if (!isChangingConfigurations && !panelClosed) AutoConfirmHost.onPanelClosed(this)
        super.onDestroy()
    }

    private fun bindPanel() {
        val current = model ?: return
        panelReady = false
        photos = current.selection?.let(DetailPhotoStore::readDetail).orEmpty()
        AutoConfirmHost.onActivityShown()
        controller = AutoConfirmPanelController(
            context = this,
            binding = binding,
            model = current,
            packageName = packageName,
            existingDetailId = existingDetailId,
            onOpenExisting = { detailId -> AutoConfirmHost.openDetail(this, detailId) },
            onRestart = { AutoConfirmHost.restart(this, current, packageName) },
            onClosed = { finishPanel() }
        ).also { it.bind() }
    }

    override fun onResume() {
        super.onResume()
        if (controller != null) showOverlayTipIfNeeded()
    }

    private fun showOverlayTipIfNeeded() {
        binding.autoWidget.autoConfirmTip.isVisible = existingDetailId <= 0L && !AutoStarter.hasOverlayPermission(this)
        if (!binding.autoWidget.autoConfirmTip.isVisible) return
        binding.autoWidget.tvDragTip.isVisible = false
        binding.autoWidget.autoConfirmTip.setOnClickListener { AutoStarter.openOverlaySettings(this) }
    }

    private fun readModel(intent: Intent?): Boolean {
        val settings = AutoSettings.get(this)
        val json = intent?.getStringExtra(EXTRA_MODEL)?.takeIf { it.isNotEmpty() }
            ?: settings.pendingConfirm
        val parsed = AutoPipeline.decodeModel(json)
        if (parsed == null) {
            Log.w(AutoConfirmHost.TAG, "没有可确认的识别结果，关闭确认页")
            AutoConfirmHost.onPanelClosed(this)
            finish()
            return false
        }
        model = parsed
        packageName = intent?.getStringExtra(EXTRA_PACKAGE)?.takeIf { it.isNotEmpty() }
            ?: settings.pendingConfirmPackage.orEmpty()
        existingDetailId = intent?.getLongExtra(EXTRA_EXISTING, 0L)?.takeIf { it > 0L }
            ?: settings.pendingConfirmExistingId
        return true
    }

    private var panelClosed = false

    private fun finishPanel() {
        panelClosed = true
        AutoConfirmHost.onPanelClosed(this)
        if (!isFinishing) finish()
    }

    companion object {
        internal const val EXTRA_PHOTOS = "auto_confirm_photos"
        private const val EXTRA_MODEL = "auto_confirm_model"
        private const val EXTRA_PACKAGE = "auto_confirm_package"
        private const val EXTRA_EXISTING = "auto_confirm_existing_id"

        fun intentFor(
            context: Context,
            model: ParserModel,
            packageName: String,
            existingDetailId: Long = 0L
        ): Intent =
            Intent(context, AutoConfirmActivity::class.java)
                .putExtra(EXTRA_MODEL, AutoPipeline.encodeModel(model))
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_EXISTING, existingDetailId)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )

        fun start(
            context: Context,
            model: ParserModel,
            packageName: String,
            existingDetailId: Long = 0L
        ): Boolean = try {
            context.startActivity(intentFor(context, model, packageName, existingDetailId))
            true
        } catch (e: Exception) {
            Log.w(AutoConfirmHost.TAG, "确认页启动失败", e)
            false
        }
    }
}
