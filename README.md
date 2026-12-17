# 搜忆迹 MemTrace

本地照片库工具。把硬盘里的照片扫描入库，支持文字搜图、以图搜图、OCR 关键词检索，
以及用自然语言指挥 Agent 完成搜索和打标。数据全部保存在本地，不上传云端。

## 功能

- **扫描入库**：指定文件夹递归扫描，解析 EXIF（拍摄时间、相机型号、尺寸），同一文件不重复入库
- **文字搜图 / 以图搜图**：本地 CLIP 服务把文字和图片编码到同一向量空间，按余弦相似度排序
- **OCR 检索**：识别照片中的文字，支持按文字内容搜索
- **标签**：手动打标、按标签筛选，标签与向量混合加权排序
- **对话 Agent**：自然语言搜图、按时间范围批量打标，回复走 SSE 流式输出
- **后台队列**：向量索引与 OCR 都是队列任务，进度存库，重启后继续未完成的部分

## 技术栈

- 后端：Spring Boot 3.5、MyBatis-Plus、SQLite、LangChain4j、rapidocr4j
- 前端：Vue 3、Vite、Element Plus
- 模型：本地 CLIP HTTP 服务（图像/文本向量）；智谱 GLM 用于对话与视觉识别（可选）

## 目录结构

```
src/main/java/com/photo
  controller   REST 接口
  service      扫描、检索、OCR、CLIP 调用、Agent、自动打标
  config       配置类、数据库迁移、向量索引线程池
  entity       实体与 Mapper
src/main/resources
  application.yml  全部可调参数（阈值、线程数、队列、模型地址）
  schema.sql       建表语句
frontend         Vue 3 前端，开发时 /api 代理到 8080
scripts          打包与启动脚本（便携版、安装包、启动器）
接口文档.txt      接口清单与参数说明
```

## 运行

### 准备

- JDK 21
- Node.js 18+
- 一个本地 CLIP 服务，默认地址 `http://127.0.0.1:8000`
  - 该服务不包含在此仓库中，需要自行准备，接口约定：
    - `POST /encode_text`，multipart 字段 `text` → `{"vector": [512 个浮点数]}`
    - `POST /encode_image`，multipart 字段 `file` → `{"vector": [512 个浮点数]}`
  - 服务未启动时，扫描入库、OCR 仍可用，只有向量相关功能不可用

### 启动后端

```bash
./mvnw spring-boot:run
```

服务在 `8080`，数据库和上传文件默认在项目下的 `./data`。
换目录用 `-Dphoto.data-dir=/绝对路径` 或环境变量 `PHOTOOO_DATA_DIR`。

### 启动前端

```bash
cd frontend
npm install
npm run dev
```

开发服务器把 `/api` 代理到 `http://localhost:8080`。

### 配置

对话与打标需要模型 Key，三种方式任选：

1. 启动后进「设置」页填写（写入 `data/app-config.properties`，重启后仍生效）
2. 环境变量：`AGENT_API_KEY`（对话）、`VISION_API_KEY`（视觉识别）
3. 直接改 `application.yml` 里的 `agent.api-key` / `agent.vision.api-key`

其他常用环境变量：`CLIP_SERVICE_URL` 指定 CLIP 地址。
未配置 Key 时，除 Agent 外的功能都能正常使用。

## 打包

```powershell
scripts\build-app.ps1          # 后端 jar + 前端 dist
scripts\build-clip-portable.ps1 # CLIP 服务便携包
scripts\build-launcher.ps1      # 启动器（自动找端口、拉起 CLIP 与主程序）
scripts\build-installer.ps1     # 安装包
```

启动器会依次启动 CLIP、后端并打开浏览器，`stop.bat` 停止全部服务。

## 说明

- 只读扫描，不改动原始照片；删除照片时会同时删除磁盘文件与标签关系
- 向量以 BLOB 存在 SQLite 中，规模到万级时检索为全量打分，没有引入独立向量库
- OCR 与向量索引的线程数、队列长度、相似度阈值都在 `application.yml` 中可调
