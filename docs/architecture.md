# 架構與程式庫邊界

## 依賴方向

建議先用一個 repo 與少量模組。下表是預計建置產物，現在尚未存在。

| 模組 | 允許依賴 | 責任 |
|---|---|---|
| land-domain | 標準函式庫 | 值物件、區域代數、規則、狀態轉移、分配純函式 |
| land-api | 標準函式庫 | 公開輸入、結果、事件與查詢的不可變型別 |
| land-core | domain、api | 編排命令、權限、版本檢查、交易與輸出 ports |
| land-memory | core 與所需公開型別 | 首版記憶體交易、帳本、索引及時鐘接線 |
| land-testkit | 以上模組 | 測試用虛擬時鐘、腳本玩家、案例載入、重放 |
| 後續持久化 adapter | core、驅動 | 儲存實作、schema、遷移、恢復 |

若先以 package 實現，仍要測試依賴方向。禁止 domain 反向引用外殼和靜態單例。公開值物件不暴露可變集合、資料庫 session 或執行緒模型。由組裝程式注入相依，消費者只拿到命令與查詢入口。

## 實體與識別

| 型別 | 最少資料 | 變更邊界 |
|---|---|---|
| Space | SpaceId、範圍、revision | 不同世界的同座標無關 |
| Territory | id、spaceId、ownerId、createdAt、heldSince、中心、半徑、owned、version | 易主更新 heldSince |
| Grant | id、grantor、grantee、origin、scope、actions、startsAt、expiresAt、revokedAt | 授權不增加 owned |
| Negotiation | id、來源領地、目標領地、scope、發起方、對方、狀態、期限、offerVersion | 一案一對，區域快照固定 |
| Auction | id、ownerId、scope、eligibility、closeAt、bids、receipt | 同批次只有一份最終收據 |
| Account / Hold | actor、currency、available、holdId、amount、status | 一項承諾一筆有效預留 |
| Activity | actor、線上狀態、offlineSince、sequence、可信來源 | 未知狀態不能視為離線 |
| PolicySnapshot | id、版本、正規化內容、摘要 | 未結案沿用建立時版本 |

ID 為不透明值。玩家改名不影響身份。不要把展示板中的索引號當全域 ID。外殼對應登入身份，核心根據受信任的執行上下文授權。

## 輸入及輸出介面草案

```text
LandService.preview(context, intent) -> Quote
LandService.execute(context, request) -> Result
LandService.query(context, query) -> View
Scheduler.processDue(trustedContext, through, limit) -> Cursor
Clock.now() -> Instant
IdSource.next(kind) -> Id
UnitOfWork.run(scope, operation) -> CommittedResult
Transaction -> territory, grant, case, auction, ledger, receipt, outbox
EventReader.after(spaceId, cursor, limit) -> Batch
```

一次命令只擷取一次可信時間。純規則接收明確的 now、狀態和規則版本，輸出新的狀態與事實。應用層控制交易，提交後才對外發布。領地與帳本必須能共用同一個交易，不能各自成功就對外宣告完成。外部經濟服務的限制見 [復原設計](consistency.md)。

## 運行方式

- 嵌入式由宿主建構服務並注入時鐘與儲存。排程由宿主驅動，核心不自行開背景定時器。
- 獨立服務由另一個 repo 將網路輸入轉為相同的命令與查詢，包裝認證、限流及訂閱。
- 測試使用記憶體儲存、固定 ID、指定時間與固定亂數種子。錄製的是核心輸入和結果，毋須錄製畫面才能查錯。
- 多個外殼共用同一世界時指定一個權威服務。讀取端以 revision 檢查快照是否過期，不能自行核發新地權。
