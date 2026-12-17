package ar.edu.dai.robotmonitor.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

// Infraestructura disponible, todavía no integrada en la aplicación inicial.
@Entity(tableName = "robots")
data class RobotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
)

@Entity(tableName = "sync_info")
data class SyncInfoEntity(
    @PrimaryKey val id: Int = 0,
    val lastSuccessAt: Long
)

@Dao
interface RobotDao {
    @Query("SELECT * FROM robots ORDER BY id")
    fun observarTodos(): Flow<List<RobotEntity>>

    @Query("SELECT * FROM sync_info WHERE id = 0")
    fun observarSync(): Flow<SyncInfoEntity?>

    @Query("DELETE FROM robots")
    suspend fun eliminarTodos()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertarTodos(robots: List<RobotEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardarSync(info: SyncInfoEntity)

    @Transaction
    suspend fun reemplazarFlota(robots: List<RobotEntity>, syncedAt: Long) {
        eliminarTodos()
        insertarTodos(robots)
        guardarSync(SyncInfoEntity(lastSuccessAt = syncedAt))
    }
}

@Database(entities = [RobotEntity::class, SyncInfoEntity::class], version = 2, exportSchema = false)
abstract class RobotDatabase : RoomDatabase() {
    abstract fun robotDao(): RobotDao

    companion object {
        @Volatile private var instance: RobotDatabase? = null
        fun get(context: Context): RobotDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                RobotDatabase::class.java, "robots.db")
                .fallbackToDestructiveMigrationFrom(1)
                .build().also { instance = it }
        }
    }
}
