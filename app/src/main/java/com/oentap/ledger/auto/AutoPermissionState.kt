package com.oentap.ledger.auto

/** 每次回到设置页都重新读取系统授权，不能用“已跳转到设置”推断授权成功。 */
internal data class AutoPermissionState(
    val hasSources: Boolean = false,
    val accessibility: Boolean = false,
    val confirmPanel: Boolean = false,
    val overlay: Boolean = false,
    val notificationAccess: Boolean = false,
    val notifications: Boolean = false
) {
    val needsOverlay: Boolean get() = confirmPanel && !overlay

    enum class Step(val label: String) {
        SOURCES("选择识别应用"),
        ACCESSIBILITY("开启无障碍服务"),
        RECEIVE_SMS("允许接收短信"),
        SKIP_OPTIONAL("跳过可选权限并开启"),
        ENABLE_SMS("开启短信识别"),
        ENABLE("开启自动记账")
    }

    val nextStep: Step get() = when {
        !hasSources -> Step.SOURCES
        !accessibility -> Step.ACCESSIBILITY
        needsOverlay || !notificationAccess || !notifications -> Step.SKIP_OPTIONAL
        else -> Step.ENABLE
    }

    fun smsStep(receiveSms: Boolean): Step = when {
        !receiveSms -> Step.RECEIVE_SMS
        needsOverlay || !notifications -> Step.SKIP_OPTIONAL
        else -> Step.ENABLE_SMS
    }
}
