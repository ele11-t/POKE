package com.ele.poke

import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.lifecycle.viewmodel.compose.viewModel // 🚨 确保导入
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
}

object RetrofitClient {
    private const val BASE_URL = "https://pokeapi.co/api/v2/"
    val apiService: PokeApiService by lazy {
        Retrofit.Builder().baseUrl(BASE_URL).addConverterFactory(GsonConverterFactory.create()).build().create(PokeApiService::class.java)
    }
}

object TranslationCache {
    val pokemonCnMap = mutableStateMapOf<Int, String>()
    val itemCnMap = mutableStateMapOf<Int, String>()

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
                            0 -> PokemonTabScreen() // 🚨 里面会自动注入 ViewModel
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
// 🚨 【完美蜕变】：极致精简的图鉴主界面
// ==========================================
@Composable
fun PokemonTabScreen(
    // 🚨 核心注入：一行代码自动绑定或获取现有的 ViewModel 单例
    viewModel: PokemonViewModel = viewModel()
) {
    val gridState = rememberLazyGridState()

    // 智能预加载触发器：当快滑动到倒数第 4 个卡片时，通知 ViewModel 加载下一页
    val shouldLoadMore = remember {
        derivedStateOf {
            val lastVisibleItem = gridState.layoutInfo.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            lastVisibleItem.index >= gridState.layoutInfo.totalItemsCount - 4
        }
    }

    LaunchedEffect(shouldLoadMore.value) {
        if (shouldLoadMore.value) {
            viewModel.loadNextPage()
        }
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(6.dp)
    ) {
        // 直接从大管家 ViewModel 里拿现成的数据源
        items(viewModel.pokemonList) { item ->
            PokemonPaletteCard(item)
        }

        if (viewModel.isPageLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(30.dp))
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

@Composable
fun ItemTabScreen() {
    val scope = rememberCoroutineScope()
    val itemList = remember { mutableStateListOf<NamedResource>() }
    var offset by remember { mutableStateOf(0) }
    var isItemLoading by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()

    fun loadItems() {
        if (isItemLoading) return
        isItemLoading = true
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { RetrofitClient.apiService.getItemList(limit = 24, offset = offset) }
                itemList.addAll(res.results)
                offset += 24

                res.results.forEach { r ->
                    launch(Dispatchers.IO) {
                        try {
                            val data = RetrofitClient.apiService.getItemNames(r.id)
                            val cn = data.names.find { it.language.name == "zh-Hans" || it.language.name == "zh-hant" }?.name
                            if (cn != null) TranslationCache.putItem(r.id, cn)
                        } catch (e: Exception) {}
                    }
                }
            } catch (e: Exception) {} finally { isItemLoading = false }
        }
    }

    LaunchedEffect(Unit) { if (itemList.isEmpty()) loadItems() }
    val shouldLoadMore = remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            last.index >= gridState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore.value) { if (shouldLoadMore.value) loadItems() }

    LazyVerticalGrid(state = gridState, columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(6.dp)) {
        items(itemList) { item ->
            val cnName = TranslationCache.itemCnMap[item.id] ?: item.name.replace("-", " ")
            Card(modifier = Modifier.padding(4.dp), shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(8.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(model = item.itemImageUrl, contentDescription = null, modifier = Modifier.size(40.dp))
                    Text(text = cnName, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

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
            item { Spacer(modifier = Modifier.height(12.dp)); Text("⚔️ 核心特性特性库 (Abilities)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) }
            items(abilities) { ab ->
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(text = "⚡ " + ab.replace("-", " ").uppercase(), fontSize = 12.sp, modifier = Modifier.padding(6.dp), color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}