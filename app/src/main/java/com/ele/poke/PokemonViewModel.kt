package com.ele.poke

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PokemonViewModel : ViewModel() {
    // 🚨 状态托管在 ViewModel 中，生命周期远长于 UI 层！
    val pokemonList = mutableStateListOf<NamedResource>()
    private var offset = 0
    private val pageSize = 20

    // 加载状态机
    var isPageLoading by mutableStateOf(false)
        private set
    var hasMoreData by mutableStateOf(true)
        private set

    // 自动触发首次加载
    init {
        loadNextPage()
    }

    fun loadNextPage() {
        if (isPageLoading || !hasMoreData) return
        isPageLoading = true

        // 🚨 ViewModel 自带的 scope，会在 ViewModel 销毁时自动取消请求，防止内存泄漏
        viewModelScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    RetrofitClient.apiService.getPokemonList(limit = pageSize, offset = offset)
                }

                if (response.results.isEmpty()) {
                    hasMoreData = false
                } else {
                    pokemonList.addAll(response.results)
                    offset += pageSize

                    // 并发异步获取中文翻译
                    response.results.forEach { res ->
                        launch(Dispatchers.IO) {
                            if (!TranslationCache.pokemonCnMap.containsKey(res.id)) {
                                try {
                                    val sp = RetrofitClient.apiService.getPokemonSpeciesNames(res.id)
                                    val cn = sp.names.find { it.language.name == "zh-Hans" || it.language.name == "zh-hant" }?.name
                                    if (cn != null) TranslationCache.putPokemon(res.id, cn)
                                } catch (e: Exception) {}
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                isPageLoading = false
            }
        }
    }
}