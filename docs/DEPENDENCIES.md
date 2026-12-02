# SmartLine-Ops｜依賴版本與實際驗證

規劃日期：2026-12-02。核心版本已鎖定；未執行 Maven/npm/Docker 解析、未實測相容性。Codex Phase 0 填入實際版本與可重現證據，不自行另選技術棧。

| 元件 | 固定版本線 | 查證／參考 |
|---|---|---|
| Java | 21 LTS | Eclipse Temurin 官方 image，實際安全 patch/digest 待解析 |
| Spring Boot | 4.2.0 | https://spring.io/blog/2026/11/19/spring-boot-4-2-0-available-now/ |
| Spring AI BOM | 2.1.0 | https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/ |
| FUXA | 1.3.6 | https://github.com/frangoteam/FUXA/releases/tag/v1.3.6 |
| PostgreSQL / pgvector | 17 / 0.8.x | https://github.com/pgvector/pgvector |
| Node.js | 24 LTS | https://nodejs.org/en/about/previous-releases |
| React / TS / Vite / Router / ECharts | React 19，其他相容 stable patch | npm 官方 registry + lockfile |
| PDFBox / POI | 3.x / 5.x | Apache 官方 release，安全 patch |
| Nginx | stable | https://nginx.org/en/download.html |
| Gemini chat/audio | gemini-3.5-flash-lite | https://ai.google.dev/gemini-api/docs/models |
| Gemini embedding | gemini-embedding-001 768維 | https://ai.google.dev/gemini-api/docs/embeddings |
| Certbot | >=5.4 stable | https://letsencrypt.org/2026/03/11/shorter-certs-certbot |

版本解析規則：選指定版本線的官方可取得非 prerelease、安全 patch，確定 Maven BOM 管理相依與 starter artifact、npm peer dependency、Docker architecture/digest。Boot/AI/FUXA 核心固定版本不可擅自更換。若有安全漏洞或無法取得，記錄重現交 GPT 決策；其餘依既定相容版本線機械式鎖定。不可使用 latest 或 SNAPSHOT。

Phase 0 補充欄位：實際版本、artifact/image tag/digest、官方來源、解析命令、日期、相容性結果 PASS/FAIL/BLOCKED/NOT_RUN。特別驗證 FUXA 內建 Node-RED 啟動及持久化、MCP 真實 handshake、Gemini chat/embedding/audio 實際帳號，不能把發行頁面當成整合測試。
