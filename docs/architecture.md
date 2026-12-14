# codex-mobile 实施计划

**项目路径**：`/data/data/com.termux/files/home/codex-mobile`  
**目标**：构建原生 Android Codex 客户端，沿用 `dsh-mobile` / `agy-mobile` 的交互与工程模式，以 `codex-cli 0.156.1` 的 `app-server` 为唯一后端。

核心原则：**Native UI、直接使用官方协议、不解析 CLI 输出、不新增中间代理、不重复实现 Codex 的 Agent 逻辑。**

## 1. Architecture & Pairing

```text
Android · codex-mobile
  Compose UI + ViewModel
          │
  Repository / StateFlow / Reducer
          │
  JSON-RPC Client + OkHttp WebSocket
          │ ws://127.0.0.1:<port>
Termux · codex app-server
          │
  Codex sessions / models / skills
  Workspace / Git / Shell / Account
```

### Termux 启动器

提供 `server/codex-server.sh`：

- `start | stop | restart | status | pair | logs`
- 检查 `codex` 版本、端口、进程及依赖。
- 启动 `codex app-server --listen ws://127.0.0.1:<port>`。
- 默认启用 `--ws-auth capability-token`，具体 token 配置以本机 CLI 为准。
- 管理 PID、日志、token，敏感文件权限 `600`。
- 使用 `/readyz` 判断启动完成，`/healthz` 检查存活。
- 通过 Android Intent 打开配对页面。

### Deep Link

```text
codexmobile://pair?host=127.0.0.1&port=8765&token=...
```

- `MainActivity` 处理首次启动及 `onNewIntent`。
- 展示连接确认页，默认仅接受 loopback 地址。
- 配对成功后通过 Android Keystore 保护凭据。
- 不记录完整 URI、token 或认证请求头；优先使用显式 package Intent。
- 支持手动配对、重新配对、断线重连。

Android 不负责直接启动 Termux 子进程，双方通过 WebSocket 解耦。

## 2. Package & File Layout

沿用本地 `dsh-mobile` 构建模板，先对照两个现有项目的主题、导航、组件及构建脚本。

```text
codex-mobile/
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── res/
│   └── java/app/codexmobile/
│       ├── CodexApplication.kt
│       ├── MainActivity.kt
│       ├── core/
│       │   ├── network/       # WebSocket、health、重连
│       │   ├── rpc/           # JSON-RPC、请求路由
│       │   ├── protocol/      # DTO、methods、events
│       │   ├── pairing/       # Deep Link、凭据
│       │   └── storage/       # DataStore、缓存
│       ├── data/
│       │   ├── CodexRepository.kt
│       │   ├── ThreadRepository.kt
│       │   ├── FileRepository.kt
│       │   └── TerminalRepository.kt
│       ├── state/
│       │   ├── AppState.kt
│       │   ├── ThreadReducer.kt
│       │   ├── ItemReducer.kt
│       │   └── RpcEvent.kt
│       └── ui/
│           ├── navigation/
│           ├── theme/
│           ├── components/
│           ├── pairing/
│           ├── threads/
│           ├── chat/
│           ├── approvals/
│           ├── diff/
│           ├── files/
│           ├── terminal/
│           └── settings/
├── server/codex-server.sh
├── protocol/                 # 0.156.1 schema、fixtures
├── tools/build
└── docs/
```

**技术栈**：AGP `9.4.1`、Kotlin `2.4.20`、Compose BOM `2026.09.00`、OkHttp `4.12.0`、kotlinx-serialization、Coroutines、StateFlow、latex-renderer-android、Termux `aapt2`。

首版保持单 `app` module，避免不必要的构建复杂度。

## 3. Protocol & State Reducer

### 协议层

**优先从本机 `0.156.1` 导出 JSON Schema / TypeScript definitions**，结合真实通信 fixtures 固定协议契约，不凭文档猜测字段。

```text
Disconnected → Connecting → Initializing → Ready
                    ↑                         │
                    └──── Reconnecting ───────┘
```

连接建立后执行 `initialize` → `initialized`，再加载账户、模型、线程等数据。

`JsonRpcClient` 统一处理：

- Client request → pending map → response。
- Server notification → typed `RpcEvent`。
- Server request → pending interaction → 用户响应。
- 超时、取消、错误映射、未知事件兼容。
- 仅按实际协议发送 JSON-RPC envelope。

### State 模型

```text
AppState
 ├── connection
 ├── account / rateLimits / models / skills
 ├── threadIndex
 ├── threads[threadId]
 │    ├── turns[turnId]
 │    ├── items[itemId]
 │    ├── itemOrder
 │    ├── diff
 │    └── draft
 ├── pendingInteractions[requestId]
 └── terminalSessions[processId]
```

采用单向数据流：`UI Intent → Repository → RPC → Event → Reducer → StateFlow → Compose`。

| 功能 | 实现策略 |
|---|---|
| Threads | `thread/list`、start、resume、read、archive；分页、历史恢复、工作目录切换 |
| Chat | `turn/start`、interrupt、steer；模型、reasoning effort、sandbox 与审批策略选择 |
| Streaming | 按 thread/turn/item ID 合并增量；completed 内容作为最终快照；批量刷新避免频繁重组 |
| Items | 分类型渲染 assistant、reasoning、command、fileChange、tool、plan；未知类型保留原始 JSON |
| Approvals | `item/*/requestApproval` 显示命令、目录、变更及风险；按协议提供允许/拒绝选项，禁止自动批准 |
| User Input | `item/tool/requestUserInput` 动态生成问题表单，使用原始 RPC ID 回复 |
| Diff | 聚合 turn diff 与 fileChange；文件列表、行级增删、高亮、折叠 |
| Files | `fs/*` + `fuzzyFileSearch`；目录浏览、预览、搜索、`@file` 引用 |
| Terminal | `command/exec*` PTY；输入、输出、resize、终止、ANSI 渲染；独立于聊天命令卡片 |
| Account | `account/read`、`account/rateLimits/read`；额度、重置时间、登录状态 |
| Skills | `skills/list`；选择器、详情、输入框引用 |

**重连策略**：重新握手并恢复当前 thread，使用服务端快照校准本地状态；不盲目重发 `turn/start`、命令或审批结果。

## 4. Parallel Workstreams

先由主 Agent 固定 package、协议接口、状态模型及 UI contracts，再并行开发。

| Workstream | Gemini tier | 负责范围 |
|---|---|---|
| A. 工程基座 | `flash` | 模板迁移、Gradle、Manifest、主题、`tools/build` |
| B. Termux & Pairing | `inherit/pro` | 启动器、认证、Deep Link、凭据安全 |
| C. Protocol Core | `inherit/pro` | Schema、DTO、WebSocket、RPC、重连 |
| D. State Engine | `inherit/pro` | Reducer、流式合并、历史恢复、并发一致性 |
| E. Chat UI | `inherit/pro` | 消息时间线、Markdown、LaTeX、Composer、工具卡片 |
| F. Threads & Settings | `flash` | Drawer、线程列表、模型、Skills、额度页面 |
| G. Approvals & Diff | `inherit/pro` | 双向 RPC、动态表单、变更审阅 |
| H. File Browser | `flash` | 文件树、搜索、预览、文件选择 |
| I. PTY Terminal | `inherit/pro` | PTY 生命周期、ANSI、键盘输入、resize |
| J. Tests & Docs | `flash` | Fixtures、基础测试、安装及使用文档 |

**主 Agent（`inherit/pro`）**：架构决策、共享接口、依赖集成、协议审计、最终编译及真机验收。各子 Agent 独占文件范围，避免同时修改共享 DTO、导航及 Gradle。

### 交付顺序

- **P0**：工程可编译 → Server → 配对 → 握手。
- **P1 / MVP**：线程列表 → 新建/恢复 → 流式聊天 → 中断 → 审批。
- **P2**：Diff、Files、模型、Skills、额度、User Input。
- **P3**：PTY、重连完善、性能优化、完整回归。

## 5. Verification Checklist

### Build & Pairing
- [ ] Termux `./tools/build` 成功生成并安装 APK。
- [ ] 启动器重复 start/stop 安全，健康检查正常。
- [ ] Deep Link 冷启动、热启动、错误 token、重新配对均正确。
- [ ] 无 token 日志泄漏，服务仅监听 loopback。

### Protocol & Functional
- [ ] 与真实 `codex-cli 0.156.1` 完成握手。
- [ ] 创建、恢复、切换、归档线程正常。
- [ ] 流式输出无重复、丢字、乱序或跨线程污染。
- [ ] 命令审批、文件审批、拒绝、用户输入完整闭环。
- [ ] Diff 与实际工作区变更一致。
- [ ] 文件搜索、中文路径、PTY 输入输出与 resize 正常。
- [ ] 模型、Skills、账户及额度与服务端一致。

### Reliability
- [ ] Reducer fixture replay、RPC timeout、未知事件单元测试通过。
- [ ] 断网、Server 重启、后台恢复、旋转屏幕不重复执行任务。
- [ ] 长会话、大量工具输出、长 Markdown 不出现明显卡顿或 OOM。
- [ ] 对照 `dsh-mobile` / `agy-mobile` 完成导航、主题、键盘及系统返回行为验收。

**首个里程碑：在 Termux 一键启动服务并配对 APK，完成一次真实 Codex 对话、命令审批、文件修改及会话恢复的端到端闭环。**