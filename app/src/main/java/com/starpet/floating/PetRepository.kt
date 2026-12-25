package com.starpet.floating

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class ApiTemplate(
    val id: String,
    val label: String,
    val defaultName: String,
    val defaultUrl: String,
    val defaultModel: String,
    val defaultSupportsVision: Boolean
) {
    DEEPSEEK_CHAT(
        id = "deepseek_chat",
        label = "DeepSeek 对话",
        defaultName = "DeepSeek 对话",
        defaultUrl = "https://api.deepseek.com/chat/completions",
        defaultModel = "deepseek-chat",
        defaultSupportsVision = false
    ),
    DEEPSEEK_REASONER(
        id = "deepseek_reasoner",
        label = "DeepSeek 推理",
        defaultName = "DeepSeek 推理",
        defaultUrl = "https://api.deepseek.com/chat/completions",
        defaultModel = "deepseek-reasoner",
        defaultSupportsVision = false
    ),
    HUNYUAN_FLASH(
        id = "hunyuan_flash",
        label = "混元 Hy4 flash（看图）",
        defaultName = "混元 Hy4 flash（TokenHub）",
        defaultUrl = "https://tokenhub.tencentmaas.com/v1/chat/completions",
        defaultModel = "hy4-flash",
        defaultSupportsVision = true
    ),
    ZHIPU_FLASH(
        id = "zhipu_flash",
        label = "智谱免费 Flash",
        defaultName = "智谱免费 Flash",
        defaultUrl = "https://open.bigmodel.cn/api/paas/v4/chat/completions",
        defaultModel = "glm-4-flash",
        defaultSupportsVision = false
    ),
    GOOGLE_AI_STUDIO(
        id = "google_ai_studio",
        label = "Google AI Studio（看图）",
        defaultName = "Google AI Studio",
        defaultUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        defaultModel = "gemini-2.5-flash",
        defaultSupportsVision = true
    ),
    CUSTOM(
        id = "custom",
        label = "自定义 OpenAI 兼容",
        defaultName = "自定义接口",
        defaultUrl = "",
        defaultModel = "",
        defaultSupportsVision = false
    );

    companion object {
        fun fromId(id: String?): ApiTemplate = entries.firstOrNull { it.id == id } ?: DEEPSEEK_CHAT
    }
}

data class ApiProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val systemPrompt: String = PetRepository.DEFAULT_SYSTEM_PROMPT,
    val supportsVision: Boolean = false
)

enum class ScreenshotMode(val id: String, val label: String) {
    CROP_REGION("crop_region", "局部框选模式"),
    FULL_SCREEN("full_screen", "全屏模式");

    companion object {
        fun fromId(id: String?): ScreenshotMode =
            entries.firstOrNull { it.id == id } ?: CROP_REGION
    }
}

enum class CustomAvatarMode(val id: String, val label: String) {
    DEFAULT("default", "内置默认形象"),
    SINGLE_MEDIA("single_media", "一键换图（简单模式）"),
    PER_STATE("per_state", "按状态自定义（进阶模式）");

    companion object {
        fun fromId(id: String?): CustomAvatarMode =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class CustomMediaType(val id: String, val label: String) {
    IMAGE("image", "图片"),
    GIF("gif", "GIF 动图"),
    VIDEO("video", "MP4 视频");

    companion object {
        fun fromId(id: String?): CustomMediaType =
            entries.firstOrNull { it.id == id } ?: IMAGE
    }
}

data class CustomAvatarSlot(
    val filePath: String,
    val mediaType: CustomMediaType,
    val displayName: String = ""
)

data class CustomAvatarConfig(
    val mode: CustomAvatarMode = CustomAvatarMode.DEFAULT,
    val removeWhiteBackground: Boolean = false,
    val singleMedia: CustomAvatarSlot? = null,
    val stateSlots: Map<PetState, CustomAvatarSlot> = emptyMap()
) {
    fun getSummaryText(): String = when (mode) {
        CustomAvatarMode.DEFAULT -> "当前：内置默认星宠形象"
        CustomAvatarMode.SINGLE_MEDIA -> {
            val slot = singleMedia
            if (slot != null) {
                val bgHint = if (removeWhiteBackground) " · 已开去白底" else ""
                "当前：一键换图（${slot.mediaType.label}$bgHint）"
            } else {
                "当前：一键换图模式（尚未选图，回退默认形象）"
            }
        }
        CustomAvatarMode.PER_STATE -> {
            val count = stateSlots.size
            val bgHint = if (removeWhiteBackground) " · 已开去白底" else ""
            if (count > 0) {
                "当前：按状态自定义（已配 $count/5 个状态$bgHint）"
            } else {
                "当前：按状态自定义（尚未配置槽位，回退默认形象）"
            }
        }
    }
}

enum class GestureAction(val id: String, val label: String) {
    NONE("none", "无操作"),
    BANTER("banter", "随机吐槽气泡"),
    OPEN_AI_CHAT("open_ai_chat", "打开 AI 对话窗"),
    OPEN_MEMO("open_memo", "打开闪念速记"),
    SCREENSHOT_SOLVE("screenshot_solve", "搜最新一张截屏（发 AI 解题）"),
    CLIPBOARD_EXPLAIN("clipboard_explain", "读取剪贴板一键解释或翻译"),
    FOCUS_TIMER("focus_timer", "打开专注倒计时"),
    TOGGLE_COMPANION_WORK("toggle_companion_work", "开启或关闭陪伴工作模式"),
    TOGGLE_EDGE_HIDE("toggle_edge_hide", "贴边半隐藏或展开"),
    CYCLE_API_PROFILE("cycle_api_profile", "轮换下一套 API 配置"),
    TOGGLE_LOCK_POSITION("toggle_lock_position", "切换锁定位置"),
    OPEN_MAIN("open_main", "打开主界面");

    companion object {
        fun fromId(id: String?, fallback: GestureAction): GestureAction =
            entries.firstOrNull { it.id == id } ?: fallback
    }
}

data class GestureConfig(
    val singleTap: GestureAction = GestureAction.BANTER,
    val doubleTap: GestureAction = GestureAction.OPEN_MEMO,
    val tripleTap: GestureAction = GestureAction.SCREENSHOT_SOLVE,
    val longPress: GestureAction = GestureAction.OPEN_AI_CHAT
)

data class AppearanceConfig(
    val petScalePercent: Int = 100,
    val baseAlphaPercent: Int = 100,
    val idleFadeEnabled: Boolean = false,
    val idleFadeDelaySec: Int = 20,
    val idleFadeAlphaPercent: Int = 35,
    val wakeOnlyOnFirstTapWhenFaded: Boolean = true,
    val positionLocked: Boolean = false,
    val edgeHalfHideEnabled: Boolean = false,
    val autoHideLandscape: Boolean = false,
    val lowBatteryAlertEnabled: Boolean = true,
    val lowBatteryThreshold: Int = 20,
    val screenshotAutoSolveEnabled: Boolean = true,
    val screenshotMode: ScreenshotMode = ScreenshotMode.CROP_REGION,
    val clipboardPrompt: String = PetRepository.DEFAULT_CLIPBOARD_PROMPT,
    val solvePrompt: String = PetRepository.DEFAULT_SOLVE_PROMPT
)

data class MemoItem(
    val id: String,
    val content: String,
    val createdAt: Long
)

data class FavoriteItem(
    val id: String,
    val questionSummary: String,
    val answerContent: String,
    val modelName: String,
    val createdAt: Long
)

object PetRepository {
    private const val PREF_NAME = "starpet_prefs"

    // V1 legacy keys (kept strictly for seamless V1 -> V2 migration)
    private const val KEY_V1_PRESET = "ai_preset"
    private const val KEY_V1_API_KEY = "ai_api_key"
    private const val KEY_V1_BASE_URL = "ai_base_url"
    private const val KEY_V1_MODEL = "ai_model"
    private const val KEY_V1_SYSTEM_PROMPT = "ai_system_prompt"

    // V2 multi-profile & routing keys
    private const val KEY_API_PROFILES_V2 = "api_profiles_v2_json"
    private const val KEY_DEFAULT_CHAT_PROFILE_ID = "default_chat_profile_id"
    private const val KEY_DEFAULT_VISION_PROFILE_ID = "default_vision_profile_id"

    // Appearance & behavior keys
    private const val KEY_PET_SCALE = "appearance_pet_scale"
    private const val KEY_BASE_ALPHA = "appearance_base_alpha"
    private const val KEY_IDLE_FADE_ENABLED = "appearance_idle_fade_enabled"
    private const val KEY_IDLE_FADE_DELAY_SEC = "appearance_idle_fade_delay_sec"
    private const val KEY_IDLE_FADE_ALPHA = "appearance_idle_fade_alpha"
    private const val KEY_WAKE_ONLY_FIRST_TAP = "appearance_wake_only_first_tap"
    private const val KEY_POSITION_LOCKED = "appearance_position_locked"
    private const val KEY_EDGE_HALF_HIDE = "appearance_edge_half_hide"
    private const val KEY_AUTO_HIDE_LANDSCAPE = "appearance_auto_hide_landscape"
    private const val KEY_LOW_BATTERY_ENABLED = "appearance_low_battery_enabled"
    private const val KEY_LOW_BATTERY_THRESHOLD = "appearance_low_battery_threshold"
    private const val KEY_SCREENSHOT_AUTO_SOLVE = "screenshot_auto_solve_enabled"
    private const val KEY_SCREENSHOT_MODE = "screenshot_solve_mode"
    private const val KEY_HUNYUAN_MODEL_MIGRATED_V3 = "hunyuan_model_migrated_hy4_flash"
    private const val KEY_CLIPBOARD_PROMPT = "prompt_clipboard_explain"
    private const val KEY_SOLVE_PROMPT = "prompt_screenshot_solve"

    // Gesture mapping keys
    private const val KEY_GESTURE_SINGLE = "gesture_single_tap"
    private const val KEY_GESTURE_DOUBLE = "gesture_double_tap"
    private const val KEY_GESTURE_TRIPLE = "gesture_triple_tap"
    private const val KEY_GESTURE_LONG = "gesture_long_press"

    // Existing & new collections
    private const val KEY_MEMOS = "memo_items_json"
    private const val KEY_FAVORITES = "favorite_items_json"
    private const val KEY_BANTER_LINES = "banter_lines_text"
    private const val KEY_QUICK_PHRASES = "quick_phrases_text"
    private const val KEY_COMPANION_WORK = "companion_work_mode"

    // Pet window position & custom avatar keys
    private const val KEY_PET_POS_SAVED = "pet_window_pos_saved"
    private const val KEY_PET_POS_X = "pet_window_pos_x"
    private const val KEY_PET_POS_Y = "pet_window_pos_y"
    private const val KEY_CUSTOM_AVATAR_JSON = "custom_avatar_config_json"

    const val DEFAULT_SYSTEM_PROMPT =
        "你是住在主人手机桌面上的软萌星宠「团子」，手里常年抱着一颗小星星。" +
            "你性格略带一点傲娇小毒舌，喜欢轻轻吐槽主人摸鱼或熬夜，但其实超级贴心护短。" +
            "回答请简洁清晰、带一点自然可爱的星宠口吻；遇到正经问题或解题时认真高效、步骤清晰。"

    const val DEFAULT_CLIPBOARD_PROMPT = "请用通俗简洁的中文解释或翻译以下内容"
    const val DEFAULT_SOLVE_PROMPT = "请一步步解答图中的题目，步骤清晰简洁"

    val DEFAULT_BANTER_LINES = listOf(
        "戳我干嘛，小星星都要被你晃掉啦！",
        "抓到你又在摸鱼咯~ 不过歇会儿也行啦",
        "本星宠正在认真守护你的桌面✨",
        "系统截屏后点「搜一下」气泡就能解题，长按可以随身聊 AI 哦！",
        "双击我记一条闪念，免得转头又忘啦",
        "记得喝口水伸个懒腰，别硬撑着~",
        "再戳我就戴上耳机假装在加班咯",
        "哼，看在你这么可爱的份上再陪你一会儿⭐"
    )

    val DEFAULT_QUICK_PHRASES = listOf(
        "收到，我马上处理！",
        "稍等一下，我核对完回复你~",
        "灵感闪念：",
        "今日待办：",
        "谢谢，麻烦啦！"
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    // ==================== API Profiles & Migration ====================

    @Synchronized
    private fun ensureProfilesInitialized(context: Context) {
        val sp = prefs(context)
        if (sp.contains(KEY_API_PROFILES_V2)) return

        val hasV1Data = sp.contains(KEY_V1_API_KEY) ||
            sp.contains(KEY_V1_BASE_URL) ||
            sp.contains(KEY_V1_MODEL) ||
            sp.contains(KEY_V1_PRESET)

        val initialProfile = if (hasV1Data) {
            val presetId = sp.getString(KEY_V1_PRESET, ApiTemplate.DEEPSEEK_CHAT.id)
            val template = ApiTemplate.fromId(presetId)
            val apiKey = sp.getString(KEY_V1_API_KEY, "").orEmpty().trim()
            val baseUrl = sp.getString(KEY_V1_BASE_URL, template.defaultUrl).orEmpty()
                .trim().ifBlank { ApiTemplate.DEEPSEEK_CHAT.defaultUrl }
            val model = sp.getString(KEY_V1_MODEL, template.defaultModel).orEmpty()
                .trim().ifBlank { ApiTemplate.DEEPSEEK_CHAT.defaultModel }
            val prompt = sp.getString(KEY_V1_SYSTEM_PROMPT, DEFAULT_SYSTEM_PROMPT).orEmpty()
                .trim().ifBlank { DEFAULT_SYSTEM_PROMPT }
            val modelLower = model.lowercase(Locale.ROOT)
            val normalizedModel = if (modelLower == "hy4.1-flash") "hy4-flash" else model
            val inferredVision = template.defaultSupportsVision ||
                modelLower.contains("hy4") ||
                modelLower.contains("hy-4") ||
                modelLower.contains("vision") ||
                modelLower.contains("gemini") ||
                modelLower.contains("-vl") ||
                modelLower.contains("gpt-4o")
            ApiProfile(
                id = UUID.randomUUID().toString(),
                name = "${template.defaultName}（已迁移）",
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = normalizedModel,
                systemPrompt = prompt,
                supportsVision = inferredVision
            )
        } else {
            ApiProfile(
                id = UUID.randomUUID().toString(),
                name = ApiTemplate.DEEPSEEK_CHAT.defaultName,
                baseUrl = ApiTemplate.DEEPSEEK_CHAT.defaultUrl,
                apiKey = "",
                model = ApiTemplate.DEEPSEEK_CHAT.defaultModel,
                systemPrompt = DEFAULT_SYSTEM_PROMPT,
                supportsVision = false
            )
        }

        val editor = sp.edit()
            .putString(KEY_API_PROFILES_V2, serializeProfiles(listOf(initialProfile)))
            .putString(KEY_DEFAULT_CHAT_PROFILE_ID, initialProfile.id)
        if (initialProfile.supportsVision) {
            editor.putString(KEY_DEFAULT_VISION_PROFILE_ID, initialProfile.id)
        }
        editor.apply()
    }

    fun getApiProfiles(context: Context): List<ApiProfile> {
        ensureProfilesInitialized(context)
        migrateLegacyHunyuanModelIfNeeded(context)
        val raw = prefs(context).getString(KEY_API_PROFILES_V2, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        ApiProfile(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            name = obj.optString("name", "未命名档案").ifBlank { "未命名档案" },
                            baseUrl = obj.optString("baseUrl", ""),
                            apiKey = obj.optString("apiKey", ""),
                            model = obj.optString("model", ""),
                            systemPrompt = obj.optString("systemPrompt", DEFAULT_SYSTEM_PROMPT)
                                .ifBlank { DEFAULT_SYSTEM_PROMPT },
                            supportsVision = obj.optBoolean("supportsVision", false)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    private fun migrateLegacyHunyuanModelIfNeeded(context: Context) {
        val sp = prefs(context)
        if (sp.getBoolean(KEY_HUNYUAN_MODEL_MIGRATED_V3, false)) return
        val raw = sp.getString(KEY_API_PROFILES_V2, null)
        if (raw.isNullOrBlank()) {
            sp.edit().putBoolean(KEY_HUNYUAN_MODEL_MIGRATED_V3, true).apply()
            return
        }
        try {
            val arr = JSONArray(raw)
            var changed = false
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val model = obj.optString("model", "").trim()
                if (model.equals("hy4.1-flash", ignoreCase = true)) {
                    obj.put("model", "hy4-flash")
                    changed = true
                } else if (model.equals("hy-4.1-flash", ignoreCase = true)) {
                    obj.put("model", "hy-4-flash")
                    changed = true
                }
                val name = obj.optString("name", "")
                if (name.contains("Hy4.1", ignoreCase = true)) {
                    val updatedName = name
                        .replace("Hy4.1", "Hy4")
                        .replace("hy4.1", "hy4")
                        .replace("HY4.1", "HY4")
                    obj.put("name", updatedName)
                    changed = true
                }
            }
            val editor = sp.edit().putBoolean(KEY_HUNYUAN_MODEL_MIGRATED_V3, true)
            if (changed) {
                editor.putString(KEY_API_PROFILES_V2, arr.toString())
            }
            editor.apply()
        } catch (_: Exception) {
            sp.edit().putBoolean(KEY_HUNYUAN_MODEL_MIGRATED_V3, true).apply()
        }
    }

    private fun serializeProfiles(profiles: List<ApiProfile>): String {
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("baseUrl", p.baseUrl)
                put("apiKey", p.apiKey)
                put("model", p.model)
                put("systemPrompt", p.systemPrompt)
                put("supportsVision", p.supportsVision)
            })
        }
        return arr.toString()
    }

    private fun saveProfilesList(context: Context, profiles: List<ApiProfile>) {
        prefs(context).edit()
            .putString(KEY_API_PROFILES_V2, serializeProfiles(profiles))
            .apply()
        PetStateManager.notifyProfilesChanged()
    }

    fun saveApiProfile(context: Context, profile: ApiProfile): ApiProfile {
        val cleaned = profile.copy(
            name = profile.name.trim().ifBlank { profile.model.trim().ifBlank { "未命名档案" } },
            baseUrl = profile.baseUrl.trim(),
            apiKey = profile.apiKey.trim(),
            model = profile.model.trim(),
            systemPrompt = profile.systemPrompt.trim().ifBlank { DEFAULT_SYSTEM_PROMPT }
        )
        val current = getApiProfiles(context).toMutableList()
        val idx = current.indexOfFirst { it.id == cleaned.id }
        if (idx >= 0) {
            current[idx] = cleaned
        } else {
            current.add(cleaned)
        }
        saveProfilesList(context, current)

        // Maintain valid default routing pointers
        val sp = prefs(context)
        val chatDefaultId = sp.getString(KEY_DEFAULT_CHAT_PROFILE_ID, null)
        if (chatDefaultId.isNullOrBlank() || current.none { it.id == chatDefaultId }) {
            setDefaultChatProfileId(context, cleaned.id)
        }

        val visionDefaultId = sp.getString(KEY_DEFAULT_VISION_PROFILE_ID, null)
        if (visionDefaultId == cleaned.id && !cleaned.supportsVision) {
            // Unset vision default if user unchecked supportsVision
            sp.edit().remove(KEY_DEFAULT_VISION_PROFILE_ID).apply()
            PetStateManager.notifyProfilesChanged()
        } else if (cleaned.supportsVision && (visionDefaultId.isNullOrBlank() || current.none { it.id == visionDefaultId && it.supportsVision })) {
            // Auto-assign first vision-capable profile if none is currently designated
            setDefaultVisionProfileId(context, cleaned.id)
        }

        return cleaned
    }

    fun duplicateApiProfile(context: Context, sourceId: String): ApiProfile? {
        val source = getApiProfiles(context).firstOrNull { it.id == sourceId } ?: return null
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = "${source.name}（副本）"
        )
        return saveApiProfile(context, copy)
    }

    fun deleteApiProfile(context: Context, profileId: String): Boolean {
        val current = getApiProfiles(context)
        val updated = current.filterNot { it.id == profileId }
        if (updated.size == current.size) return false

        val sp = prefs(context)
        val editor = sp.edit()
            .putString(KEY_API_PROFILES_V2, serializeProfiles(updated))

        if (sp.getString(KEY_DEFAULT_CHAT_PROFILE_ID, null) == profileId) {
            val nextChat = updated.firstOrNull()?.id
            if (nextChat != null) editor.putString(KEY_DEFAULT_CHAT_PROFILE_ID, nextChat)
            else editor.remove(KEY_DEFAULT_CHAT_PROFILE_ID)
        }
        if (sp.getString(KEY_DEFAULT_VISION_PROFILE_ID, null) == profileId) {
            val nextVision = updated.firstOrNull { it.supportsVision }?.id
            if (nextVision != null) editor.putString(KEY_DEFAULT_VISION_PROFILE_ID, nextVision)
            else editor.remove(KEY_DEFAULT_VISION_PROFILE_ID)
        }
        editor.apply()
        PetStateManager.notifyProfilesChanged()
        return true
    }

    fun getDefaultChatProfileId(context: Context): String? {
        ensureProfilesInitialized(context)
        return prefs(context).getString(KEY_DEFAULT_CHAT_PROFILE_ID, null)
    }

    fun setDefaultChatProfileId(context: Context, profileId: String) {
        prefs(context).edit().putString(KEY_DEFAULT_CHAT_PROFILE_ID, profileId).apply()
        PetStateManager.notifyProfilesChanged()
    }

    fun getDefaultVisionProfileId(context: Context): String? {
        ensureProfilesInitialized(context)
        return prefs(context).getString(KEY_DEFAULT_VISION_PROFILE_ID, null)
    }

    fun setDefaultVisionProfileId(context: Context, profileId: String) {
        prefs(context).edit().putString(KEY_DEFAULT_VISION_PROFILE_ID, profileId).apply()
        PetStateManager.notifyProfilesChanged()
    }

    fun getDefaultChatProfile(context: Context): ApiProfile? {
        val profiles = getApiProfiles(context)
        if (profiles.isEmpty()) return null
        val defaultId = getDefaultChatProfileId(context)
        return profiles.firstOrNull { it.id == defaultId } ?: profiles.first()
    }

    fun getDefaultVisionProfile(context: Context): ApiProfile? {
        val profiles = getApiProfiles(context)
        val visionId = getDefaultVisionProfileId(context)
        val designated = profiles.firstOrNull { it.id == visionId && it.supportsVision }
        if (designated != null) return designated
        return null
    }

    fun getProfileById(context: Context, id: String?): ApiProfile? {
        if (id.isNullOrBlank()) return null
        return getApiProfiles(context).firstOrNull { it.id == id }
    }

    fun cycleNextChatProfile(context: Context): ApiProfile? {
        val profiles = getApiProfiles(context)
        if (profiles.isEmpty()) return null
        val curId = getDefaultChatProfileId(context)
        val curIdx = profiles.indexOfFirst { it.id == curId }
        val next = profiles[(curIdx + 1) % profiles.size]
        setDefaultChatProfileId(context, next.id)
        return next
    }

    // ==================== Appearance & Behavior ====================

    fun loadAppearanceConfig(context: Context): AppearanceConfig {
        val sp = prefs(context)
        return AppearanceConfig(
            petScalePercent = sp.getInt(KEY_PET_SCALE, 100).coerceIn(30, 200),
            baseAlphaPercent = sp.getInt(KEY_BASE_ALPHA, 100).coerceIn(40, 100),
            idleFadeEnabled = sp.getBoolean(KEY_IDLE_FADE_ENABLED, false),
            idleFadeDelaySec = sp.getInt(KEY_IDLE_FADE_DELAY_SEC, 20).coerceIn(5, 300),
            idleFadeAlphaPercent = sp.getInt(KEY_IDLE_FADE_ALPHA, 35).coerceIn(15, 80),
            wakeOnlyOnFirstTapWhenFaded = sp.getBoolean(KEY_WAKE_ONLY_FIRST_TAP, true),
            positionLocked = sp.getBoolean(KEY_POSITION_LOCKED, false),
            edgeHalfHideEnabled = sp.getBoolean(KEY_EDGE_HALF_HIDE, false),
            autoHideLandscape = sp.getBoolean(KEY_AUTO_HIDE_LANDSCAPE, false),
            lowBatteryAlertEnabled = sp.getBoolean(KEY_LOW_BATTERY_ENABLED, true),
            lowBatteryThreshold = sp.getInt(KEY_LOW_BATTERY_THRESHOLD, 20).coerceIn(5, 50),
            screenshotAutoSolveEnabled = sp.getBoolean(KEY_SCREENSHOT_AUTO_SOLVE, true),
            screenshotMode = ScreenshotMode.fromId(sp.getString(KEY_SCREENSHOT_MODE, null)),
            clipboardPrompt = sp.getString(KEY_CLIPBOARD_PROMPT, DEFAULT_CLIPBOARD_PROMPT)
                .orEmpty().ifBlank { DEFAULT_CLIPBOARD_PROMPT },
            solvePrompt = sp.getString(KEY_SOLVE_PROMPT, DEFAULT_SOLVE_PROMPT)
                .orEmpty().ifBlank { DEFAULT_SOLVE_PROMPT }
        )
    }

    fun saveAppearanceConfig(context: Context, config: AppearanceConfig) {
        prefs(context).edit()
            .putInt(KEY_PET_SCALE, config.petScalePercent.coerceIn(30, 200))
            .putInt(KEY_BASE_ALPHA, config.baseAlphaPercent.coerceIn(40, 100))
            .putBoolean(KEY_IDLE_FADE_ENABLED, config.idleFadeEnabled)
            .putInt(KEY_IDLE_FADE_DELAY_SEC, config.idleFadeDelaySec.coerceIn(5, 300))
            .putInt(KEY_IDLE_FADE_ALPHA, config.idleFadeAlphaPercent.coerceIn(15, 80))
            .putBoolean(KEY_WAKE_ONLY_FIRST_TAP, config.wakeOnlyOnFirstTapWhenFaded)
            .putBoolean(KEY_POSITION_LOCKED, config.positionLocked)
            .putBoolean(KEY_EDGE_HALF_HIDE, config.edgeHalfHideEnabled)
            .putBoolean(KEY_AUTO_HIDE_LANDSCAPE, config.autoHideLandscape)
            .putBoolean(KEY_LOW_BATTERY_ENABLED, config.lowBatteryAlertEnabled)
            .putInt(KEY_LOW_BATTERY_THRESHOLD, config.lowBatteryThreshold.coerceIn(5, 50))
            .putBoolean(KEY_SCREENSHOT_AUTO_SOLVE, config.screenshotAutoSolveEnabled)
            .putString(KEY_SCREENSHOT_MODE, config.screenshotMode.id)
            .putString(KEY_CLIPBOARD_PROMPT, config.clipboardPrompt.trim().ifBlank { DEFAULT_CLIPBOARD_PROMPT })
            .putString(KEY_SOLVE_PROMPT, config.solvePrompt.trim().ifBlank { DEFAULT_SOLVE_PROMPT })
            .apply()
        PetStateManager.notifyAppearanceChanged()
    }

    fun togglePositionLocked(context: Context): Boolean {
        val current = loadAppearanceConfig(context)
        val next = !current.positionLocked
        saveAppearanceConfig(context, current.copy(positionLocked = next))
        return next
    }

    // ==================== Gesture Mapping ====================

    fun loadGestureConfig(context: Context): GestureConfig {
        val sp = prefs(context)
        return GestureConfig(
            singleTap = GestureAction.fromId(sp.getString(KEY_GESTURE_SINGLE, null), GestureAction.BANTER),
            doubleTap = GestureAction.fromId(sp.getString(KEY_GESTURE_DOUBLE, null), GestureAction.OPEN_MEMO),
            tripleTap = GestureAction.fromId(sp.getString(KEY_GESTURE_TRIPLE, null), GestureAction.SCREENSHOT_SOLVE),
            longPress = GestureAction.fromId(sp.getString(KEY_GESTURE_LONG, null), GestureAction.OPEN_AI_CHAT)
        )
    }

    fun saveGestureConfig(context: Context, config: GestureConfig) {
        prefs(context).edit()
            .putString(KEY_GESTURE_SINGLE, config.singleTap.id)
            .putString(KEY_GESTURE_DOUBLE, config.doubleTap.id)
            .putString(KEY_GESTURE_TRIPLE, config.tripleTap.id)
            .putString(KEY_GESTURE_LONG, config.longPress.id)
            .apply()
    }

    fun resetGestureConfig(context: Context): GestureConfig {
        val defaults = GestureConfig()
        saveGestureConfig(context, defaults)
        return defaults
    }

    // ==================== Companion Work Mode ====================

    fun loadCompanionWorkMode(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_COMPANION_WORK, false)
    }

    fun saveCompanionWorkMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_COMPANION_WORK, enabled).apply()
    }

    // ==================== Pet Window Position ====================

    fun loadPetPosition(context: Context): Pair<Int, Int>? {
        val sp = prefs(context)
        if (!sp.getBoolean(KEY_PET_POS_SAVED, false)) return null
        return sp.getInt(KEY_PET_POS_X, 0) to sp.getInt(KEY_PET_POS_Y, 0)
    }

    fun savePetPosition(context: Context, x: Int, y: Int) {
        prefs(context).edit()
            .putBoolean(KEY_PET_POS_SAVED, true)
            .putInt(KEY_PET_POS_X, x)
            .putInt(KEY_PET_POS_Y, y)
            .apply()
    }

    // ==================== Custom Avatar ====================

    fun loadCustomAvatarConfig(context: Context): CustomAvatarConfig {
        val raw = prefs(context).getString(KEY_CUSTOM_AVATAR_JSON, null) ?: return CustomAvatarConfig()
        return try {
            val root = JSONObject(raw)
            val mode = CustomAvatarMode.fromId(root.optString("mode", CustomAvatarMode.DEFAULT.id))
            val removeWhiteBg = root.optBoolean("removeWhiteBackground", false)

            val singleSlot = parseAvatarSlot(root.optJSONObject("singleMedia"))
            val stateSlots = mutableMapOf<PetState, CustomAvatarSlot>()
            val slotsObj = root.optJSONObject("stateSlots")
            if (slotsObj != null) {
                PetState.entries.forEach { state ->
                    val slot = parseAvatarSlot(slotsObj.optJSONObject(state.name))
                    if (slot != null) {
                        stateSlots[state] = slot
                    }
                }
            }
            CustomAvatarConfig(
                mode = mode,
                removeWhiteBackground = removeWhiteBg,
                singleMedia = singleSlot,
                stateSlots = stateSlots
            )
        } catch (e: Exception) {
            AppLogger.w("PetRepository", "Failed to parse custom avatar config, falling back to default", e)
            CustomAvatarConfig()
        }
    }

    fun saveCustomAvatarConfig(context: Context, config: CustomAvatarConfig) {
        val root = JSONObject().apply {
            put("mode", config.mode.id)
            put("removeWhiteBackground", config.removeWhiteBackground)
            config.singleMedia?.let { put("singleMedia", serializeAvatarSlot(it)) }
            val slotsObj = JSONObject()
            config.stateSlots.forEach { (state, slot) ->
                slotsObj.put(state.name, serializeAvatarSlot(slot))
            }
            put("stateSlots", slotsObj)
        }
        prefs(context).edit()
            .putString(KEY_CUSTOM_AVATAR_JSON, root.toString())
            .apply()
        PetStateManager.notifyAvatarChanged()
    }

    fun resetCustomAvatarConfig(context: Context) {
        prefs(context).edit().remove(KEY_CUSTOM_AVATAR_JSON).apply()
        PetStateManager.notifyAvatarChanged()
    }

    private fun parseAvatarSlot(obj: JSONObject?): CustomAvatarSlot? {
        if (obj == null) return null
        val path = obj.optString("filePath", "").trim()
        if (path.isEmpty()) return null
        val mediaType = CustomMediaType.fromId(obj.optString("mediaType", CustomMediaType.IMAGE.id))
        val displayName = obj.optString("displayName", "")
        return CustomAvatarSlot(filePath = path, mediaType = mediaType, displayName = displayName)
    }

    private fun serializeAvatarSlot(slot: CustomAvatarSlot): JSONObject {
        return JSONObject().apply {
            put("filePath", slot.filePath)
            put("mediaType", slot.mediaType.id)
            put("displayName", slot.displayName)
        }
    }

    // ==================== Memos ====================

    fun getMemos(context: Context): List<MemoItem> {
        val raw = prefs(context).getString(KEY_MEMOS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val content = obj.optString("content", "")
                    if (content.isNotBlank()) {
                        add(
                            MemoItem(
                                id = obj.optString("id", UUID.randomUUID().toString()),
                                content = content,
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addMemo(context: Context, content: String): MemoItem? {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        val item = MemoItem(
            id = UUID.randomUUID().toString(),
            content = trimmed,
            createdAt = System.currentTimeMillis()
        )
        val updated = listOf(item) + getMemos(context)
        saveMemos(context, updated)
        PetStateManager.notifyMemosChanged()
        return item
    }

    fun deleteMemo(context: Context, id: String) {
        val updated = getMemos(context).filterNot { it.id == id }
        saveMemos(context, updated)
        PetStateManager.notifyMemosChanged()
    }

    private fun saveMemos(context: Context, memos: List<MemoItem>) {
        val arr = JSONArray()
        memos.forEach { memo ->
            val obj = JSONObject()
            obj.put("id", memo.id)
            obj.put("content", memo.content)
            obj.put("createdAt", memo.createdAt)
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_MEMOS, arr.toString()).apply()
    }

    // ==================== Favorites / Mistake Notebook ====================

    fun getFavorites(context: Context): List<FavoriteItem> {
        val raw = prefs(context).getString(KEY_FAVORITES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val answer = obj.optString("answerContent", "")
                    if (answer.isNotBlank()) {
                        add(
                            FavoriteItem(
                                id = obj.optString("id", UUID.randomUUID().toString()),
                                questionSummary = obj.optString("questionSummary", "AI 问答收藏"),
                                answerContent = answer,
                                modelName = obj.optString("modelName", ""),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addFavorite(
        context: Context,
        questionSummary: String,
        answerContent: String,
        modelName: String
    ): FavoriteItem? {
        val cleanAnswer = answerContent.trim()
        if (cleanAnswer.isEmpty()) return null
        val cleanQuestion = questionSummary.trim().replace("\n", " ").take(80)
            .ifBlank { "AI 问答收藏" }
        val item = FavoriteItem(
            id = UUID.randomUUID().toString(),
            questionSummary = cleanQuestion,
            answerContent = cleanAnswer,
            modelName = modelName.trim(),
            createdAt = System.currentTimeMillis()
        )
        val updated = listOf(item) + getFavorites(context)
        saveFavorites(context, updated)
        PetStateManager.notifyFavoritesChanged()
        return item
    }

    fun deleteFavorite(context: Context, id: String) {
        val updated = getFavorites(context).filterNot { it.id == id }
        saveFavorites(context, updated)
        PetStateManager.notifyFavoritesChanged()
    }

    private fun saveFavorites(context: Context, items: List<FavoriteItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("questionSummary", item.questionSummary)
                put("answerContent", item.answerContent)
                put("modelName", item.modelName)
                put("createdAt", item.createdAt)
            })
        }
        prefs(context).edit().putString(KEY_FAVORITES, arr.toString()).apply()
    }

    fun buildFavoritesMarkdown(items: List<FavoriteItem>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return buildString {
            appendLine("# 星宠错题与收藏本")
            appendLine()
            appendLine("> 导出时间：${fmt.format(Date())} · 共 ${items.size} 条")
            appendLine()
            items.forEachIndexed { idx, item ->
                appendLine("## ${idx + 1}. ${item.questionSummary}")
                appendLine()
                val meta = buildString {
                    append("- 时间：${fmt.format(Date(item.createdAt))}")
                    if (item.modelName.isNotBlank()) append(" · 模型：${item.modelName}")
                }
                appendLine(meta)
                appendLine()
                appendLine(item.answerContent)
                appendLine()
                appendLine("---")
                appendLine()
            }
        }
    }

    fun buildFavoritesPlainText(items: List<FavoriteItem>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return buildString {
            appendLine("星宠错题与收藏本（导出时间：${fmt.format(Date())}，共 ${items.size} 条）")
            appendLine("==========================================")
            appendLine()
            items.forEachIndexed { idx, item ->
                appendLine("【${idx + 1}】${item.questionSummary}")
                append("时间：${fmt.format(Date(item.createdAt))}")
                if (item.modelName.isNotBlank()) append(" | 模型：${item.modelName}")
                appendLine()
                appendLine(item.answerContent)
                appendLine("------------------------------------------")
                appendLine()
            }
        }
    }

    // ==================== Word Banks ====================

    fun getBanterLines(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_BANTER_LINES, null)
        if (raw.isNullOrBlank()) return DEFAULT_BANTER_LINES
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.ifEmpty { DEFAULT_BANTER_LINES }
    }

    fun saveBanterLines(context: Context, rawText: String) {
        prefs(context).edit().putString(KEY_BANTER_LINES, rawText.trim()).apply()
    }

    fun getQuickPhrases(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_QUICK_PHRASES, null)
        if (raw.isNullOrBlank()) return DEFAULT_QUICK_PHRASES
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.ifEmpty { DEFAULT_QUICK_PHRASES }
    }

    fun saveQuickPhrases(context: Context, rawText: String) {
        prefs(context).edit().putString(KEY_QUICK_PHRASES, rawText.trim()).apply()
    }

    fun resetWordBanks(context: Context) {
        prefs(context).edit()
            .remove(KEY_BANTER_LINES)
            .remove(KEY_QUICK_PHRASES)
            .apply()
    }
}
