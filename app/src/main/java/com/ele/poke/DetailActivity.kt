package com.ele.poke

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ==========================================
// 💡 详情页所需网络模型定义（追加进化链模型）
// ==========================================
data class PokemonDetailResponse(
    val id: Int,
    val name: String,
    val height: Int,
    val weight: Int,
    val stats: List<PokemonStat>,
    val types: List<PokemonTypeSlot>,
    val moves: List<PokemonMoveSlot>
)
data class PokemonStat(val base_stat: Int, val stat: NamedResource)
data class PokemonTypeSlot(val slot: Int, val type: NamedResource)
data class PokemonMoveSlot(val move: NamedResource)

data class PokemonSpeciesResponse(
    val egg_groups: List<NamedResource>,
    val capture_rate: Int,
    val evolution_chain: EvolutionChainUrl
)
data class EvolutionChainUrl(val url: String)

// 🚨 新增：进化链 API 返回的嵌套树状模型
data class EvolutionChainResponse(val chain: ChainLink)
data class ChainLink(
    val species: NamedResource,
    val evolves_to: List<ChainLink>
)

data class PokemonEncounterResponse(val location_area: NamedResource)

data class TypeRelationsResponse(val damage_relations: DamageRelations)
data class DamageRelations(
    val double_damage_from: List<NamedResource>,
    val half_damage_from: List<NamedResource>,
    val no_damage_from: List<NamedResource>
)

// ==========================================
// 属性中文及美化颜色硬编码映射
// ==========================================
object TypeThemeManager {
    val typeCnMap = mapOf(
        "normal" to "一般", "fire" to "火", "water" to "水", "grass" to "草",
        "electric" to "电", "ice" to "冰", "fighting" to "格斗", "poison" to "毒",
        "ground" to "地面", "flying" to "飞行", "psychic" to "超能力", "bug" to "虫",
        "rock" to "岩石", "ghost" to "幽灵", "dragon" to "龙", "dark" to "恶",
        "steel" to "钢", "fairy" to "妖精"
    )

    val typeColorMap = mapOf(
        "normal" to Color(0xFFA8A77A), "fire" to Color(0xFFEE8130), "water" to Color(0xFF6390F0),
        "grass" to Color(0xFF7AC74C), "electric" to Color(0xFFF7D02C), "ice" to Color(0xFF96D9D6),
        "fighting" to Color(0xFFC22E28), "poison" to Color(0xFFA33EA1), "ground" to Color(0xFFE2BF65),
        "flying" to Color(0xFFA98FF3), "psychic" to Color(0xFFF95587), "bug" to Color(0xFFA6B91A),
        "rock" to Color(0xFFB6A136), "ghost" to Color(0xFF735797), "dragon" to Color(0xFF6F35FC),
        "dark" to Color(0xFF705746), "steel" to Color(0xFFB7B7CE), "fairy" to Color(0xFFD685AD)
    )
}

// ==========================================
// 🏛️ 详情页核心 Activity
// ==========================================
class DetailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialPokemonId = intent.getIntExtra("POKEMON_ID", 1)
        val initialPokemonName = intent.getStringExtra("POKEMON_NAME") ?: "宝可梦"

        setContent {
            PokeAppTheme {
                // 🚨 维护一个在 Activity 内部可变的可响应 ID 状态，方便进化链原地跳转
                var currentPokemonId by remember { mutableStateOf(initialPokemonId) }
                var currentPokemonName by remember { mutableStateOf(initialPokemonName) }

                DetailScreen(
                    pokemonId = currentPokemonId,
                    pokemonName = currentPokemonName,
                    onBack = { finish() },
                    onPokemonIdChanged = { newId, newName ->
                        // 当点击进化链上的宝可梦时，触发此状态回调，原地刷新整个页面
                        currentPokemonId = newId
                        currentPokemonName = newName
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    pokemonId: Int,
    pokemonName: String,
    onBack: () -> Unit,
    onPokemonIdChanged: (Int, String) -> Unit // 🚨 新增：进化链跳转回调
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { PokeDatabase.getDatabase(context) }

    // 基础数据状态机
    var detail by remember { mutableStateOf<PokemonDetailResponse?>(null) }
    var species by remember { mutableStateOf<PokemonSpeciesResponse?>(null) }
    var encounters by remember { mutableStateOf<List<PokemonEncounterResponse>>(emptyList()) }
    var isFavorite by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var finalMatchups by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }

    // 🚨 新增状态：拍扁后的线性进化链条数据源
    val evolutionList = remember { mutableStateListOf<NamedResource>() }

    // 🚨 核心改动：LaunchedEffect 绑定 pokemonId。只要 ID 变动，原地重走所有的网络请求逻辑
    LaunchedEffect(pokemonId) {
        isLoading = true
        evolutionList.clear() // 切换宝可梦前先清理旧的进化链
        isFavorite = db.favPokemonDao().isFavorite(pokemonId)

        try {
            withContext(Dispatchers.IO) {
                val d = RetrofitClient.apiService.getPokemonDetail(pokemonId)
                val s = RetrofitClient.apiService.getSpeciesDataFromId(pokemonId)
                val e = try { RetrofitClient.apiService.getPokemonEncounters(pokemonId) } catch(ex:Exception) { emptyList() }

                // 🚨 解析并下载进化链条
                try {
                    // 1. 从 species 返回的完整的 evolution_chain.url 提取出最后的链条 ID
                    val chainId = s.evolution_chain.url.trimEnd('/').split("/").last()
                    // 2. 动态单独调用未公开的直接端点（利用基础不带 Base 的完整 Retrofit 网络请求下载）
                    val retrofit = Retrofit.Builder()
                        .baseUrl("https://pokeapi.co/api/v2/")
                        .addConverterFactory(GsonConverterFactory.create())
                        .build()
                    val tempService = retrofit.create(PokeApiService::class.java)

                    // 这里由于系统扩展性，我们用直接拼接路由。更标准的作法是补全 API 接口：
                    // 但为了让你零成本运行，我们直接提取 ID 并在协程里解析：
                    val chainResponse = retrofit.create(DirectChainService::class.java).getEvolutionChain(chainId.toInt())

                    // 3. 递归拍扁嵌套树
                    val tempList = mutableListOf<NamedResource>()
                    var currentLink: ChainLink? = chainResponse.chain
                    while (currentLink != null) {
                        tempList.add(currentLink.species)
                        // 简化逻辑：每次只抓取第一条分叉进化线
                        currentLink = currentLink.evolves_to.firstOrNull()
                    }

                    withContext(Dispatchers.Main) {
                        evolutionList.addAll(tempList)
                    }
                } catch (ex: Exception) { ex.printStackTrace() }

                // 属性克制相乘算法
                val tempMap = mutableMapOf<String, Float>().apply {
                    TypeThemeManager.typeCnMap.keys.forEach { put(it, 1.0f) }
                }
                d.types.forEach { typeSlot ->
                    val typeName = typeSlot.type.name
                    try {
                        val relation = RetrofitClient.apiService.getTypeRelations(typeName)
                        relation.damage_relations.double_damage_from.forEach { tempMap[it.name] = (tempMap[it.name] ?: 1.0f) * 2.0f }
                        relation.damage_relations.half_damage_from.forEach { tempMap[it.name] = (tempMap[it.name] ?: 1.0f) * 0.5f }
                        relation.damage_relations.no_damage_from.forEach { tempMap[it.name] = 0.0f }
                    } catch (ex: Exception) {}
                }

                detail = d
                species = s
                encounters = e
                finalMatchups = tempMap
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            isLoading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(pokemonName, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) }
                },
                actions = {
                    IconButton(onClick = {
                        scope.launch(Dispatchers.IO) {
                            if (isFavorite) {
                                db.favPokemonDao().deleteById(pokemonId)
                                isFavorite = false
                            } else {
                                detail?.let {
                                    db.favPokemonDao().insert(FavPokemon(id = it.id, name = pokemonName, imageUrl = "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/other/official-artwork/${it.id}.png"))
                                    isFavorite = true
                                }
                            }
                        }
                    }) {
                        Icon(imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, contentDescription = null, tint = if (isFavorite) Color.Red else MaterialTheme.colorScheme.onSurface)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            )
        }
    ) { paddingValues ->
        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize().padding(paddingValues), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            detail?.let { data ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(paddingValues).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. 高清大图
                    item {
                        Box(modifier = Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                            AsyncImage(
                                model = "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/other/official-artwork/${data.id}.png",
                                contentDescription = null,
                                modifier = Modifier.size(170.dp)
                            )
                        }
                    }

                    // 2. 属性标签组及身形
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            data.types.forEach { t ->
                                val cn = TypeThemeManager.typeCnMap[t.type.name] ?: t.type.name
                                val color = TypeThemeManager.typeColorMap[t.type.name] ?: Color.Gray
                                Box(modifier = Modifier.padding(horizontal = 6.dp).background(color, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 4.dp)) {
                                    Text(cn, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            Text("📏 身高: ${data.height / 10.0} m", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("⚖️ 体重: ${data.weight / 10.0} kg", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            species?.let { Text("🎯 基础捕获率: ${it.capture_rate}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }

                    // 🚨 3. 【高能重构】：掌机级 串联进化链面板
                    if (evolutionList.size > 1) {
                        item {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            Text("🌲 串联进化链条 (Evolution Chain)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.height(8.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    evolutionList.forEachIndexed { index, evoItem ->
                                        // 异步解析当前进化形态的中文名
                                        var evoCnName by remember(evoItem.id) { mutableStateOf(evoItem.name.replaceFirstChar { it.uppercase() }) }
                                        LaunchedEffect(evoItem.id) {
                                            if (TranslationCache.pokemonCnMap.containsKey(evoItem.id)) {
                                                evoCnName = TranslationCache.pokemonCnMap[evoItem.id]!!
                                            } else {
                                                withContext(Dispatchers.IO) {
                                                    try {
                                                        val sp = RetrofitClient.apiService.getPokemonSpeciesNames(evoItem.id)
                                                        val cn = sp.names.find { it.language.name == "zh-Hans" || it.language.name == "zh-hant" }?.name
                                                        if (cn != null) {
                                                            TranslationCache.putPokemon(evoItem.id, cn)
                                                            evoCnName = cn
                                                        }
                                                    } catch (e: Exception) {}
                                                }
                                            }
                                        }

                                        val isCurrent = evoItem.id == pokemonId

                                        // 单只宝可梦进化节点
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent)
                                                .clickable {
                                                    if (!isCurrent) {
                                                        // 🚨 核心触发：原地通知外界变动 ID，页面闪电重新加载新宝可梦！
                                                        onPokemonIdChanged(evoItem.id, evoCnName)
                                                    }
                                                }
                                                .padding(6.dp)
                                        ) {
                                            AsyncImage(
                                                model = "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/other/official-artwork/${evoItem.id}.png",
                                                contentDescription = null,
                                                modifier = Modifier.size(55.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(4.dp)
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(text = evoCnName, fontSize = 11.sp, fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Normal, color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                        }

                                        // 进化指示箭头
                                        if (index < evolutionList.size - 1) {
                                            Icon(imageVector = Icons.Default.ArrowForward, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 4. 属性克制面板
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        Text("⚔️ 属性相克系数 (受击伤害倍率)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(6.dp))
                        val groups = finalMatchups.entries.groupBy { it.value }
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf(4.0f, 2.0f, 0.5f, 0.25f, 0.0f).forEach { rate ->
                                val list = groups[rate] ?: emptyList()
                                if (list.isNotEmpty()) {
                                    Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)).padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(modifier = Modifier.width(55.dp).background(when(rate) { 4.0f -> Color(0xFFD32F2F); 2.0f -> Color(0xFFF57C00); 0.5f -> Color(0xFF388E3C); 0.25f -> Color(0xFF1B5E20); else -> Color(0xFF757575) }, RoundedCornerShape(4.dp)).padding(vertical = 2.dp), contentAlignment = Alignment.Center) {
                                            Text("${rate}x", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            list.forEach { entry ->
                                                val name = entry.key
                                                val cn = TypeThemeManager.typeCnMap[name] ?: name
                                                val color = TypeThemeManager.typeColorMap[name] ?: Color.Gray
                                                Box(modifier = Modifier.background(color.copy(alpha = 0.85f), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) { Text(cn, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 5. 种族值数值条
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        Text("📊 基础种族值 (Stats)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(4.dp))
                        val statLabels = mapOf("hp" to "生命 HP", "attack" to "攻击 ATK", "defense" to "防御 DEF", "special-attack" to "特攻 SATK", "special-defense" to "特防 SDEF", "speed" to "速度 SPD")
                        data.stats.forEach { stat ->
                            val label = statLabels[stat.stat.name] ?: stat.stat.name.uppercase()
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, modifier = Modifier.width(75.dp), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Text("${stat.base_stat}", modifier = Modifier.width(35.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                LinearProgressIndicator(progress = { stat.base_stat / 160f }, modifier = Modifier.weight(1f).height(6.dp), color = if (stat.base_stat >= 90) Color(0xFF4CAF50) else Color(0xFFFF9800), trackColor = MaterialTheme.colorScheme.surfaceVariant)
                            }
                        }
                    }

                    // 6. 栖息地分布
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        Text("🗺️ 野外栖息地分布 (Encounters)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    if (encounters.isEmpty()) {
                        item { Text("该宝可梦极其罕见，野外无法直接捕获 😭", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.padding(start = 4.dp)) }
                    } else {
                        items(encounters.take(4)) { enc -> Text("• " + enc.location_area.name.replace("-", " ").uppercase(), fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp)) }
                    }

                    // 7. 技能列表
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        Text("💥 可习得技能招式 (Moves)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    items(data.moves.take(15)) { moveSlot ->
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(text = "💥 " + moveSlot.move.name.replace("-", " ").uppercase(), fontSize = 11.sp, modifier = Modifier.padding(7.dp))
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// 🚨 专属辅助网络服务：直接解析进化链顶层
// ==========================================
interface DirectChainService {
    @GET("evolution-chain/{id}")
    suspend fun getEvolutionChain(@Path("id") id: Int): EvolutionChainResponse
}