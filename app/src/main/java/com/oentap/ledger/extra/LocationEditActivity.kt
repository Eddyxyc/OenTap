package com.oentap.ledger.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.ui.ledgerFormActions
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.LocationEntity
import com.oentap.ledger.databinding.LocationEditActivityBinding
import kotlinx.coroutines.launch

/**
 * 记账定位编辑（原版 detail/location/LocationEditActivity，布局 location_edit_activity.xml）。
 *
 * 入参：定位 id（"init"）。出参（RESULT_OK）："result" = 定位 id，调用方据此刷新记一笔的位置文案。
 * 「批量修改相同定位的地址信息」勾选后按经纬度批量更新（原版 LocationEditViewModel.save 的 z4 分支）。
 */
class LocationEditActivity : XxSettingActivity() {

    private lateinit var binding: LocationEditActivityBinding
    private var locationId: Long = 0L
    private var entity: LocationEntity? = null

    override fun initContentView() {
        binding = LocationEditActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.detail_location_edit)
        locationId = intent.getLongExtra(EXTRA_LOCATION_ID, -1L)

        binding.btnSave.setOnClickListener { save() }
        binding.btnSave.visibility = View.GONE
        ledgerFormActions(getString(R.string.action_save), save = ::save)
        load()
    }

    private fun load() {
        if (locationId <= 0L) {
            finish()
            return
        }
        lifecycleScope.launch {
            val location = AppDatabase.get(this@LocationEditActivity).locationDao().find(locationId)
            if (location == null) {
                finish()
                return@launch
            }
            entity = location
            binding.edtName.setText(location.address.orEmpty())
            binding.edtName2.setText(location.addressDetail.orEmpty())
        }
    }

    private fun save() {
        val location = entity ?: return
        val address = binding.edtName.text?.toString()?.trim().orEmpty()
        val detail = binding.edtName2.text?.toString()?.trim().orEmpty()
        val batch = binding.ckbBatch.isChecked
        lifecycleScope.launch {
            if (batch) {
                ExtraRaw.updateLocationsByCoordinate(
                    this@LocationEditActivity,
                    location.latitude,
                    location.longitude,
                    address,
                    detail
                )
            } else {
                ExtraRaw.updateLocation(this@LocationEditActivity, location.id, address, detail)
            }
            setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_LOCATION_ID, location.id))
            finish()
        }
    }

    companion object {
        private const val EXTRA_LOCATION_ID = "init"

        /** 出参：定位 id。 */
        const val RESULT_LOCATION_ID = "result"

        fun create(context: Context, locationId: Long): Intent =
            Intent(context, LocationEditActivity::class.java).putExtra(EXTRA_LOCATION_ID, locationId)

        /** 原版入口：LocationEditActivity.startForResult(detailCreateFragment, locationId, 10)。 */
        @Suppress("DEPRECATION")
        fun startForResult(fragment: Fragment, locationId: Long, requestCode: Int) {
            fragment.startActivityForResult(create(fragment.requireContext(), locationId), requestCode)
        }

        @Suppress("DEPRECATION")
        fun startForResult(activity: Activity, locationId: Long, requestCode: Int) {
            activity.startActivityForResult(create(activity, locationId), requestCode)
        }

        fun start(context: Context, locationId: Long) {
            val intent = create(context, locationId)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
