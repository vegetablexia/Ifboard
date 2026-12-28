/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * Ifboard: 「密码与自动填充」分类页（系统内嵌自动填充 + WebDAV KeePass 密码库）
 */
package org.fcitx.fcitx5.android.ui.main.settings.category

import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.ifboard.vault.VaultRepository
import org.fcitx.fcitx5.android.ifboard.vault.VaultSettings
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.lazyRoute

class CategoryAutofillFragment : CategoryPreferenceFragment(AppPrefs.getInstance().keyboard) {

    private val args by lazyRoute<SettingsRoute.CategoryAutofill>()

    override fun highlightTargetKey(): String? = args.highlightKey

    override fun buildPreferenceScreen(screen: PreferenceScreen) {
        val kb = AppPrefs.getInstance().keyboard
        screen.addSection("自动填充") {
            addManaged(kb, "inline_suggestions", "ifb_inline_suggestions_compact", "ifb_inline_suggestions_place")
        }
        screen.addSection("密码框") {
            addManaged(kb, "toolbar_num_row_on_password")
        }

        buildVaultSection(screen)
    }

    private fun buildVaultSection(screen: PreferenceScreen) {
        val ctx = requireContext()
        val sp = VaultSettings.prefs(ctx)

        val cat = PreferenceCategory(ctx)
        cat.title = "KeePass 密码库（WebDAV）"
        cat.isIconSpaceReserved = false
        screen.addPreference(cat)

        fun stringPref(key: String, title: String, hint: String) {
            cat.addPreference(EditTextPreference(ctx).apply {
                this.key = "vault_pref_$key"
                isPersistent = false
                isIconSpaceReserved = false
                isSingleLineTitle = true
                this.title = title
                dialogTitle = title
                val cur = sp.getString(key, "").orEmpty()
                text = cur
                summary = cur.ifBlank { hint }
                setOnPreferenceChangeListener { _, newValue ->
                    val v = newValue.toString().trim()
                    sp.edit().putString(key, v).apply()
                    text = v
                    summary = v.ifBlank { hint }
                    VaultSettings.clearSessionCacheMeta(ctx)
                    true
                }
            })
        }

        cat.addPreference(SwitchPreferenceCompat(ctx).apply {
            key = "vault_pref_switch_enabled"
            isPersistent = false
            isIconSpaceReserved = false
            title = "启用键盘密码库"
            summary = "开启后输入框聚焦时键盘上方出现密码库入口，指纹或主密码解锁后直接填入，无需跳转到密码管理器"
            isChecked = sp.getBoolean(VaultSettings.KEY_ENABLED, false)
            setOnPreferenceChangeListener { _, newValue ->
                val v = newValue as Boolean
                sp.edit().putBoolean(VaultSettings.KEY_ENABLED, v).apply()
                if (!v) VaultRepository.lock()
                true
            }
        })

        stringPref(VaultSettings.KEY_URL, "WebDAV 服务器地址", "例如 https://dav.jianguoyun.com/dav/")
        stringPref(VaultSettings.KEY_USER, "WebDAV 用户名", "点击填写用户名")
        stringPref(VaultSettings.KEY_PATH, ".kdbx 文件路径", "例如 Passwords.kdbx 或 keepass/Passwords.kdbx（也可填完整 https 链接）")

        cat.addPreference(Preference(ctx).apply {
            key = "vault_pref_password"
            isIconSpaceReserved = false
            title = "WebDAV 密码（或应用专用密码）"
            summary = if (VaultSettings.webdavPassword(ctx).isNotBlank()) "已设置（Keystore 加密保存）" else "未设置，点击填写"
            setOnPreferenceClickListener {
                showVaultPasswordDialog { text ->
                    VaultSettings.passwordDataStore(ctx).putString("password", text)
                    this.summary = if (text.isNotBlank()) "已设置（Keystore 加密保存）" else "未设置，点击填写"
                    VaultSettings.clearSessionCacheMeta(ctx)
                }
                true
            }
        })

        cat.addPreference(Preference(ctx).apply {
            key = "vault_pref_copy_sync"
            isIconSpaceReserved = false
            title = "填入与词库同步相同的 WebDAV 账号"
            summary = "从「同步与传输」里已配好的 WebDAV 配置复制地址、用户名和密码（kdbx 路径仍需单独填）"
            setOnPreferenceClickListener {
                if (VaultSettings.copyFromSyncAccount(ctx)) {
                    refreshVaultSummaries(cat)
                    Toast.makeText(ctx, "已填入同步账号，请补上 .kdbx 文件路径", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(ctx, "未找到已配置好的同步 WebDAV 账号", Toast.LENGTH_LONG).show()
                }
                true
            }
        })

        cat.addPreference(Preference(ctx).apply {
            key = "vault_pref_test_download"
            isIconSpaceReserved = false
            title = "测试连接并下载 kdbx"
            summary = "连接服务器下载一次文件（不需要主密码），验证地址、账号和文件路径是否正确"
            setOnPreferenceClickListener {
                testVaultDownload()
                true
            }
        })

        cat.addPreference(SwitchPreferenceCompat(ctx).apply {
            key = "vault_pref_switch_bio"
            isPersistent = false
            isIconSpaceReserved = false
            title = "指纹/人脸快速解锁"
            summary = "主密码验证成功后可用指纹或人脸解锁密码库（Android Keystore 硬件保护）"
            isChecked = sp.getBoolean(VaultSettings.KEY_BIOMETRIC, true)
            setOnPreferenceChangeListener { _, newValue ->
                val v = newValue as Boolean
                sp.edit().putBoolean(VaultSettings.KEY_BIOMETRIC, v).apply()
                true
            }
        })

        cat.addPreference(ListPreference(ctx).apply {
            key = "vault_pref_timeout"
            isPersistent = false
            isIconSpaceReserved = false
            title = "解锁后保持时间"
            val cur = sp.getString(VaultSettings.KEY_TIMEOUT_MIN, "30") ?: "30"
            fun desc(v: String) = if (v == "0") {
                "永久（本次键盘运行期间不锁，重启进程/清后台后再输密码或指纹）"
            } else "超过 $v 分钟未使用就锁定"
            summary = "当前：" + desc(cur)
            dialogTitle = "解锁后保持时间"
            entries = arrayOf("5 分钟", "15 分钟", "30 分钟", "60 分钟", "永久（每次启动键盘再解锁）")
            entryValues = arrayOf("5", "15", "30", "60", "0")
            value = cur
            setOnPreferenceChangeListener { _, newValue ->
                val v = newValue.toString()
                sp.edit().putString(VaultSettings.KEY_TIMEOUT_MIN, v).apply()
                summary = "当前：" + desc(v)
                true
            }
        })

        cat.addPreference(Preference(ctx).apply {
            key = "vault_pref_a11y"
            isIconSpaceReserved = false
            title = "浏览器按网址自动匹配（开启网址识别无障碍）"
            fun a11ySummary(): String = if (org.fcitx.fcitx5.android.ifboard.vault.VaultUrlAccessibilityService.isAccessibilityServiceEnabled(ctx)) {
                "已开启 · 浏览器地址栏网址会自动用于匹配密码库条目"
            } else {
                "未开启 · 点击跳转到系统无障碍设置，找到「密码库网址自动识别」并开启"
            }
            summary = a11ySummary()
            setOnPreferenceClickListener {
                runCatching {
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    Toast.makeText(ctx, "请在列表中找到「密码库网址自动识别」并开启", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(ctx, "无法打开无障碍设置，请手动到系统设置里开启", Toast.LENGTH_LONG).show()
                }
                true
            }
        })

        cat.addPreference(Preference(ctx).apply {
            key = "vault_pref_usage_help"
            isIconSpaceReserved = false
            title = "怎么用钥匙键和按网址自动选密码"
            summary = "解锁后点工具栏钥匙图标，会在工具栏原位显示一条「密码候选条」（不增加高度、不挡输入框、不遮键盘）：密码框点候选直接填密码，普通框点填账号。点右侧「搜索」可用键盘输入关键字过滤，点「列表」才展开大面板。开启上方「网址识别无障碍」后浏览器可按当前网址自动匹配；未开启时也可用「分享 → 填入密码（Ifboard 密码库）」带入网址。密码库会记住每个网站/应用上次选用的账号并排在第一位。"
        })
    }

    override fun onResume() {
        super.onResume()
        val ctx = context ?: return
        val p = findPreference<Preference>("vault_pref_a11y")
        if (p != null) {
            p.summary = if (org.fcitx.fcitx5.android.ifboard.vault.VaultUrlAccessibilityService.isAccessibilityServiceEnabled(ctx)) {
                "已开启 · 浏览器地址栏网址会自动用于匹配密码库条目"
            } else {
                "未开启 · 点击跳转到系统无障碍设置，找到「密码库网址自动识别」并开启"
            }
        }
    }

    private fun refreshVaultSummaries(cat: PreferenceGroup) {
        val ctx = requireContext()
        val sp = VaultSettings.prefs(ctx)
        for (i in 0 until cat.preferenceCount) {
            val p = cat.getPreference(i) ?: continue
            when (p.title?.toString()) {
                "WebDAV 服务器地址" -> p.summary = sp.getString(VaultSettings.KEY_URL, "").orEmpty().ifBlank { "例如 https://dav.jianguoyun.com/dav/" }
                "WebDAV 用户名" -> p.summary = sp.getString(VaultSettings.KEY_USER, "").orEmpty().ifBlank { "点击填写用户名" }
                ".kdbx 文件路径" -> p.summary = sp.getString(VaultSettings.KEY_PATH, "").orEmpty().ifBlank { "例如 Passwords.kdbx 或 keepass/Passwords.kdbx（也可填完整 https 链接）" }
                "WebDAV 密码（或应用专用密码）" -> p.summary =
                    if (VaultSettings.webdavPassword(ctx).isNotBlank()) "已设置（Keystore 加密保存）" else "未设置，点击填写"
            }
        }
    }

    private fun showVaultPasswordDialog(onConfirm: (String) -> Unit) {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(VaultSettings.webdavPassword(ctx))
            hint = "输入 WebDAV 应用专用密码"
        }
        AlertDialog.Builder(ctx)
            .setTitle("WebDAV 密码")
            .setView(input)
            .setPositiveButton("保存") { _, _ -> onConfirm(input.text.toString()) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun testVaultDownload() {
        val ctx = requireContext()
        if (VaultSettings.webdavUrl(ctx).isBlank() || VaultSettings.kdbxPath(ctx).isBlank()) {
            Toast.makeText(ctx, "请先填写 WebDAV 地址和 .kdbx 文件路径", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(ctx, "正在连接 WebDAV 下载测试…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            VaultRepository.testDownload(ctx).fold(
                { okMsg -> Toast.makeText(ctx, okMsg, Toast.LENGTH_LONG).show() },
                { err -> Toast.makeText(ctx, "连接失败：${err.message ?: err.toString()}", Toast.LENGTH_LONG).show() }
            )
        }
    }
}
