# 一点记 · OenTap

一点记是一款 Android 记账应用。你可以用不同账本分开记录日常开销、家庭收支和旅行费用，也可以从账户查看每笔资金的来去。

[下载最新 APK](https://github.com/Eddyxyc/OenTap/releases/latest) · [查看版本记录](https://github.com/Eddyxyc/OenTap/releases)

支持 Android 7.0 及以上版本。在最新发布页的 **Assets** 下选择扩展名为 `.apk` 的文件。已安装的用户可在「设置 → 关于一点记 → 检查更新」查看新版本。

<p align="center">
  <a href="docs/screenshots/home.png"><img src="docs/screenshots/home.png" alt="首页的本月结余、最近明细和预算" width="32%"></a>
  <a href="docs/screenshots/entry.png"><img src="docs/screenshots/entry.png" alt="记一笔，选择午餐分类并输入支出金额" width="32%"></a>
  <a href="docs/screenshots/reports.png"><img src="docs/screenshots/reports.png" alt="报表中的支出分类占比和逐月收支趋势" width="32%"></a>
</p>
<p align="center">
  <a href="docs/screenshots/entry-settings.png"><img src="docs/screenshots/entry-settings.png" alt="记账设置中的按钮位置、偏好和报销选项" width="32%"></a>
  <a href="docs/screenshots/bill-import.png"><img src="docs/screenshots/bill-import.png" alt="账单导入，勾选小星记账 .lch 备份" width="32%"></a>
  <a href="docs/screenshots/bill-export.png"><img src="docs/screenshots/bill-export.png" alt="深色模式下自定义账单导出日期范围" width="32%"></a>
</p>

## 日常记账

| 想做什么 | 操作入口 |
| --- | --- |
| 记录支出、收入、转账或借贷 | 点底部「记一笔」，选择交易类型和账户 |
| 查看某天的流水 | 在「首页」打开日历，选择日期 |
| 切换账本或查看隐藏账本 | 点首页左上方的账本名称，选择账本，或点右上角「更多操作 → 查看隐藏账本」 |
| 把明细移到另一个账本 | 在「全部明细」长按一笔记录，点「批量操作」，勾选明细后点「迁移」并选择目标账本 |
| 查看余额、负债或账户明细 | 打开「账户」，点选要查看的账户 |
| 查看收支趋势和分类占比 | 打开「报表」，选择统计时段 |
| 汇总多个账本的收支 | 点「报表」右上角的账本名称，选择要统计的账本或「全部账本」 |
| 管理分类、标签、角色和商家 | 打开「设置 → 账本管理」 |

固定房租、订阅费等重复收支可以在「周期记账」中设置。开启自动记账时，可选择需要识别的应用，按提示授予相关权限。无障碍服务用于识别交易页面，通知使用权用于识别交易通知，悬浮窗用于展示记账确认面板。

## 账户管理

**添加银行卡**　进入「账户 → 添加账户」。添加信用卡时，选择「信用账户」并搜索银行。例如，选择招商银行后，账户默认命名为「招商银行信用卡」。众安银行仅列在「储蓄卡」的 Z 分组下，也可以搜索「眾安銀行」或 `ZA Bank`。

**查看隐藏账户**　进入「账户 → 右上角菜单 → 隐藏账户」，点账户即可查看明细。返回后账户仍然隐藏。要恢复手动隐藏的账户，打开明细页右上角菜单，选择「显示账户」。启用余额为零时自动隐藏的账户会随余额变化自动切换显示状态。

## 账单迁移与备份

在「设置 → 账单导入与导出」选择账单来源。支持微信支付、支付宝、小星记账和通用模板。需要用电子表格整理流水时，可从「账单导出」导出 XLS 或 CSV。

从小星记账迁移 `.lch` 备份时，在「账单导入」选择小星记账 `.lch`，指定文件后即可预览并确认导入。备份使用默认加密时无需输入密码，应用会直接读取。如果曾经自行设置备份密码，则填写原来的密码。空的默认账本和未使用的默认「现金」账户会优先复用，其余账本按原账本新增并保留已有账本；账单、分类、标签、商家、成员、账户、账本封面、周期记账、模板、预算、标签/商家分组和自动记账规则会一并迁移。小星记账的 `.lch` 只包含账本数据库，不包含图片文件：请在预览页的「账单图片」区域选择原备份旁的「账单图片」文件夹（也可选择「数据备份」或「小星记账」文件夹），或选择包含图片的未加密 `.zip` 压缩包，应用会按文件名匹配并复制账单图片、账本自定义封面和账户/分类自定义图标。短信需另行迁移。

从小星记账迁移 XLS 账单时，按以下步骤操作。

1. 在「账单导入」选择小星记账 XLS，指定目标账本，选择文件。
2. 在预览中核对明细和账户。应用会按名称识别账户类型和图标，可以关联已有账户，也可以指定新账户类型。
3. 确认导入后，应用会创建所选明细需要的新账户。

换机或恢复数据时，在「设置 → 数据备份与恢复」创建或选择一点记的 `.oentapbak` 备份。备份可保存在本地，也可以通过 WebDAV 保存到自己的云盘。

## 从源码构建

使用 JDK 21 和 Android SDK Platform 37.2。项目通过 Gradle Wrapper 构建，Java 和 Kotlin 的编译目标为 JVM 17。可在 Android Studio 中打开仓库根目录，也可以在 PowerShell 中运行以下命令。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assemblePreview
```

| 构建类型 | 输出路径 | 用途 |
| --- | --- | --- |
| Debug | `app/build/outputs/apk/debug/app-debug.apk` | 本地调试 |
| Preview | `app/build/outputs/apk/preview/app-preview.apk` | 启用 R8 和资源压缩，使用本机调试签名 |

Android 要求覆盖安装的两个版本使用相同的签名证书。自行构建时，请先核对签名，并在切换签名前备份账本。

## 第三方资源

部分开源组件的版权声明见 [NOTICE](NOTICE)。众安银行标志来自 [ZA Bank 官网](https://bank.za.group/hk/en/)，应用内使用 [WebP 图标](app/src/main/res/drawable-xxhdpi/za_bank.webp)。
