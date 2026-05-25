package com.ele.poke

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ==========================================
// 强类型网络数据模型
// ==========================================
data class PokemonDetailResponse(
    val height: Int, val weight: Int,
    val stats: List<PokemonStatSlot>,
    val types: List<PokemonTypeSlot>,
    val species: NamedInfoRef,
    val moves: List<MoveSlot>,
    val abilities: List<AbilitySlot>
)
data class AbilitySlot(val ability: NamedInfoDetail, val is_hidden: Boolean)
data class NamedInfoDetail(val name: String)
data class MoveSlot(val move: NamedInfoDetail, val version_group_details: List<VersionGroupDetail>)
data class VersionGroupDetail(val move_learn_method: NamedInfoDetail, val level_learned_at: Int)
data class NamedInfoRef(val url: String) {
    val id: Int get() = url.trimEnd('/').split("/").lastOrNull()?.toIntOrNull() ?: 1
}
data class PokemonTypeSlot(val type: NamedInfoDetail)
data class PokemonStatSlot(val base_stat: Int, val stat: NamedInfoDetail)

data class PokemonSpeciesResponse(
    val evolution_chain: NamedInfoRef,
    val capture_rate: Int,
    val egg_groups: List<NamedInfoDetail>
)
data class SimpleEvolutionNode(val id: Int, val name: String)
data class PokemonEncounterResponse(val location_area: NamedInfoDetail)
data class TypeRelationsResponse(val damage_relations: DamageRelations)
data class DamageRelations(
    val double_damage_from: List<NamedInfoDetail>,
    val half_damage_from: List<NamedInfoDetail>
)

// ==========================================
// 详情页主控控制台
// ==========================================
class DetailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pokemonId = intent.getIntExtra("POKEMON_ID", 1)
        val pokemonName = intent.getStringExtra("POKEMON_NAME") ?: "Unknown"

        setContent {
            PokeAppTheme { // 🚨 核心：详情页同样接入公共明暗主题包装器
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    val scope = rememberCoroutineScope()
                    val context = remember { this }
                    val db = remember { PokeDatabase.getDatabase(context) }

                    val isFav by db.favPokemonDao().isFavoriteFlow(pokemonId).collectAsState(initial = false)

                    val detailState = remember { mutableStateOf<PokemonDetailResponse?>(null) }
                    val speciesState = remember { mutableStateOf<PokemonSpeciesResponse?>(null) }
                    val evolutionListState = remember { mutableStateOf<List<SimpleEvolutionNode>>(emptyList()) }
                    val encounterListState = remember { mutableStateOf<List<String>>(emptyList()) }
                    val weaknessState = remember { mutableStateOf<List<String>>(emptyList()) }
                    val resistanceState = remember { mutableStateOf<List<String>>(emptyList()) }

                    val loadingState = remember { mutableStateOf(true) }
                    var selectedTab by remember { mutableIntStateOf(0) }
                    var isShiny by remember { mutableStateOf(false) }

                    val themeColor = getPokemonColor(detailState.value?.types?.firstOrNull()?.type?.name)
                    val currentImageUrl = "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/other/official-artwork/${if(isShiny) "shiny/" else ""}$pokemonId.png"

                    LaunchedEffect(pokemonId) {
                        try {
                            withContext(Dispatchers.IO) {
                                val detail = RetrofitClient.apiService.getPokemonDetail(pokemonId)
                                detailState.value = detail

                                val speciesData = RetrofitClient.apiService.getSpeciesDataFromId(detail.species.id)
                                speciesState.value = speciesData

                                detail.types.firstOrNull()?.type?.name?.let { tName ->
                                    val typeData = RetrofitClient.apiService.getTypeRelations(tName)
                                    weaknessState.value = typeData.damage_relations.double_damage_from.map { it.name }
                                    resistanceState.value = typeData.damage_relations.half_damage_from.map { it.name }
                                }
                                evolutionListState.value = listOf(SimpleEvolutionNode(pokemonId, pokemonName))
                                val encounterData = RetrofitClient.apiService.getPokemonEncounters(pokemonId)
                                encounterListState.value = encounterData.map { it.location_area.name }
                            }
                        } catch (e: Exception) { e.printStackTrace() } finally { loadingState.value = false }
                    }

                    if (loadingState.value) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = themeColor) }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            item {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    IconButton(onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            val entity = FavPokemonEntity(pokemonId, pokemonName, "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/other/official-artwork/$pokemonId.png")
                                            if (isFav) db.favPokemonDao().deleteFav(entity) else db.favPokemonDao().insertFav(entity)
                                        }
                                    }) {
                                        Icon(imageVector = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, contentDescription = null, tint = if (isFav) Color.Red else Color.Gray)
                                    }
                                }

                                Crossfade(targetState = currentImageUrl, label = "") { imgUrl ->
                                    AsyncImage(model = imgUrl, contentDescription = null, modifier = Modifier.size(160.dp))
                                }
                                Text(text = pokemonName, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = themeColor)

                                Row(modifier = Modifier.padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = "闪光异色形态：", fontSize = 13.sp, color = Color.Gray)
                                    Switch(checked = isShiny, onCheckedChange = { isShiny = it })
                                }
                            }

                            item {
                                TabRow(selectedTabIndex = selectedTab, containerColor = Color.Transparent, contentColor = themeColor, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("属性与数值", fontSize = 14.sp) })
                                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("绝招大招", fontSize = 14.sp) })
                                }
                            }

                            detailState.value?.let { detail ->
                                if (selectedTab == 0) {
                                    item {
                                        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                            Column(modifier = Modifier.padding(12.dp)) {
                                                Text(text = "🥚 蛋组: " + (speciesState.value?.egg_groups?.joinToString { it.name.uppercase() } ?: "UNKNOWN"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                                                Text(text = "🎯 基础捕获率: ${speciesState.value?.capture_rate ?: 0}", fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp), color = MaterialTheme.colorScheme.onSurface)
                                                Text(text = "🧬 特性: " + detail.abilities.joinToString { it.ability.name.replace("-"," ").uppercase() }, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp), color = MaterialTheme.colorScheme.onSurface)
                                            }
                                        }
                                        Text(text = "⚔️ 属性克制关系", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = MaterialTheme.colorScheme.onSurface)
                                        Text(text = "🔴 2.0x 弱点: " + weaknessState.value.joinToString { it.uppercase() }, fontSize = 11.sp, color = Color(0xFFEF5350))
                                        Text(text = "🟢 0.5x 抵抗: " + resistanceState.value.joinToString { it.uppercase() }, fontSize = 11.sp, color = Color(0xFF66BB6A))
                                        Spacer(modifier = Modifier.height(6.dp))
                                    }
                                    items(detail.stats) { stat -> DetailStatRow(stat.stat.name, stat.base_stat, themeColor) }
                                } else {
                                    items(detail.moves) { move -> DetailMoveRow(move, themeColor) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DetailMoveRow(moveSlot: MoveSlot, themeColor: Color) {
    val detail = moveSlot.version_group_details.firstOrNull()
    val cnMethod = when(detail?.move_learn_method?.name) {
        "level-up" -> "等级提升"
        "machine" -> "技能机器"
        "egg" -> "遗传蛋招式"
        else -> "导师传授"
    }
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(modifier = Modifier.padding(10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(text = moveSlot.move.name.replace("-", " ").uppercase(), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(text = cnMethod, fontSize = 11.sp, color = Color.Gray)
            }
            if ((detail?.level_learned_at ?: 0) > 0) {
                Text(text = "Lv.${detail?.level_learned_at}", fontSize = 12.sp, color = themeColor)
            }
        }
    }
}

@Composable
fun DetailStatRow(name: String, value: Int, color: Color) {
    val label = when(name.lowercase()) {
        "hp" -> "生命 HP"
        "attack" -> "攻击 ATK"
        "defense" -> "防御 DEF"
        "special-attack" -> "特攻 SPA"
        "special-defense" -> "特防 SPD"
        "speed" -> "速度 SPE"
        else -> name.uppercase()
    }
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, modifier = Modifier.width(75.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
        Text(text = value.toString(), modifier = Modifier.width(30.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        LinearProgressIndicator(progress = { value / 255f }, modifier = Modifier.fillMaxWidth().height(4.dp), color = color, trackColor = MaterialTheme.colorScheme.surfaceVariant)
    }
}

fun getPokemonColor(type: String?): Color {
    return when (type?.lowercase()) {
        "fire" -> Color(0xFFFF7043)
        "water" -> Color(0xFF42A5F5)
        "grass" -> Color(0xFF66BB6A)
        "electric" -> Color(0xFFFFCA28)
        "poison" -> Color(0xAB9224AC)
        else -> Color(0xFF26A69A)
    }
}