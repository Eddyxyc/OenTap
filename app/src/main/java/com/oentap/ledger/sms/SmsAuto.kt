package com.oentap.ledger.sms

import android.content.Context
import android.util.Log
import com.oentap.ledger.auto.AutoConfirmHost
import com.oentap.ledger.auto.AutoPipeline
import com.oentap.ledger.auto.parser.ParserModel

/** 短信开关独立于无障碍开关，入账与支付页、通知共用事务和查重。 */
object SmsAuto {

    /** 入账失败（缺类别/账户、金额非法等） */
    const val RESULT_FAILED = 0

    /** 已直接入账 */
    const val RESULT_SAVED = 1

    /** 已存入草稿箱 */
    const val RESULT_DRAFT = 2

    /** 短时间内的重复短信，忽略 */
    const val RESULT_DUPLICATE = 3

    /** 已弹确认面板（原版 setting/auto/j0.java → AutoWidget），等用户点保存 */
    const val RESULT_PANEL = 4

    /** 草稿箱里记录来源用的包名（原版 SmsEntity 没有来源字段，这里给个可读值） */
    const val SOURCE = "短信"

    private const val TAG = "XxSms"

    /**
     * 手动点开某条短信时直接弹确认面板（原版 SmsActivity.parse → j0 → AutoWidget）。
     *
     * 面板关闭（保存/忽略）前不会重复弹，与自动记账走同一套 [AutoConfirmHost]。
     */
    fun showPanel(context: Context, model: ParserModel, existingDetailId: Long = 0L) {
        if (model.entity.amount <= 0.0) return
        AutoConfirmHost.show(context.applicationContext, model, SOURCE, existingDetailId)
    }

    /**
     * 提交一条解析结果。
     *
     * @return [RESULT_SAVED] / [RESULT_DRAFT] / [RESULT_PANEL] / [RESULT_FAILED] / [RESULT_DUPLICATE]
     */
    suspend fun submit(context: Context, model: ParserModel): Int {
        val app = context.applicationContext
        if (model.entity.amount <= 0.0) return RESULT_FAILED
        return try {
            AutoPipeline.process(app, model, SOURCE)
        } catch (e: Exception) {
            Log.w(TAG, "短信入账失败", e)
            RESULT_FAILED
        }
    }
}
