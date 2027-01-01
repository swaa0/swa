package com.example.svadvisor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class AutoSyncManager(private val context: Context) {

    companion object {
        private val SOURCE_URLS = listOf(
            "https://raw.githubusercontent.com/swaa0/swa/main/catalog_latest.json",
            "https://cdn.jsdelivr.net/gh/swaa0/swa@main/catalog_latest.json"
        )
        private const val CACHE_FILE_NAME = "catalog_cache.json"
        private const val CONNECT_TIMEOUT_MS = 4000
        private const val READ_TIMEOUT_MS = 5000
    }

    private val cacheFile: File
        get() = File(context.filesDir, CACHE_FILE_NAME)

    private var cachedBundle: CatalogBundle = defaultBundle()
    private var lastStatus: SyncStatus = SyncStatus(
        state = "初期内蔵データ",
        cardCount = cachedBundle.cards.size,
        archetypeCount = cachedBundle.archetypes.size,
        version = cachedBundle.version
    )

    fun currentBundle(): CatalogBundle = cachedBundle
    fun currentStatus(): SyncStatus = lastStatus

    fun loadCachedImmediately(): CatalogBundle {
        if (cacheFile.exists()) {
            runCatching {
                val raw = cacheFile.readText()
                val parsed = parseCatalogJson(raw)
                cachedBundle = parsed
                lastStatus = SyncStatus(
                    state = "キャッシュ同期済",
                    cardCount = parsed.cards.size,
                    archetypeCount = parsed.archetypes.size,
                    version = parsed.version
                )
            }
        }
        return cachedBundle
    }

    suspend fun syncOnStartup(): SyncStatus = withContext(Dispatchers.IO) {
        loadCachedImmediately()

        for (urlStr in SOURCE_URLS) {
            val fetched = fetchText(urlStr) ?: continue
            val parsed = runCatching { parseCatalogJson(fetched) }.getOrNull() ?: continue
            runCatching { cacheFile.writeText(fetched) }
            cachedBundle = parsed
            lastStatus = SyncStatus(
                state = "自動同期完了",
                cardCount = parsed.cards.size,
                archetypeCount = parsed.archetypes.size,
                version = parsed.version
            )
            return@withContext lastStatus
        }

        lastStatus = SyncStatus(
            state = if (cacheFile.exists()) "オフライン(キャッシュ)" else "オフライン(内蔵)",
            cardCount = cachedBundle.cards.size,
            archetypeCount = cachedBundle.archetypes.size,
            version = cachedBundle.version
        )
        lastStatus
    }

    fun registerProvisionalCard(card: CardDef) {
        val updated = cachedBundle.cards.toMutableMap()
        updated[card.id] = card
        cachedBundle = cachedBundle.copy(cards = updated)
        lastStatus = lastStatus.copy(cardCount = updated.size)
    }

    private fun fetchText(urlStr: String): String? {
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Cache-Control", "no-cache")
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        }.getOrNull()
    }

    private fun parseCatalogJson(raw: String): CatalogBundle {
        val root = JSONObject(raw)
        val version = root.optString("version", "local")

        val cardsMap = linkedMapOf<String, CardDef>()
        val cardsArray = root.optJSONArray("cards") ?: JSONArray()
        for (i in 0 until cardsArray.length()) {
            val obj = cardsArray.optJSONObject(i) ?: continue
            val id = obj.optString("id").ifBlank { continue }
            val def = CardDef(
                id = id,
                name = obj.optString("name", id),
                clazz = obj.optString("class", "ニュートラル"),
                cost = obj.optInt("cost", 1),
                attack = obj.optInt("attack", 1),
                defense = obj.optInt("defense", 1),
                storm = obj.optBoolean("storm", false),
                ward = obj.optBoolean("ward", false),
                rush = obj.optBoolean("rush", false),
                removalPower = obj.optInt("removalPower", 0),
                aoePower = obj.optInt("aoePower", 0),
                isFinisher = obj.optBoolean("isFinisher", false),
                tags = obj.optJSONArray("tags").toStringList(),
                isProvisional = false
            )
            cardsMap[id] = def
        }

        val archetypes = mutableListOf<ArchetypeDef>()
        val archArray = root.optJSONArray("archetypes") ?: JSONArray()
        for (i in 0 until archArray.length()) {
            val obj = archArray.optJSONObject(i)
            if (obj != null) {
                val id = obj.optString("id")
                if (id.isNotBlank()) {
                    archetypes.add(
                        ArchetypeDef(
                            id = id,
                            name = obj.optString("name", id),
                            clazz = obj.optString("class", "ニュートラル"),
                            signatureCardIds = obj.optJSONArray("signatureCardIds").toStringList().toSet(),
                            signatureTags = obj.optJSONArray("signatureTags").toStringList().toSet(),
                            watchCards = obj.optJSONArray("watchCards").toStringList()
                        )
                    )
               }
            }
            
            archetypes.add(
                ArchetypeDef(
                    id = id,
                    name = obj.optString("name", id),
                    clazz = obj.optString("class", "ニュートラル"),
                    signatureCardIds = obj.optJSONArray("signatureCardIds").toStringList().toSet(),
                    signatureTags = obj.optJSONArray("signatureTags").toStringList().toSet(),
                    watchCards = obj.optJSONArray("watchCards").toStringList()
                )
            )
        }

        return CatalogBundle(
            version = version,
            cards = cardsMap,
            archetypes = archetypes
        )
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            val v = optString(i)
            if (v.isNotBlank()) out.add(v)
        }
        return out
    }

    private fun defaultBundle(): CatalogBundle {
        val fallbackCards = listOf(
            CardDef("r_loot_1", "黄金の海賊", "ロイヤル", 2, 2, 2, tags = listOf("財宝", "連携")),
            CardDef("r_loot_2", "財宝の砲撃手", "ロイヤル", 4, 4, 3, removalPower = 5, tags = listOf("財宝", "除去")),
            CardDef("r_loot_3", "覇道の財宝王", "ロイヤル", 6, 6, 5, storm = true, isFinisher = true, tags = listOf("財宝", "疾走")),
            CardDef("d_ramp_1", "竜の託宣", "ドラゴン", 2, 0, 0, tags = listOf("ランプ")),
            CardDef("d_ramp_2", "灼熱のブレス", "ドラゴン", 5, 0, 0, aoePower = 5, tags = listOf("AoE", "除去")),
            CardDef("d_ramp_3", "天翔ける竜帝", "ドラゴン", 8, 8, 7, storm = true, isFinisher = true, tags = listOf("疾走", "フィニッシャー")),
            CardDef("n_ward_1", "守護の番兵", "ニュートラル", 3, 2, 4, ward = true, tags = listOf("守護"))
        ).associateBy { it.id }

        val fallbackArchetypes = listOf(
            ArchetypeDef(
                id = "loot_royal",
                name = "財宝ロイヤル",
                clazz = "ロイヤル",
                signatureCardIds = setOf("r_loot_1", "r_loot_2", "r_loot_3"),
                signatureTags = setOf("財宝", "連携"),
                watchCards = listOf("財宝の砲撃手(除去)", "覇道の財宝王(疾走)")
            ),
            ArchetypeDef(
                id = "ramp_dragon",
                name = "ランプドラゴン",
                clazz = "ドラゴン",
                signatureCardIds = setOf("d_ramp_1", "d_ramp_2", "d_ramp_3"),
                signatureTags = setOf("ランプ", "AoE"),
                watchCards = listOf("灼熱のブレス(全体除去)", "天翔ける竜帝(バースト)")
            )
        )

        return CatalogBundle(
            version = "builtin-1",
            cards = fallbackCards,
            archetypes = fallbackArchetypes
        )
    }
}
