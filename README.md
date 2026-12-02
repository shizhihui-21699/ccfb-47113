# 频率指配校核服务（Scala）

无线电管理机构的频率指配校核服务原型：新申请的对讲机 / 基站从可用频段中挑选频率时，
自动校核**互调落点、收发双工间隔、同频/邻道保护距离（按功率与天线高度）、
边境邻国协调频率避让**等约束，并给出可行信道排序推荐与逐条违规明细。

> **数据声明**：`data/fictional-network.json` 中的省份（澜江省）、城市/台站、
> 频段、频率、许可号、邻国（北原国 / 西林国）与协调函号**全部为虚构**，
> 规则参数也是透明的简化工程模型标定值，仅用于演示与测试，不对应任何真实频率指配。

技术栈：**Scala 2.13 + JDK 17+，零第三方依赖**。HTTP 服务使用 JDK 内置
`com.sun.net.httpserver`，JSON 解析/序列化为自带的极简实现。

---

## 1. 校核规则

对每个候选发射频率 `f_tx`（单工模式 `f_rx = f_tx`；双工模式 `f_rx = f_tx + Δ`，
`Δ` 由频段计划规定，也可在 `/api/check` 中显式给出 `rxHz` 校核指定收发对）依次执行：

| 规则码 | 名称 | 判定内容 |
|---|---|---|
| `band-grid` | 频段与信道栅格 | 发射频率必须落在频段定义的 12.5 kHz 信道栅格上；信道宽度不超过频段上限且为栅格整数倍；配对接收频率落在收信段与接收栅格上 |
| `duplex-spacing` | 收发间隔 | `|f_rx − f_tx − Δ_required| ≤ tolerance`（默认容差 1 kHz） |
| `channel-occupancy` | 同址占用 | 与**同址/共站**（站距 ≤ `coLocatedKm=0.5` km）既有许可的任一收发频率精确重合 → 硬性阻断。远距离同频属于频率复用，交给下一条规则裁决 |
| `protection-distance` | 保护距离 | 对候选/既有之间的三对频率关系（候选发↔既有发、候选发→既有收、既有发→候选收），按信道间隔分档计算所需站距，实际站距不足即阻断 |
| `intermodulation` | 三阶互调 IM3 | 同址或相邻站址簇（半径 `imRadiusKm=3 km`）内所有发射源两两组合，计算 `2f₁−f₂` 与 `2f₂−f₁`；产物落入簇内任一接收频率（容差 `imToleranceHz=±6.25 kHz`）即命中。**涉及候选频率的为 ERROR（必须避开）**；既有发射之间已存在的互调作为 `WARNING` 环境隐患审计输出 |
| `border-coordination` / `border-zone` | 边境协调 | 申请站址到边境折线距离 ≤ `bufferKm=15 km` 时给出 `INFO` 提示；候选任一频率（发射腿或接收腿）命中已协调给邻国的频率（容差 ±6.25 kHz）→ `ERROR` |

### 保护距离模型（简化、可标定）

信道间隔分档基础距离 `d0`：同频（0 档）28 km、相邻信道（±1 档）14 km、
次相邻（±2 档）6 km；间隔更大不约束。在此基础上按功率与天线高度修正：

```
d_req = d0
      + kp · log10(ERP_干扰 / ERP_ref)          # kp=5, ERP_ref=25 W
      + kh_i · (√h_干扰 − √h_ref)             # kh_i=1.1, h_ref=30 m
      + kh_v · (√h_受扰 − √h_ref)             # kh_v=0.5
ERP = P_tx · 10^(G_dBi/10)
```

发射-发射对取两个方向计算结果的保守最大值。所有常数在
`data/fictional-network.json` 的 `ruleConfig` 中可调。

### 搜索与排序

`/api/assign` 遍历所选频段的全部信道栅格（本数据共 320 + 400 + 80 = 800 个候选），
逐信道校核后按分数降序排列：

```
score = 100 + 2 ·（与全网既有频率的最小信道间隔数）
        − 1000 ·（ERROR 数）− 10 ·（候选相关 WARNING 数）
        − 边境缓冲区内的小幅靠近惩罚（最多 3 分）
```

硬性错误使候选沉底；可行候选优先展示信道余量最大的频率。

---

## 2. 虚构数据场景（自带的四个演示）

`data/fictional-network.json` 构造了一个能同时触发全部规则的网络：

- **S-LZ-01 岚洲市中心站**：4 个双工台（VHF 150/155 段、UHF 410/420 段）
  + 3 个 156 MHz 单工对讲机，其中 `156.100 / 156.300 / 156.500` 构成
  `2×156.300−156.100 = 156.500` 的既有互调落点（LJ-WK-2023-0103 值守接收）；
  另有 `2×156.300−156.500 = 156.100` 落到 VHF 乙台收信频率 156.100 的跨频段隐患。
- **场景一**：新对讲机申请 **156.400 MHz（ch32）** →
  `2×156.4−156.3=156.5` 命中值守 C、`2×156.4−156.5=156.3` 命中对讲 B，
  2 条 IM3 阻断，校核不通过。
- **场景四**：同站搜索 156 MHz 单工段 → 最优 **ch79 = 156.9875 MHz**；
  ch0 因 `2×156.0−156.5=155.5` 落入 VHF 甲台收信 155.5 被拦；
  ch72 因既有产物 `2×156.5−156.1=156.9` 落到候选接收被拦。
- **S-LZ-02 岚洲西站**（距市中心 13.26 km）：已有 UHF 410.100 台和
  156.1125 对讲（与市中心 156.100 仅差 1 信道）。
- **场景三**：西站申请 **411.000/421.000**，与市中心 UHF 甲台完全同频，
  模型要求保护距离 ≥ 34.9 km（实测 13.26 km）→ 保护距离阻断。
- **S-WG-01 望关边境站**（距虚构北境线约数 km，在 15 km 缓冲区内）：
  已有 UHF 410.500 台和 156.050 对讲；边境协调清单含
  UHF ch128/192、SX ch16/ch70，以及 VHF ch100 的收信腿 156.250。
- **场景二**：边境站搜索 UHF+SX → 协调频率（含跨频段的 SX ch20=156.250）、
  同站邻道保护距离、同站互调被排除；约 233 km 外与市中心同频的信道
  （如 SX ch24、UHF ch80）因保护距离满足而**允许复用**；综合最优
  **UHF ch399 = 414.9875/424.9875 MHz**。

---

## 3. 项目结构

```
.
├── build.sbt                     # sbt 构建（Scala 2.13.16，零依赖）
├── project/build.properties      # sbt 1.10.11
├── scripts/verify.sh             # 一键编译 + 46 项断言 + Demo 冒烟
├── data/
│   └── fictional-network.json   # 全部虚构的频段/台站/指配/边境协调/规则参数
├── README.md
└── src/
    ├── main/scala/freqassign/
    │   ├── model.scala           # 领域模型：Freq/Band/Site/Assignment/Violation/Report
    │   ├── Json.scala            # 极简 JSON 解析器 + 序列化器
    │   ├── DataLoader.scala      # JSON → Network 解码（文件 / classpath / FREQ_DATA_FILE）
    │   ├── Protection.scala      # 功率+天线高度保护距离模型
    │   ├── Intermod.scala        # IM3 产物枚举与接收频率落点匹配
    │   ├── Engine.scala          # 六条规则 + 全信道搜索 + 打分排序
    │   ├── Api.scala             # HTTP 路由、JSON 映射、请求解析
    │   ├── WebPage.scala         # 根路径内置演示控制台（单文件 HTML/JS）
    │   └── App.scala             # DemoApp（CLI 四场景）与 ServerApp（HTTP 入口）
    └── test/scala/freqassign/
        └── Checks.scala          # 46 项断言自测（main 退出码即结果）
```

---

## 4. 构建与运行

需要 JDK 17 或 21（JDK 27 亦可直接用 `scalac`；sbt 建议用 17/21）。

### 方式 A：一键脚本（自动探测 scalac / sbt）

```bash
scripts/verify.sh
```

脚本会编译 `src/main` 与 `src/test`，运行 `freqassign.Checks`（46 项断言），
再运行 `freqassign.DemoApp` 打印四个场景的完整校核报告。

### 方式 B：sbt

```bash
sbt compile
sbt run                          # 运行 CLI 演示（DemoApp）
sbt 'Test/runMain freqassign.Checks'   # 运行断言套件
# 启动 HTTP 服务（默认 8080，可用 PORT 或参数改端口）
sbt 'runMain freqassign.ServerApp 18080'
```

### 方式 C：裸 Scala 编译器（无需 sbt / 网络依赖）

下载 Scala 2.13 发行包后：

```bash
SCALA=/path/to/scala-2.13.16
mkdir -p /tmp/freq-out
$SCALA/bin/scalac -d /tmp/freq-out $(find src/main/scala -name '*.scala')
CP="/tmp/freq-out:data:$SCALA/lib/scala-library.jar"

java -Dfile.encoding=UTF-8 -cp "$CP" freqassign.DemoApp          # CLI 演示
java -Dfile.encoding=UTF-8 -cp "$CP" freqassign.ServerApp 18080 # HTTP 服务
```

数据文件查找顺序：环境变量 `FREQ_DATA_FILE` → `./data/fictional-network.json`
→ classpath 资源 `/fictional-network.json`（sbt 已把 `data/` 加入资源目录）。

---

## 5. HTTP API

启动后打开 <http://localhost:18080/> 可见内置演示控制台（四个一键示例）。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/health` | 健康检查与数据规模 |
| GET | `/api/network` | 完整虚构网络数据（频段/站址/指配/边境协调/规则参数） |
| POST | `/api/check` | 单频率校核；body 含 `txHz`，可选 `rxHz` 显式指定接收频率 |
| POST | `/api/assign` | 按申请遍历信道搜索推荐；body 可含 `limit`（每频段返回条数，1–200） |

### 校核示例：同址互调（应返回 `feasible:false` 与 2 条 intermodulation ERROR）

```bash
curl -s -X POST http://localhost:18080/api/check \
  -H 'Content-Type: application/json' \
  -d '{
    "applicant": "岚洲安保总队",
    "deviceKind": "walkie-talkie",
    "site": { "id": "S-LZ-01" },
    "bandIds": ["SX-156-SIMPLEX"],
    "channelWidthHz": 12500,
    "rf": { "powerW": 25, "antennaHeightM": 40, "antennaGainDbi": 2 },
    "txHz": 156400000
  }'
```

指定错误双工间隔（触发 `duplex-spacing`）：

```json
{ "site": { "id": "S-LZ-01" }, "bandIds": ["UHF-410-DUP"],
  "rf": { "powerW": 50, "antennaHeightM": 45, "antennaGainDbi": 3 },
  "txHz": 410000000, "rxHz": 420500000 }
```

### 搜索示例：边境站指配（返回各频段可行信道数、最优推荐与逐信道违规明细）

```bash
curl -s -X POST http://localhost:18080/api/assign \
  -H 'Content-Type: application/json' \
  -d '{
    "applicant": "望关镇应急通信分队",
    "deviceKind": "base-station",
    "site": { "id": "S-WG-01" },
    "bandIds": ["UHF-410-DUP", "SX-156-SIMPLEX"],
    "channelWidthHz": 12500,
    "rf": { "powerW": 50, "antennaHeightM": 50, "antennaGainDbi": 4 },
    "limit": 10
  }'
```

站址也支持内联新坐标（`site` 中给 `id`（若与已登记站同名则以库中坐标为准）、
`name`、`lat`、`lon`），用于校核任意新站址。

响应中每条 `violation` 含 `rule`、`severity`（ERROR/WARNING/INFO）、
中文 `message`、`candidateRelated` 与结构化 `detail`（频率、距离、要求距离、
许可号、协调参考等），便于前端渲染或接入审批流。

---

## 6. 测试

`src/test/scala/freqassign/Checks.scala` 是零框架断言套件（46 项），覆盖：

- 虚构数据加载与字段解码；
- Haversine / 点到折线距离（含望关站位于缓冲区、市中心远离边境）；
- 保护距离单调性与信道分档；
- 四个业务场景的关键阻断/放行结论（互调两条命中、跨频段 IM、双工间隔、
  13 km 同频保护距离、边境五条协调命中、233 km 复用放行、最优信道）；
- JSON 转义往返（含 `\uXXXX`、引号、换行）。

`scripts/verify.sh` 会自动执行；也可 `sbt 'Test/runMain freqassign.Checks'`。

---

## 7. 模型局限与后续可扩展方向

- 保护距离是透明经验公式，未做地形遮挡/地貌传播计算；生产环境可替换为
  Hata/ITU-R P.1546 或基于 DEM 的链路预算，`Protection` 对象已隔离该逻辑。
- 互调目前覆盖**两发射源三阶产物** `2f₁−f₂ / 2f₂−f₁` 与簇内接收频率的
  精确/容差匹配；可扩展三信号 IM3（`f₁+f₂−f₃`）、五阶产物、
  互调幅度/门限（按发射功率与接收机灵敏度加权）。
- 边境线为折线 + 固定缓冲区；可升级为多边形边境区与双边协调频率表
  （含协调状态、有效期、方向）。
- 当前为内存数据 + JSON 文件；接入真实审批系统时可把 `DataLoader` 换成
  数据库/接口仓储，规则引擎与 API 无需改动。
- 服务为单进程 JDK HttpServer，未加认证/限流；生产部署可前置网关并加
  鉴权、审计日志与持久化申请单。
