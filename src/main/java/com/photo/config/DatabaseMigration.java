package com.photo.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 数据库结构迁移：为已存在的 photos 表补齐新增列。
 * SQLite 不支持 ADD COLUMN IF NOT EXISTS，只能启动时检查再 ALTER。
 * 用 InitializingBean 而非 CommandLineRunner：PhotoIndexService 在 @PostConstruct 里就要读写
 * vector_status，必须保证迁移先执行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DatabaseMigration implements InitializingBean {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void afterPropertiesSet() {
        addColumnIfMissing("photos", "import_time", "DATETIME");
        addColumnIfMissing("photos", "ocr_retry", "INTEGER DEFAULT 0");
        addColumnIfMissing("photos", "vector_status", "VARCHAR(20) DEFAULT 'pending'");
        addColumnIfMissing("photos", "vector_retry", "INTEGER DEFAULT 0");
        backfillVectorStatus();
        createVectorStatusIndex();
    }

    /**
     * 老库升级后新列默认是 pending，但已有向量的照片不该重复索引，直接标成 done。两条 SQL 都幂等。
     */
    private void backfillVectorStatus() {
        try {
            jdbcTemplate.update(
                    "UPDATE photos SET vector_status = 'pending' WHERE vector_status IS NULL");
            jdbcTemplate.update(
                    "UPDATE photos SET vector_status = 'done' WHERE vector_status <> 'done' "
                            + "AND EXISTS (SELECT 1 FROM photo_vectors v WHERE v.photo_id = photos.id)");
            // 反向自愈：状态是 done 但向量记录丢了（写向量途中被强杀），重新排队
            jdbcTemplate.update(
                    "UPDATE photos SET vector_status = 'pending' WHERE vector_status = 'done' "
                            + "AND NOT EXISTS (SELECT 1 FROM photo_vectors v WHERE v.photo_id = photos.id)");
        } catch (Exception e) {
            log.warn("向量状态回填失败: {}", e.getMessage());
        }
    }

    /**
     * 索引必须等补列之后才建：schema.sql 在建表后立即执行，老库那时还没有 vector_status 列，
     * 放那里会让整个 SQL 初始化失败、应用起不来。
     */
    private void createVectorStatusIndex() {
        try {
            jdbcTemplate.execute(
                    "CREATE INDEX IF NOT EXISTS idx_photos_vector_status ON photos(vector_status, id)");
        } catch (Exception e) {
            log.warn("创建向量状态索引失败: {}", e.getMessage());
        }
    }

    private void addColumnIfMissing(String table, String column, String columnDef) {
        try {
            List<Map<String, Object>> columns = jdbcTemplate.queryForList(
                    "PRAGMA table_info(" + table + ")");
            boolean exists = columns.stream()
                    .anyMatch(row -> column.equalsIgnoreCase((String) row.get("name")));
            if (!exists) {
                jdbcTemplate.execute(
                        "ALTER TABLE " + table + " ADD COLUMN " + column + " " + columnDef);
                log.info("数据库迁移：为表 {} 新增列 {}", table, column);
            }
        } catch (Exception e) {
            log.warn("数据库迁移检查失败（表 {} 可能不存在或已处理）: {}", table, e.getMessage());
        }
    }
}
