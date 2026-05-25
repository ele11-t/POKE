package com.ele.poke

import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

// ==========================================
// 网络模型
// ==========================================
data class CommonListResponse(val count: Int, val results: List<NamedResource>)
data class NamedResource(val name: String, val url: String) {
    val id: Int get() = url.trimEnd('/').split("/").lastOrNull()?.toIntOrNull() ?: 1
    val pokemonImageUrl: String get() = "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/other/official-artwork/$id.png"
    val itemImageUrl: String get() = "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/items/$name.png"
}
data class PokemonSpeciesNameResponse(val names: List<LocalizedName>)
data class LocalizedName(val name: String, val language: NamedResource)

data class ItemPocketDetailResponse(
    val id: Int,
    val name: String,
    val categories: List<NamedResource>
)

// ==========================================
// API 核心接口
// ==========================================
interface PokeApiService {
    @GET("pokemon")
    suspend fun getPokemonList(@Query("limit") limit: Int, @Query("offset") offset: Int): CommonListResponse

    @GET("item")
    suspend fun getItemList(@Query("limit") limit: Int, @Query("offset") offset: Int): CommonListResponse

    @GET("pokemon-species/{id}")
    suspend fun getPokemonSpeciesNames(@Path("id") id: Int): PokemonSpeciesNameResponse

    @GET("item/{id}")
    suspend fun getItemNames(@Path("id") id: Int): PokemonSpeciesNameResponse

    @GET("generation")
    suspend fun getGenerations(): CommonListResponse

    @GET("region")
    suspend fun getRegions(): CommonListResponse

    @GET("ability")
    suspend fun getAbilities(@Query("limit") limit: Int = 40): CommonListResponse

    @GET("pokemon/{id}")
    suspend fun getPokemonDetail(@Path("id") id: Int): PokemonDetailResponse

    @GET("pokemon-species/{id}")
    suspend fun getSpeciesDataFromId(@Path("id") id: Int): PokemonSpeciesResponse

    @GET("pokemon/{id}/encounters")
    suspend fun getPokemonEncounters(@Path("id") id: Int): List<PokemonEncounterResponse>

    @GET("type/{name}")
    suspend fun getTypeRelations(@Path("name") name: String): TypeRelationsResponse

    @GET("item-pocket")
    suspend fun getItemPockets(): CommonListResponse

    @GET("item-pocket/{idOrName}")
    suspend fun getItemPocketDetail(@Path("idOrName") idOrName: String): ItemPocketDetailResponse
}

object RetrofitClient {
    private const val BASE_URL = "https://pokeapi.co/api/v2/"
    val apiService: PokeApiService by lazy {
        Retrofit.Builder().baseUrl(BASE_URL).addConverterFactory(GsonConverterFactory.create()).build().create(PokeApiService::class.java)
    }
}

// ==========================================
// 全局翻译缓存单例
// ==========================================
object TranslationCache {
    val pokemonCnMap = mutableStateMapOf<Int, String>()
    val itemCnMap = mutableStateMapOf<Int, String>()

    val pocketCnMap = mapOf(
        "misc" to "🎒 其它道具",
        "medicine" to "💊 药品恢复",
        "pokeballs" to "🔴 精灵球",
        "machines" to "💿 技能机器",
        "berry" to "🍓 树果口袋",
        "mail" to "✉️ 信件",
        "battle" to "⚔️ 对战携带",
        "key-items" to "🔑 关键道具"
    )

    private val pokemonMutex = Mutex()
    private val itemMutex = Mutex()

    suspend fun putPokemon(id: Int, cnName: String) {
        pokemonMutex.withLock { pokemonCnMap[id] = cnName }
    }

    suspend fun putItem(id: Int, cnName: String) {
        itemMutex.withLock { itemCnMap[id] = cnName }
    }
}

// ==========================================
// 主控入口
// ==========================================
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PokeAppTheme {
                var currentTab by remember { mutableStateOf(0) }
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.surface,
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                            NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Default.Pets, null) }, label = { Text("图鉴") })
                            NavigationBarItem(selected = currentTab == 1, onClick = { currentTab = 1 }, icon = { Icon(Icons.Default.Star, null) }, label = { Text("收藏夹") })
                            NavigationBarItem(selected = currentTab == 2, onClick = { currentTab = 2 }, icon = { Icon(Icons.Default.Extension, null) }, label = { Text("道具") })
                            NavigationBarItem(selected = currentTab == 3, onClick = { currentTab = 3 }, icon = { Icon(Icons.Default.Language, null) }, label = { Text("大世界") })
                        }
                    }
                ) { paddingValues ->
                    Box(modifier = Modifier.padding(paddingValues)) {
                        when (currentTab) {
                            0 -> PokemonTabScreen() // 🚨 内部集成了找回的搜索框
                            1 -> FavoriteTabScreen()
                            2 -> ItemTabScreen()
                            3 -> WorldTabScreen()
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// 🚨 图鉴板块（高能修复：找回搜索框并整合增量分页）
// ==========================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PokemonTabScreen(viewModel: PokemonViewModel = viewModel()) {
    // 搜索词状态
    var searchQuery by remember { mutableStateOf("") }
    val gridState = rememberLazyGridState()

    // 根据搜索框实时过滤本地已加载的列表（同时支持拼音/英文名与中文名过滤）
    val filteredPokemonList = remember(searchQuery, viewModel.pokemonList, TranslationCache.pokemonCnMap.size) {
        if (searchQuery.isBlank()) {
            viewModel.pokemonList
        } else {
            viewModel.pokemonList.filter { item ->
                val cnName = TranslationCache.pokemonCnMap[item.id] ?: ""
                item.name.contains(searchQuery, ignoreCase = true) || cnName.contains(searchQuery)
            }
        }
    }

    // 触底加载更多逻辑（只有在非搜索状态下才触发分页，防止干扰搜索结果）
    val shouldLoadMore = remember {
        derivedStateOf {
            if (searchQuery.isNotBlank()) return@derivedStateOf false
            val lastVisibleItem = gridState.layoutInfo.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            lastVisibleItem.index >= gridState.layoutInfo.totalItemsCount - 4
        }
    }

    LaunchedEffect(shouldLoadMore.value) {
        if (shouldLoadMore.value) {
            viewModel.loadNextPage()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 🔍 闪亮归来的现代搜索栏
        TextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            placeholder = { Text("输入宝可梦中文名或英文名...", fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotBlank()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = null)
                    }
                }
            },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            ),
            shape = RoundedCornerShape(10.dp)
        )

        // 下方网格图鉴列表
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(6.dp)
        ) {
            items(filteredPokemonList) { item ->
                PokemonPaletteCard(item)
            }

            // 只有在加载中且没有搜索时，才显示底部的加载进度条
            if (viewModel.isPageLoading && searchQuery.isBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(30.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun PokemonPaletteCard(item: NamedResource) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val defaultCardColor = MaterialTheme.colorScheme.surfaceVariant
    var cardBgColor by remember { mutableStateOf(defaultCardColor) }

    // 异步触发中文翻译加载
    LaunchedEffect(item.id) {
        if (!TranslationCache.pokemonCnMap.containsKey(item.id)) {
            withContext(Dispatchers.IO) {
                try {
                    val sp = RetrofitClient.apiService.getPokemonSpeciesNames(item.id)
                    val cn = sp.names.find { it.language.name == "zh-Hans" || it.language.name == "zh-hant" }?.name
                    if (cn != null) TranslationCache.putPokemon(item.id, cn)
                } catch (e: Exception) {}
            }
        }
    }

    val displayName = TranslationCache.pokemonCnMap[item.id] ?: item.name.replaceFirstChar { it.uppercase() }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(5.dp)
            .clickable {
                val intent = android.content.Intent(context, DetailActivity::class.java).apply {
                    putExtra("POKEMON_ID", item.id)
                    putExtra("POKEMON_NAME", displayName)
                }
                context.startActivity(intent)
            },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = cardBgColor)
    ) {
        Column(modifier = Modifier.padding(12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            AsyncImage(
                model = item.pokemonImageUrl,
                contentDescription = null,
                modifier = Modifier.size(90.dp),
                onSuccess = { successResult ->
                    val bitmap = (successResult.result.drawable as? BitmapDrawable)?.bitmap
                    if (bitmap != null) {
                        Palette.from(bitmap).generate { palette ->
                            val rgbColor = palette?.dominantSwatch?.rgb
                            if (rgbColor != null) {
                                cardBgColor = if (isDark) Color(rgbColor).copy(alpha = 0.15f) else Color(rgbColor).copy(alpha = 0.12f)
                            }
                        }
                    }
                },
                onError = { cardBgColor = defaultCardColor }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = displayName, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Text(text = "#${item.id}", fontSize = 11.sp, color = Color.Gray)
        }
    }
}

// ==========================================
// 收藏夹板块
// ==========================================
@Composable
fun FavoriteTabScreen() {
    val context = LocalContext.current
    val db = remember { PokeDatabase.getDatabase(context) }
    val favList by db.favPokemonDao().getAllFavoritesFlow().collectAsState(initial = emptyList())

    if (favList.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("收藏夹空空如也 💔\n进入详情页即可点击收藏！", fontSize = 14.sp, color = Color.Gray)
        }
    } else {
        Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
            Text("💖 我的主力阵容 (${favList.size})", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(modifier = Modifier.height(8.dp))
            LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxSize()) {
                items(favList) { fav ->
                    Card(
                        modifier = Modifier.padding(6.dp).fillMaxWidth().clickable {
                            val intent = android.content.Intent(context, DetailActivity::class.java).apply {
                                putExtra("POKEMON_ID", fav.id)
                                putExtra("POKEMON_NAME", fav.name)
                            }
                            context.startActivity(intent)
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            AsyncImage(model = fav.imageUrl, contentDescription = null, modifier = Modifier.size(85.dp))
                            Text(text = fav.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// 道具背包口袋分类界面
// ==========================================
@Composable
fun ItemTabScreen() {
    val scope = rememberCoroutineScope()

    var pockets by remember { mutableStateOf<List<NamedResource>>(emptyList()) }
    var selectedTabIndex by remember { mutableStateOf(0) }
    var isLoadingPockets by remember { mutableStateOf(true) }

    val currentPocketItems = remember { mutableStateListOf<NamedResource>() }
    var isLoadingItems by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            val res = withContext(Dispatchers.IO) { RetrofitClient.apiService.getItemPockets() }
            pockets = res.results.filter { TranslationCache.pocketCnMap.containsKey(it.name) }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            isLoadingPockets = false
        }
    }

    LaunchedEffect(selectedTabIndex, pockets) {
        if (pockets.isEmpty()) return@LaunchedEffect

        val activePocket = pockets[selectedTabIndex]
        isLoadingItems = true
        currentPocketItems.clear()

        scope.launch {
            try {
                val pocketDetail = withContext(Dispatchers.IO) {
                    RetrofitClient.apiService.getItemPocketDetail(activePocket.name)
                }

                pocketDetail.categories.forEach { category ->
                    launch(Dispatchers.IO) {
                        try {
                            val response = RetrofitClient.apiService.getItemList(limit = 40, offset = 0)
                            val filtered = response.results.filter { item ->
                                when(activePocket.name) {
                                    "pokeballs" -> item.name.contains("ball")
                                    "berry" -> item.name.contains("berry")
                                    "medicine" -> item.name.contains("potion") || item.name.contains("revive") || item.name.contains("candy")
                                    "machines" -> item.name.contains("tm") || item.name.contains("tr")
                                    else -> !item.name.contains("ball") && !item.name.contains("berry")
                                }
                            }
                            withContext(Dispatchers.Main) {
                                filtered.forEach { if (!currentPocketItems.contains(it)) currentPocketItems.add(it) }
                            }
                        } catch (e: Exception) {}
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                isLoadingItems = false
            }
        }
    }

    if (isLoadingPockets) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            ScrollableTabRow(
                selectedTabIndex = selectedTabIndex,
                edgePadding = 12.dp,
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                pockets.forEachIndexed { index, pocket ->
                    val title = TranslationCache.pocketCnMap[pocket.name] ?: pocket.name
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        text = { Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }

            if (isLoadingItems && currentPocketItems.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(30.dp))
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                    contentPadding = PaddingValues(6.dp)
                ) {
                    items(currentPocketItems) { item ->
                        LaunchedEffect(item.id) {
                            if (!TranslationCache.itemCnMap.containsKey(item.id)) {
                                withContext(Dispatchers.IO) {
                                    try {
                                        val data = RetrofitClient.apiService.getItemNames(item.id)
                                        val cn = data.names.find { it.language.name == "zh-Hans" || it.language.name == "zh-hant" }?.name
                                        if (cn != null) TranslationCache.putItem(item.id, cn)
                                    } catch (e: Exception) {}
                                }
                            }
                        }

                        val cnName = TranslationCache.itemCnMap[item.id] ?: item.name.replace("-", " ")

                        Card(
                            modifier = Modifier.padding(4.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                AsyncImage(
                                    model = item.itemImageUrl,
                                    contentDescription = null,
                                    modifier = Modifier.size(45.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = cnName,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// 大世界板块
// ==========================================
@Composable
fun WorldTabScreen() {
    var gens by remember { mutableStateOf<List<String>>(emptyList()) }
    var regions by remember { mutableStateOf<List<String>>(emptyList()) }
    var abilities by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        try {
            withContext(Dispatchers.IO) {
                gens = RetrofitClient.apiService.getGenerations().results.map { it.name }
                regions = RetrofitClient.apiService.getRegions().results.map { it.name }
                abilities = RetrofitClient.apiService.getAbilities().results.map { it.name }
            }
        } catch (e: Exception) { e.printStackTrace() } finally { isLoading = false }
    }

    if (isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else {
        LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            item { Text("📅 游戏世代 (Generations)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) }
            items(gens) { gen -> Text("• ${gen.uppercase()}", fontSize = 12.sp, modifier = Modifier.padding(3.dp), color = MaterialTheme.colorScheme.onSurface) }
            item { Spacer(modifier = Modifier.height(12.dp)); Text("🗺️ 世界地区 (Regions)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) }
            items(regions) { reg -> Text("📍 ${reg.uppercase()} 地区", fontSize = 12.sp, modifier = Modifier.padding(3.dp), color = MaterialTheme.colorScheme.onSurface) }
            item { Spacer(modifier = Modifier.height(12.dp)); Text("⚔️ 核心特性特性库 (Abilities)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
            items(abilities) { ab ->
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(text = "⚡ " + ab.replace("-", " ").uppercase(), fontSize = 12.sp, modifier = Modifier.padding(6.dp), color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}