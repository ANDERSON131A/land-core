# 政策設定契約 v1

外殼把 [default.yml](../examples/policies/default.yml) 或 [showcase.yml](../examples/policies/showcase.yml) 解析為不可變 PolicySnapshot。引擎只接受已驗證的型別。兩個檔案是完整設定，展示檔僅供可控沙盒。首版不承諾直接相容舊展示板的扁平 YAML。

| 鍵 | 限制與語意 |
|---|---|
| schema_version、policy_version | schema 現為 1。版本識別需唯一，內容有變需換版 |
| territory.shape、min_radius、max_radius | 首版只接受 SQUARE。整數 1 ≤ min ≤ max，另驗證邊長、面積與資源上限 |
| partial_expansion | true 只購買無爭議部分。false 遇重疊整筆拒絕 |
| price_per_cell、require_full_purchasing_power | 單價非負整數。基準需完整購買力，若部署者關閉，只檢查實際購地及預留額，不可透支 |
| quote_ttl_seconds | 正整數。到期瞬間不可再確認 |
| negotiation.enabled | 關閉時禁止新案。允許部分擴張時仍只買無爭議區，其他區保護 |
| min_hold_days、early_mode | 非負整數天，STRICT 或 EARLY_VETO |
| notice_days、cooldown_hours | 非負整數，0 表示不等待。冷卻從終止時刻算起，不限制回覆既有案 |
| mutual_grants | 是否接受有雙向明細的授權。關閉仍可提出單向申請 |
| inactivity.allow_caretaker、caretaker_days | 有限代管，門檻為正整數天。與同一範圍進行中的競標互斥 |
| bargaining.enabled、max_rounds、offer_ttl_days | 還價次數上限和報價總等待天數為正整數，首次出價不計還價次數。還價不延長最初期限 |
| auction.enabled | 同時啟用競標與長期離線未回覆的自動授權。為 false 時不得由排程自行同意 |
| offline_days、window_hours、floor_price | 正整數，分別為連續離線門檻、最低收標時數及每格底價 |
| allocation、tie_breaker、pricing、right | v1 僅接受範例列出的策略值。未實作策略拒絕載入，不退回其他策略 |

## 載入及變更

- 拒絕未知鍵、缺少必要鍵、重複鍵、負值、非法列舉、隱式字串轉布林及數學溢位。拒絕 negotiation 關閉但啟用議價或競標的矛盾組合。公告期不能長於啟用中議價的總等待期。
- 啟用競標需可驗證離線活動及可用帳務。啟用議價需有預留與退款能力。設定無效時回報鍵路徑、原因，保留上一版。
- 已確認的案件沿用當時規則，預覽在政策變更後失效。緊急停用需明確的停止新案、暫停自動結算及退款處理，不能靠重新計價修改舊合約。
- 舊版扁平鍵 min_hold_days、notice_days、offline_auction、auction_hours 對應 negotiation.min_hold_days、negotiation.notice_days、auction.enabled、auction.window_hours。舊 early_mode 的 veto 對應 EARLY_VETO。opening_price、ask_price、rival_count、seconds_per_day 是模擬輸入。任何遷移先預覽差異。

可配置的是遊戲政策，無權停用身份檢查、地權互斥、帳務守恆、冪等或溢位防護。
