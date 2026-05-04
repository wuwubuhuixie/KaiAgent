# KaiAgent

基于 Spring Boot 的智能对话与知识库：ReactAgent 主流程，上传文档经 Milvus 索引后可通过工具按需混合检索（向量 + 关键词 + RRF）。

**作者：** Kai

---

## 环境要求

| 依赖 | 说明 |
|------|------|
| JDK | 17 |
| Maven | 3.8+ |
| Docker | Docker Engine 20.10+，并安装 **Compose V2**（`docker compose`）或旧版 `docker-compose` |
| 阿里云 DashScope | 需 API Key，用于对话与向量嵌入 |

### Docker 安装（简要）

- **Windows / macOS**：安装 [Docker Desktop](https://www.docker.com/products/docker-desktop/)，安装完成后在终端执行 `docker version` 确认可用。
- **Linux（Debian/Ubuntu 示例）**：
  ```bash
  sudo apt-get update
  sudo apt-get install -y docker.io docker-compose-plugin
  sudo systemctl enable --now docker
  docker version
  ```
  若需无 `sudo` 使用 Docker，将当前用户加入 `docker` 组后重新登录。

---


## 端口说明

| 服务 | 端口 | 说明 |
|------|------|------|
| 本应用（HTTP） | **9900** | REST API、`http://localhost:9900` 静态页 |
| Milvus gRPC | **19530** | `application.yml` 中 `milvus.host` / `milvus.port` 默认连接 |
| Milvus 管理 HTTP | **9091** | 容器内健康检查等（`vector-database.yml` 映射） |
| Attu（Milvus UI） | **8000** | 浏览器访问 `http://localhost:8000` |
| MinIO API | **9000** | Milvus 依赖，一般无需浏览器访问 |
| MinIO 控制台 | **9001** | `http://localhost:9001`（默认账号见 compose 文件） |
| Prometheus（可选） | **9090** | 若本机运行 Prometheus，与 `prometheus.base-url` 一致时工具可查告警 |

---

## 启动步骤

### 1. 配置 API Key

**Linux / macOS：**

```bash
export DASHSCOPE_API_KEY=sk-5f14649809fe44bb9610ffa1e8d952b7
```

**Windows（PowerShell）：**

```powershell
$env:DASHSCOPE_API_KEY="你的DashScope_API_Key"
```

应用从环境变量读取（见 `application.yml` 中 `${DASHSCOPE_API_KEY}`）。未设置时对话与嵌入会失败。

### 2. 启动 Milvus（Docker）

在项目根目录执行：

```bash
docker compose -f vector-database.yml up -d
```

若仅安装旧版 Compose，可改为：

```bash
docker-compose -f vector-database.yml up -d
```

首次拉镜像较慢。可用 `docker ps` 查看 `milvus-standalone` 等容器是否为 `Up`。约 1～2 分钟后再启动应用更稳妥。

### 3. 启动 Spring Boot

```bash
mvn clean package -DskipTests
mvn spring-boot:run
```

或在 IDE 中运行主类 `org.example.Main`。

启动成功后：

- 接口与页面：`http://localhost:9900`
- Milvus 健康检查（若已暴露）：`GET http://localhost:9900/milvus/health`

### 4.（可选）Makefile 一键准备

已安装 `make` 时，可在项目根目录执行：

```bash
make init
```

将依次：启动 `vector-database.yml`、后台启动 Spring Boot、等待服务就绪。**不包含**批量文档上传；批量上传可先创建 `docs/` 目录放入 `.md`，再执行 `make upload`（见 `Makefile` 中 `DOCS_DIR`）。

---

## 常用命令

| 操作 | 命令 |
|------|------|
| 停止 Milvus 栈 | `docker compose -f vector-database.yml down` |
| 上传单个文件并索引 | `curl -X POST http://localhost:9900/api/upload -F "file=@路径/文件.md"` |
| 非流式对话 | `curl -X POST http://localhost:9900/api/chat -H "Content-Type: application/json" -d "{\"Id\":\"s1\",\"Question\":\"你好\"}"` |
| 流式对话 | `POST http://localhost:9900/api/chat_stream`，Body 同上，响应为 SSE |

请求体字段支持 `Id` / `id`、`Question` / `question`（Jackson 已配置别名）。

---

## 许可证

MIT
# KaiAgent
