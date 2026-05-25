package com.ele.poke

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "fav_pokemon")
data class FavPokemon(
    @PrimaryKey val id: Int,
    val name: String,
    val imageUrl: String
)

@Dao
interface FavPokemonDao {
    @Query("SELECT * FROM fav_pokemon")
    fun getAllFavoritesFlow(): Flow<List<FavPokemon>>

    @Query("SELECT EXISTS(SELECT 1 FROM fav_pokemon WHERE id = :id)")
    suspend fun isFavorite(id: Int): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(pokemon: FavPokemon)

    @Query("DELETE FROM fav_pokemon WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Delete
    suspend fun deleteFav(pokemon: FavPokemon)
}

@Database(entities = [FavPokemon::class], version = 1, exportSchema = false)
abstract class PokeDatabase : RoomDatabase() {
    abstract fun favPokemonDao(): FavPokemonDao

    companion object {
        @Volatile
        private var INSTANCE: PokeDatabase? = null

        fun getDatabase(context: Context): PokeDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    PokeDatabase::class.java,
                    "poke_database"
                ).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
