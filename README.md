# LandCore

供遊戲共用的二維領地引擎。玩家用中心和半徑選地，先看圖、再確認。有衝突時，沒有爭議的部分可以先取得，重疊處保留原主權利並進入協商。部署者可選擇是否開放議價、離線代管或競標。

**狀態**　`plan` 是開發前的規格基線，包含設計、範例、網頁原型及規劃資料檢查工具。尚無核心程式、JAR、API 服務或效能測試成果。網頁原型的試跑紀錄不能當作本引擎的驗收結果。

## 直接試玩

解壓或 clone 後，在瀏覽器開啟 [基礎互動版](prototypes/web/Ancraft-Land-Sim.html)、[議價競標版](prototypes/web/Ancraft-Land-Market.html) 或 [電視自動播放版](prototypes/web/Ancraft-Land-TV.html)。三個版本都能離線使用。詳見 [網頁原型操作與驗收對照](prototypes/web/README.md)。

## 交接入口

1. 先讀 [AGENTS.md](AGENTS.md) 及 [PLAN.md](PLAN.md)。第一個可交付功能是從預覽走到確認、正確扣款及查詢有效地權。
2. 讀 [需求與範圍](docs/requirements.md)、[架構](docs/architecture.md) 和 [決策紀錄](docs/decisions/README.md)，辨認已確認需求與暫定選項。
3. 在 repo 根目錄執行下列指令。需要 Git 與 Python 3.10+，檢查工具只用標準函式庫。

```sh
git status -sb
python3 tools/check_plan.py
git switch -c feat/core-foundation plan
```

若已在實作分支請沿用該分支。Windows 可使用 `py -3 tools/check_plan.py`。只有 `plan` 基線的交付包沒有預設遠端。

## 同一份判定，兩種部署

```mermaid
flowchart TD
  GUI["遊戲 GUI 與指令"] --> E["嵌入式外殼"]
  BOARD["網頁展示板"] --> S["獨立服務外殼"]
  E --> F["LandCore 公開介面"]
  S --> F
  TEST["虛擬時鐘與模擬玩家"] --> F
  F --> U["應用流程與交易"]
  U --> D["幾何、地權、協商與分配規則"]
  U --> P["儲存、時間、帳務及事件介面"]
```

圖表示重用同一份程式庫。部署時一個世界只有一個寫入權威。嵌入式外殼與遠端服務不能各自修改同一世界的獨立副本。

## 導覽

| 要回答的問題 | 規格 | 可執行檢查的資料 |
|---|---|---|
| 同一格到底誰擁有、誰能蓋？ | [幾何與權限](docs/territory.md) | [面積案例](examples/scenarios/geometry.json) |
| 按下確認後要驗證什麼？ | [呼叫契約](docs/contracts.md) | [預覽至確認](examples/contracts/expand.json) |
| 離線、否決或還價之後怎麼走？ | [協商生命週期](docs/negotiation.md) | [時間邊界](examples/scenarios/timeline.json) |
| 怎麼分地、收款及退款？ | [競標與帳務](docs/auction.md) | [四人競標](examples/scenarios/auction.json) |
| 重送、競爭與當機怎麼處理？ | [一致性與復原](docs/consistency.md) | [驗證計畫](docs/testing.md) |
| 部署者有哪些選項？ | [設定契約](docs/policy.md) | [基準](examples/policies/default.yml) · [展示](examples/policies/showcase.yml) |
| 展示板與插件怎麼接？ | [外殼交接](docs/adapters.md) | [需求追蹤](docs/requirements.md) |

需要把多個功能串起來時，依 [第一條端到端重播腳本](docs/replay.md) 跑完八天虛擬時間，比對每一次入帳與權限。

## 一個能抓到實作錯誤的例子

半徑 5 擴到 12，新增 504 格。其中 51 格已有主人。每格 2 枚時，完整購買力門檻為 1,008 枚，實際購地只付 906 枚。擴張後擁有 574 格。即使另獲 22 格建造權，持有面積仍為 574 格。若查詢把它寫成 596，表示混淆了所有權與授權。

## 交付界線

網頁原型僅供行為對照，不參與核心建置。本 repo 不帶平台 SDK、玩家資料、伺服器憑證或外部插件。專案名稱、Java 工具鏈與對外授權尚待確認，不預先指定開源授權。
