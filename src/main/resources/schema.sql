CREATE TABLE IF NOT EXISTS photos (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    file_path    VARCHAR(500) NOT NULL,
    file_name    VARCHAR(255),
    file_size    INTEGER,
    taken_at     DATETIME,
    camera_model VARCHAR(100),
    ocr_text      TEXT,
    status        VARCHAR(20) DEFAULT 'pending',
    ocr_retry     INTEGER DEFAULT 0,
    vector_status VARCHAR(20) DEFAULT 'pending',
    vector_retry  INTEGER DEFAULT 0,
    import_time   DATETIME
);

CREATE TABLE IF NOT EXISTS photo_vectors (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    photo_id INTEGER NOT NULL UNIQUE,
    vector   BLOB NOT NULL,
    model    VARCHAR(100)
);

CREATE TABLE IF NOT EXISTS tags (
    id   INTEGER PRIMARY KEY AUTOINCREMENT,
    name VARCHAR(100) NOT NULL UNIQUE,
    type VARCHAR(20) DEFAULT 'manual'
);

CREATE TABLE IF NOT EXISTS photo_tags (
      id       INTEGER PRIMARY KEY AUTOINCREMENT,
      photo_id INTEGER NOT NULL,
      tag_id   INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_photos_file_path ON photos(file_path);
CREATE INDEX IF NOT EXISTS idx_photos_status ON photos(status, id);
-- idx_photos_vector_status 不能写在这里：老库的 photos 表还没有 vector_status 列，
-- 建索引会先于 DatabaseMigration 执行而报错，该索引由 DatabaseMigration 在补列后创建
CREATE INDEX IF NOT EXISTS idx_photo_vectors_photo_id ON photo_vectors(photo_id);
CREATE INDEX IF NOT EXISTS idx_photo_tags_photo_id ON photo_tags(photo_id);
CREATE INDEX IF NOT EXISTS idx_photo_tags_tag_id ON photo_tags(tag_id);

-- Agent 聊天记录：持久化，重启后仍可恢复（仅保留最近 50 条）
CREATE TABLE IF NOT EXISTS agent_chat_history (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    role       VARCHAR(20) NOT NULL,
    content    TEXT,
    created_at DATETIME
);

CREATE INDEX IF NOT EXISTS idx_agent_chat_history_created ON agent_chat_history(created_at);