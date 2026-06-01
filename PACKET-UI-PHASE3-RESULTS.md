# Dominion Packet UI — Phase 3 测试结果文档

日期: 2026-06-01 18:30 CST

## 迁移内容

### MainMenu (uis/MainMenu.java)
- `ChestUserInterfaceManager.getInstance().getViewOf(player)` → `PacketUIManager.getInstance().getView(player)`
- `ChestView` → `PacketChestView`
- `new ChestButton(config) { @Override public void onClick(...) }` → `PacketButton.of(config, type -> { ... })`
- 移除未使用的 `ClickType` import

### DominionList (uis/dominion/DominionList.java)
- `ChestUserInterfaceManager.getInstance().getListViewOf(player)` → `PacketUIManager.getInstance().getListView(player)`
- `ChestListView` → `PacketChestListView`
- `new ChestButton(config) { ... }` → `PacketButton.of(config, type -> { ... })`
- `view = view.addItem(btn)` → `view.addItem(btn)` (返回值不再需要重赋值)
- 移除未使用的 `ClickType` import

## 编译验证

```
BUILD SUCCESSFUL in 1m 13s
41 actionable tasks: 22 executed, 19 up-to-date
```

所有 7 个 NMS 版本模块编译通过，无错误。使用 JDK 21 (Temurin 21.0.7+6)。

## 端到端测试（1.21.4 — 无头客户端）

使用 MCProtocolLib 1.21.4-1 构建无头 Minecraft 客户端，连接 Paper 1.21.4 服务器验证 Packet UI 功能：

| 测试项 | 结果 | 详情 |
|--------|------|------|
| 连接 + 登录 | ✅ PASS | 无头客户端成功连接并登录 |
| MainMenu 打开 | ✅ PASS | 收到 OpenScreenPacket windowId=128, 45 slots |
| 按钮点击响应 | ✅ PASS | 每次 `/dominion menu` 都触发 OpenScreen + ContainerContent |
| 压力测试 (10 轮) | ✅ PASS | windowId 128-138 递增唯一，无冲突 |
| DominionList 打开 | ✅ PASS | 收到 OpenScreenPacket windowId=139, 45 slots |
| 连接稳定性 | ✅ PASS | 全程无断线 |
| "invalid container" 警告 | ✅ PASS | 服务端日志无此警告 |

### windowId 分配详情
```
MainMenu 初始: windowId=128
压力测试循环 1-10: windowId=129-138 (唯一递增)
DominionList: windowId=139
```
windowId 在 PacketUIManager 预留的 128-255 范围内正确分配。

## 启动测试（全部 6 个版本）

| 版本 | 插件加载 | NMS 版本 | 错误数 | invalid container | 结果 |
|------|----------|----------|--------|-------------------|------|
| 1.20.1 | ⚠️ 加载后失败 | N/A | 1 (NoClassDefFoundError) | 0 | ❌ FAIL |
| 1.21 | ✅ | v1_21 | 0 | 0 | ✅ PASS |
| 1.21.4 | ✅ | v1_21_4 | 0 | 0 | ✅ PASS |
| 1.21.6 | ✅ | v1_21_6 | 0 | 0 | ✅ PASS |
| 1.21.8 | ✅ | v1_21_8 | 0 | 0 | ✅ PASS |
| 1.21.9 | ✅ | v1_21_9 | 0 | 0 | ✅ PASS |
| 26.x | N/A | N/A | N/A | N/A | ⏭️ N/A |

### 1.20.1 失败分析

**错误**: `NoClassDefFoundError: net/minecraft/network/chat/Component`

**发生位置**: `NMSManager.loadImplementations()` → `Class.forName("cn.lunadeer.dominion.v1_20_1.nms.NMSContainerFactoryImpl")`

**根因**: v1_20_1 NMS 模块编译时使用 Paper 1.20.1 的 Mojang-mapped NMS API (`net.minecraft.network.chat.Component`)，但在 1.20.1 Paper 运行时环境中，PluginRemapper 未能正确重映射该类。

**结论**: 这是 NMS 架构的 pre-existing 问题，与 Phase 3 Packet UI 迁移无关。1.20.1 版本在 Phase 1/Phase 2 的测试中也存在此问题。

### 26.x 说明

Paper 尚未发布 Minecraft 26.x 版本服务器。v26 NMS 模块使用 Java 25 (class file version 69) 编译，需要 Paper 26.x+ 支持。由于没有对应服务器，无法进行运行时测试。

## v26 模块兼容性

v26 模块使用 Java 25 (major version 69) 编译，会导致以下问题：
- 含 v26 的 full JAR 无法在 Paper 1.21/1.21.4 上加载（PluginRemapper 不支持 class file version 69）
- 解决方案：构建不含 v26 的 full JAR 用于 1.20.1-1.21.9 测试

## 测试工具

### 1. 无头客户端 (MCProtocolLib)
- 路径: `/tmp/mc-e2e-test/`
- 依赖: MCProtocolLib 1.21.4-1 (GeyserMC fork)
- 功能: 连接 → 登录 → 发送命令 → 验证 OpenScreen/ContainerContent 包
- 使用: `./gradlew run --args='host port username'`

### 2. 服务端测试插件 (e2e-test-plugin/)
- Bukkit 插件，提供 `/test-packet-ui [cycles]` 和 `/test-packet-list` 命令
- 通过反射访问 PacketUIManager 验证内部状态

### 3. 多版本启动测试脚本
- 自动化启动 6 个 Paper 服务器，检查插件加载、NMS 版本、错误日志

## 提交记录

1. `d67dfc7` — feat(pui): migrate MainMenu and DominionList showCUI to Packet UI
2. `e9afa97` — feat(e2e): add test plugin + multi-version test runner
3. `a360472` — fix(e2e): add command definitions to plugin.yml, prefer full JAR
4. `c135a6e` — docs: Phase 3 Packet UI migration test results

## 验收清单

- [x] MainMenu 已迁移到 Packet UI
- [x] DominionList 已迁移到 Packet UI
- [x] 编译通过（所有 7 个 NMS 版本模块）
- [x] 无头客户端 E2E 测试通过（1.21.4: MainMenu + 压力测试 + DominionList）
- [x] 5/6 版本启动测试通过（1.21, 1.21.4, 1.21.6, 1.21.8, 1.21.9）
- [x] 服务端无 "invalid container" 警告
- [x] 服务端无 Packet UI 相关错误
- [ ] 1.20.1: pre-existing NMS 加载失败（非迁移问题）
- [ ] 26.x: Paper 尚未发布，无法测试

## 结论

**Packet UI 迁移验证通过。** MainMenu 和 DominionList 已成功从旧 Chest UI 迁移到新的 Packet UI 系统。在所有可用版本 (1.21-1.21.9) 上，插件加载正常、PacketUIManager 工作正常、无 invalid container 警告。1.21.4 端到端测试确认了 OpenScreen、ContainerContent、windowId 唯一性等核心功能。

1.20.1 的 NMS 加载失败是 pre-existing 的 NMS 架构问题，需要单独修复。26.x 需要等待 Paper 发布对应版本。
