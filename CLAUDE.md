# AI策略助手（celue-ai）

安卓 App，包名 `com.celue.ai`。主页面是和 AI 对话，AI 用工具查开奖、做纯数据统计、存策略、记预测。

> **最高架构红线**：修改任何提示词、工具、统计、记忆或工作流代码前，**必须先通读根目录 [工作流与工具定位.md](工作流与工具定位.md)**。任何偏离该宪法的新增功能均视为违规设计。

> **2026-11-20 工作流清零重塑**：彻底移除回测模拟、打分排行榜、机械出号、官僚门禁与股票/金融/ML 体系，回归 **5 步推演工作流 + 8 个工具**（6 个业务工具 + `search_memory` + `read_tool_output`）。工具只提供真实数据与记录存取，AI 是唯一的分析与选号大脑；每次推演必须先展示结果并询问用户「是否保存本期预测单？」，未经用户明确确认严禁调用 `record_prediction`。

旧项目（Niuliubate、Mayabate、mtcodbate、caice 及 `99-归档/`）的代码一律不抄；界面样式仅参考已确认设计，所有工作流、统计与工具边界以 [工作流与工具定位.md](工作流与工具定位.md) 为准。

## 构建与测试

```bash
gradle :app:assembleRelease          # 正式包（可通过 CELUE_RELEASE_* 环境变量指定正式签名）
gradle :app:assembleDebug            # 测试包（包名 com.celue.ai.debug）
gradle :app:testDebugUnitTest        # 单元测试（未传 -Pcelue.v1db 时 2 项真机库迁移测试按预期跳过）
```

三种构建：`release`（给用户，包名 `com.celue.ai`，**TEST_HOOKS=false**）、`debug`（包名 `com.celue.ai.debug`，桌面名「AI策略助手 测试」）、`benchmark`（`com.celue.ai.benchmark`，不可调试、带测试入口，用来量帧率）。只有 debug/benchmark 有测试入口；测试包和用户的 release 是两个独立的 App，测试只装、只用测试包，不碰用户的会话、Key 和预测。

## 代码结构

| 目录 | 内容 |
|---|---|
| `workflow/` | 六合彩选号解析与上限 `Picks`（`PicksParser`，特码 ≤ 10 / 连码 ≤ 6 组 / 连肖 ≤ 6 组）、预测入库 4 条基础防错校验（号码合法与上限、一期一单、策略存在且匹配彩种、期号对齐） |
| `lottery/` | 彩种、号码规则（生肖按农历年推算、波色/五行/合数查 assets 里的两个 JSON）、开奖解析 / 期号推算 / 纯选号对奖（`DrawParsing`、`Judge`，纯函数） |
| `data/` | Room 第 7 版（零 DDL 迁移兼容保留用户历史数据：会话、消息、开奖缓存、用量、策略/版本、复盘、纯文字经验提醒 `lessons`、三层记忆 `memory` + FTS5、工具全文等）、开奖仓库（同步计划 `SyncPlan`、入库纯选号对奖结算）、工作流仓库 `WorkflowStores`、网络监控 `ApiMonitor`、三层自动记忆 `MemoryStore`（L1 工作 / L2 事件 / L3 长期经验与偏好）、设置（Keystore 加密） |
| `ai/` | 对话引擎 `ChatEngine`（Anthropic / OpenAI 共用工具循环）、`OpenAiWire`、8 个工具 `AiTools`（业务 6 个：`draws` / `past_predictions` / `reviews` / `lottery_stats` / `strategy` / `record_prediction`；记忆与底层辅助 2 个：`search_memory` / `read_tool_output`）、极简系统提示词 `SystemPromptV2`（5 步工作流与先问后存原则）、`ContextManager`（触发 L1 摘要与 `read_tool_output` 压缩）、开奖后自动复盘 `AutoReview`（仅调用 `draws`/`past_predictions`/`reviews(write)` 写纯复盘） |
| 纯统计计算层 | 只依赖 `lottery/` 的纯六合彩统计计算（开奖序列、当年 49 码属性对照、单维次数/遗漏/连开、属性走势、跟随/共现/重号/切换原始统计、纯组合统计与多条件交集），严禁打分、排行、回测与机械出号 |
| `i18n/` | 多语言：语种 `Lang`、消息目录 `Msg`（`MsgZh` / `MsgEn`）、引擎标签翻译 `Labels` |
| `ui/` | Compose 界面：`theme/Tokens.kt`、`kit/`、`icons/`；`chat/`（`PredictionCard` 展示特码/连码/连肖选号与推演依据逻辑）；`strategy/`（聚焦挑法打法 `method`、简介与修改记录；纯复盘卡 `ReviewScreen`）；`prediction/`、`draw/`、`vendor/`、`settings/`、`logs/`（`LogScreen` 运行日志与接口延迟探测） |
| `core/` | 进程内日志系统 `AppLog`（按天持久化，保留 7 天） |

## 新 5 步工作流与 8 工具摘要

- **5 步工作流**：
  1. **查资料（按需并行）**：`draws`（历史开奖与目标期号）、`past_predictions`（往期预测与结算结果）、`reviews`（往期复盘与提醒）、`strategy`（挑法打法）、`search_memory`（按需检索跨会话记忆）；若上期已开奖未复盘，AI 主动先复盘再推本期，不靠程序硬阻断。
  2. **查纯统计事实（按需）**：`lottery_stats`（数据统计）提供 5 个纯统计动作：`catalog`（当年 49 码属性对照）、`stats`（次数/当前遗漏/最大遗漏/平均遗漏/连开）、`trend`（近 N 期属性走势）、`relation`（跟随/共现/重号/切换原始次数与比例）、`combos`（纯组合统计：多条件交集及指定连码/连肖/多属性同期同出历史次数）。
  3. **AI 独立推演与维护打法**：AI 综合真实数据与复盘独立选号；如需新建或调整挑法打法，调 `strategy(create/revise)` 即建/改版即生效（`method` 存挑法打法正文，无候选/激活/解锁状态机，无打分/合流公式）。
  4. **展示结果并询问是否保存**：呈现所用策略、关键依据与推演逻辑、本期选号，结尾询问「是否保存本期预测单？」；**仅在用户明确确认后**调 `record_prediction` 落库。
  5. **开奖复盘与自动记忆沉淀**：开奖后调 `reviews(write)` 记录复盘与纯文字经验提醒；L1/L2/L3 三层记忆由系统在存单、复盘、改策略与长会话节点自动写入。
- **底层辅助工具**：`read_tool_output` 仅在长会话旧结果被压缩并附带 `outputId` 时按需翻页取回原文，日常推演不调用。
- **极简工具定义规范**：全部 8 个工具的 `description` 与参数说明保持极简，仅写明作用、参数名与合法取值，不夹带选号指导或流程说教。

## 必须守住的规则

- **保存决定权归用户**：AI 推演完成后必须先展示选号与推演逻辑，并询问是否保存；未经用户确认严禁调用 `record_prediction`。
- **数据底线（仅 4 条）**：`record_prediction` 仅校验号码格式与数量上限（特码 ≤ 10、连码 ≤ 6 组、连肖 ≤ 6 组）、同彩种同期一单、策略归属存在、期号对齐；严禁打分、排行、步骤打卡与程序级硬规则拦截。
- **纯命中结算**：三玩法（特码、连码、连肖）独立判定 `HIT` / `MISS` / `NOT_PLAYED`；未参与玩法不得计为失败。
- **经验只在复盘增删**：纯文字经验提醒（`kind="reminder"`）仅由复盘 `reviews(write)` 写入或停用，不设独立经验编辑页，并同步自动沉淀到 L3 长期记忆。
- **数据库零 DDL 迁移兼容**：保持 Room v7 表结构不动，确保用户手机既有开奖、会话、策略、预测与复盘记录 100% 保留。
- **历史只追加不改写**：思考块连同 signature 原样回传；别家厂商的思考块不回传；回退分界块及其之前的思考 / 工具调用不回传；落单的 tool_use / tool_result 去掉。改 `Blocks.toParams` 必须跑 `EngineTest`。
- **OpenAI 协议**：思考（`reasoning_content` / `reasoning`）只显示、不落回历史；工具结果错误加 `Error: ` 前缀；发请求前 `HistoryCompactor` 保留当前轮完整工具结果，仅压缩已结束历史轮且含 `outputId` 的旧工具结果；`max_completion_tokens` 只给 gpt-5 / o 系列，其余用 `max_tokens`；`reasoning_effort` 只在厂商 `thinking = EFFORT` 时发；鉴权固定 `Authorization: Bearer`。流式解析用 `OpenAiWire.SseLines`，工具调用用 `ToolAccumulator`；改这些要跑 `OpenAiWireTest`。
- **真机调试入口**：debug / benchmark 包支持通过 `am start` 传入 intent 参数直达子页面或驱动测试（`cleardebug` 钩子默认保持禁用状态）：

```bash
am start -n com.celue.ai.debug/com.celue.ai.MainActivity --es vendor custom --es key test --es base http://127.0.0.1:8787 --es model mock-model
am start -n com.celue.ai.debug/com.celue.ai.MainActivity --ez new true --es prompt "首期"
am start -n com.celue.ai.debug/com.celue.ai.MainActivity --es open drawer|draws|strategies|predictions|vendors|settings|models|chat|strategy:<id>|reviews:<策略id>|review:<复盘id>
am start -n com.celue.ai.debug/com.celue.ai.MainActivity --es theme dark|light|system --es reset <厂商id>
am start -n com.celue.ai.debug/com.celue.ai.MainActivity --ez testconn true --es open vendor:<id>
am start -n com.celue.ai.debug/com.celue.ai.MainActivity --ez revealfirst true --es open drawer
am start -n com.celue.ai.debug/com.celue.ai.MainActivity --ez seed true --es open strategies
```

## 文档约定

- [工作流与工具定位.md](工作流与工具定位.md)：项目根目录最高定盘宪法。
