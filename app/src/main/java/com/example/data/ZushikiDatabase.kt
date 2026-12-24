package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "icon_packs")
data class IconPackEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val name: String,
  val updatedAt: Long,
  val styleJson: String,
  val codeJson: String,
)

@Entity(
  tableName = "pack_icons",
  foreignKeys = [
    ForeignKey(
      entity = IconPackEntity::class,
      parentColumns = ["id"],
      childColumns = ["packId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [Index("packId")],
)
data class PackIconEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val packId: Long,
  val displayName: String,
  val componentName: String,
  val sourceType: String,
  val sourceRef: String,
  val locksJson: String,
  val remapsJson: String,
  val sortOrder: Int,
  val overrideCodeMode: String? = null,
  val overrideCodeSource: String? = null,
  val overrideLastWorkingSource: String? = null,
)

@Entity(tableName = "code_snapshots")
data class CodeSnapshotEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val packId: Long,
  val mode: String,
  val source: String,
  val label: String,
  val createdAt: Long,
)

@Dao
interface IconPackDao {
  @Query("SELECT * FROM icon_packs ORDER BY updatedAt DESC")
  fun observeAllPacks(): Flow<List<IconPackEntity>>

  @Query("SELECT * FROM icon_packs WHERE id = :packId LIMIT 1")
  suspend fun getPackById(packId: Long): IconPackEntity?

  @Query("SELECT COUNT(*) FROM icon_packs")
  suspend fun countPacks(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertPack(pack: IconPackEntity): Long

  @Update
  suspend fun updatePack(pack: IconPackEntity)

  @Query("DELETE FROM icon_packs WHERE id = :packId")
  suspend fun deletePackById(packId: Long)
}

@Dao
interface PackIconDao {
  @Query("SELECT * FROM pack_icons WHERE packId = :packId ORDER BY sortOrder ASC, id ASC")
  fun observeIconsForPack(packId: Long): Flow<List<PackIconEntity>>

  @Query("SELECT * FROM pack_icons WHERE packId = :packId ORDER BY sortOrder ASC, id ASC")
  suspend fun getIconsForPack(packId: Long): List<PackIconEntity>

  @Query("SELECT COUNT(*) FROM pack_icons WHERE packId = :packId")
  fun observeIconCount(packId: Long): Flow<Int>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertIcon(icon: PackIconEntity): Long

  @Update
  suspend fun updateIcon(icon: PackIconEntity)

  @Query("UPDATE pack_icons SET locksJson = '{}', remapsJson = '{}' WHERE packId = :packId")
  suspend fun clearOverridesForPack(packId: Long)

  @Query("DELETE FROM pack_icons WHERE id = :iconId")
  suspend fun deleteIconById(iconId: Long)
}

@Dao
interface CodeSnapshotDao {
  @Query("SELECT * FROM code_snapshots WHERE packId = :packId ORDER BY createdAt DESC LIMIT 12")
  fun observeSnapshots(packId: Long): Flow<List<CodeSnapshotEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertSnapshot(snapshot: CodeSnapshotEntity): Long
}

@Database(
  entities = [IconPackEntity::class, PackIconEntity::class, CodeSnapshotEntity::class],
  version = 2,
  exportSchema = false,
)
abstract class ZushikiDatabase : RoomDatabase() {
  abstract fun iconPackDao(): IconPackDao
  abstract fun packIconDao(): PackIconDao
  abstract fun codeSnapshotDao(): CodeSnapshotDao

  companion object {
    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE pack_icons ADD COLUMN overrideCodeMode TEXT")
        db.execSQL("ALTER TABLE pack_icons ADD COLUMN overrideCodeSource TEXT")
        db.execSQL("ALTER TABLE pack_icons ADD COLUMN overrideLastWorkingSource TEXT")
      }
    }

    @Volatile private var instance: ZushikiDatabase? = null

    fun getInstance(context: Context): ZushikiDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          ZushikiDatabase::class.java,
          "zushiki_studio.db",
        )
          .addMigrations(MIGRATION_1_2)
          .build()
          .also { instance = it }
      }
    }
  }
}
