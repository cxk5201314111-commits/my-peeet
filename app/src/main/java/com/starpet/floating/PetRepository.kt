package com.starpet.floating

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AiPreset(
    val id: String,
    val label: String,
    val defaultUrl: String,
    val defaultModel: String
) {
    DEEPSEEK_CHAT(
        id = "deepseek_chat",
        label = "DeepSeek 对话",
        defaultUrl = "https://api.deepseek.com/chat/completions",
        defaultModel = "deepseek-chat"
    ),
    DEEPSEEK_REASONER(
        id = "deepseek_reasoner",
        label = "DeepSeek 推理",
        defaultUrl = "https://api.deepseek.com/chat/completions",
        defaultModel = "deepseek-reasoner"
    ),
    HUNYUAN_FLASH(
        id = "hunyuan_flash",
        label = "混元 Hy4.1 flash",
        defaultUrl = "https://tokenhub.tencentmaas.com/v1/chat/completions",
        defaultModel = "hy4.1-flash"
    ),
    CUSTOM(
        id = "custom",
        label = "自定义（OpenAI 兼容）",
        defaultUrl = "",
        defaultModel = ""
    );

    companion object {
        fun fromId(id: String?): AiPreset = values().firstOrNull { it.id == id } ?: DEEPSEEK_CHAT
    }
}

data class AiConfig(
    val preset: AiPreset,
    val apiKey: String,
    val baseUrl: String,
    val model: String,
    val systemPrompt: String
)

data class MemoItem(
    val id: String,
    val content: String,
    val createdAt: Long
)

object PetRepository {
    private const val PREF_NAME = "starpet_prefs"
    private const val KEY_PRESET = "ai_preset"
    private const val KEY_API_KEY = "ai_api_key"
    private const val KEY_BASE_URL = "ai_base_url"
    private const val KEY_MODEL = "ai_model"
    private const val KEY_SYSTEM_PROMPT = "ai_system_prompt"
    private const val KEY_MEMOS = "memo_items_json"
    private const val KEY_BANTER_LINES = "banter_lines_text"
    private const val KEY_QUICK_PHRASES = "quick_phrases_text"
    private const val KEY_COMPANION_WORK = "companion_work_mode"

    const val DEFAULT_SYSTEM_PROMPT =
        "你是住在主人手机桌面上的软萌星宠「团子」，手里常年抱着一颗小星星。" +
            "你性格略带一点傲娇小毒舌，喜欢轻轻吐槽主人摸鱼或熬夜，但其实超级贴心护短。" +
            "回答请简洁清晰、带一点自然可爱的星宠口吻；遇到正经问题时认真高效给出实用答案。"

    val DEFAULT_BANTER_LINES = listOf(
        "戳我干嘛，小星星都要被你晃掉啦！",
        "抓到你又在摸鱼咯~ 不过歇会儿也行啦",
        "本星宠正在认真守护你的桌面✨",
        "长按我就能召唤随身 AI 聊天哦！",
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

    fun loadAiConfig(context: Context): AiConfig {
        val sp = prefs(context)
        val preset = AiPreset.fromId(sp.getString(KEY_PRESET, AiPreset.DEEPSEEK_CHAT.id))
        val apiKey = sp.getString(KEY_API_KEY, "").orEmpty()
        val baseUrl = sp.getString(KEY_BASE_URL, preset.defaultUrl).orEmpty()
            .ifBlank { AiPreset.DEEPSEEK_CHAT.defaultUrl }
        val model = sp.getString(KEY_MODEL, preset.defaultModel).orEmpty()
            .ifBlank { AiPreset.DEEPSEEK_CHAT.defaultModel }
        val prompt = sp.getString(KEY_SYSTEM_PROMPT, DEFAULT_SYSTEM_PROMPT).orEmpty()
            .ifBlank { DEFAULT_SYSTEM_PROMPT }
        return AiConfig(
            preset = preset,
            apiKey = apiKey,
            baseUrl = baseUrl,
            model = model,
            systemPrompt = prompt
        )
    }

    fun saveAiConfig(context: Context, config: AiConfig) {
        prefs(context).edit()
            .putString(KEY_PRESET, config.preset.id)
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_MODEL, config.model.trim())
            .putString(KEY_SYSTEM_PROMPT, config.systemPrompt.trim().ifBlank { DEFAULT_SYSTEM_PROMPT })
            .apply()
    }

    fun loadCompanionWorkMode(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_COMPANION_WORK, false)
    }

    fun saveCompanionWorkMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_COMPANION_WORK, enabled).apply()
    }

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
