# 應用契約 v1.3 草案

下列名稱是語意契約。JSON 僅作跨語言測試交換，核心接受型別化物件。外殼必須從已驗證身份建立 ActorContext。範例中的 context 代表此受信任資料，不接受玩家自行宣稱為他人。

## 呼叫約定

v1.2 新增 `PurchaseEngine.externalClaims()`，僅供可信宿主使用。預設世界無外部保護區。每次套用的是**一個世界的完整外部清單**，不是新增單筆。資料來源由宿主備份，世界的原生領地、帳戶及協商不會被替換。

1. `preview(space, source, knownActors)` 取得不可變 `before`、`after`、規則、版本與 `problems`。宿主須以已核對身分表提供 `knownActors`，不能從待匯入欄位推算。單筆 `Claim` 保留來源 ID、整數閉區間矩形、擁有者與明確授權例外。不能表達的來源權限應暫停匯入、人工審核。
2. 對照前後清單後以 `apply(requestId, preview)` 套用。未知身分、重複來源、與現有地權或其他輸入重疊、保留區、越界或面積溢位拒絕整批。版本或政策變化須重做預覽。管理請求依世界、管理請求 ID 去重；同一版本且同一清單重送回原收據。`ExternalProtectionReplaced` 表示應重讀 `current(space)`；事件格式仍為 v1。
3. 外部範圍阻擋購地及擴張，不能當作競標來源或轉讓。`Can`、`CanBatch` 支援 `BUILD`、`REPAIR`、`DESTROY`、`OPEN_CONTAINER`，只有外部原主或具該動作例外者允許；管理、移轉與未知動作拒絕。`listInBounds` 仍專指原生領地。
4. 回滾用原 `before` 重新預覽，檢查期間的其他變更，再用新管理請求 ID 套用。清單為空會移除整層保護。匯入既不解析遊戲檔案，也不向來源回寫。
5. `PurchaseEngine.externalInBounds(space, region)` 透過空間索引取得與查詢區相交的完整外部矩形，含端點，依來源 ID 排序。此介面供可信宿主繪圖；向玩家展示時只需傳遞保護範圍，不需傳送身分與例外清單。

v1.1 的 Java 接口調整（事件與既有 JSON 仍為 schemaVersion 1）：

- `PurchaseEngine.RevisionMode.STRICT` 是舊建構式及網頁的預設。宿主可明確選用實驗性 `RECHECK_FREE_CREATION`：只在原報價是新建、完全無衝突、可用餘額相同且世界版本前進時，允許在交易內重驗。傳入的版本仍須等於原報價版本。重新計算後除世界版本外任一欄位不同都拒絕；擴張及部分取得仍嚴格檢查。無衝突不代表免費。
- 投標、改標、撤標的 `Outcome.auction().bids()` 限於此次命令發起人的標單，撤標後為空。舊收據重送也套用此範圍。過去從收據讀取全場排名的宿主應改呼叫 `AuctionEngine.standing`；即時全場標單由可信宿主透過 `auction` 讀取。
- `PurchaseEngine.readEvents(space, afterSequence, limit)` 從不含游標的下一筆開始。首次用 0，成功處理整頁後保存 `nextSequence`。`hasMore` 表示同一快照還有資料。歷史缺口或游標超前回空頁與 `snapshotRequired=true`，此時重新取得權威快照與末序號，不能跳過缺口。游標按世界保存；負游標與非正上限為非法引數。

- 命令攜帶 schemaVersion、requestId、spaceId、操作類型、目標版本、payload。執行時間及排序序號由權威端提供。拒絕不支援的 schema 版本與額外權限欄位。
- 回傳 resultCode、requestId、revision、資料或具體 reason，必要時提供可重試標誌。公開介面不暴露平台例外。查詢回傳一致快照版本及受限欄位。
- Preview 只讀，輸出規則版、地權版、範圍、費用、資格及有效期。確認必須帶回先前的 intent 與 quote 摘要。摘要代表正規化輸入、報價、讀取版本、身份與有效期限，由權威端簽發並驗證，或以可信記憶體快取保存。確認時仍須重算。
- 完整樣本見 [expand.json](../examples/contracts/expand.json)。該例固定 token 為測試代號，正式環境不可把使用者送回的價格當權威。

## 操作清單

| 階段 | 操作 | 主要輸入 | 輸出／事件 |
|---|---|---|---|
| P1 | PreviewTerritory | create 或 expand、中心或 territoryId、radius | Quote，無事件 |
| P2 | ConfirmTerritory | intent、quoteId、expectedRevision | TerritoryCreated 或 TerritoryExpanded、PurchaseBooked、ConflictDetected、TerritoryMerged（完全包住自有領地時） |
| P2 | GetTerritory / ListInBounds | id 或 box、cursor、limit | 目標、實際持有、衝突、授權及下一頁 |
| P2 | Can / CanBatch | actor、動作、位置集合、minimumRevision | ALLOW、DENY 或 UNCLAIMED，含原因及來源版本 |
| P2 | GrantPermission / RevokePermission | grantId、對象、範圍、動作、期限 | GrantIssued / GrantRevoked |
| P3 | StartNegotiation | sourceId、targetId、conflictId、授權條款 | NegotiationOpened |
| P3 | ListInbox / ListOutbox | 參與方、狀態、cursor | 案件摘要、期限、可用操作 |
| P3 | Accept / Reject / Withdraw | caseId、expectedVersion、offerVersion | NegotiationAccepted / Rejected / Withdrawn |
| P3 | RecordActivity / ProcessDue | 可信來源、活動序號或時間上限 | ActivityRecorded、NoticeEnded、CaretakerStarted 等 |
| P4 | CounterOffer | caseId、報價版本、單價 | OfferReplaced，舊報價失效 |
| P4 | OpenAuction / SettleAuction | 受信任排程、caseId 或 lotId | AuctionOpened / AuctionSettled |
| P4 | PlaceBid / UpdateBid / WithdrawBid | lotId、預期標單版本、單價、格數 | BidPlaced / BidReplaced / BidWithdrawn |
| P4 | GetStanding / GetReceipt | lotId、版本 | 暫定排名或不可變最終收據 |
| P5 | ReadEvents | spaceId、afterSequence、limit | 依序事件，過期游標要求新快照 |

確認擴張只建立衝突記錄。自動發起由應用層使用明確授權的後續命令完成，未達門檻顯示等待原因，不能自動補送未經同意的新價格。舊版 GUI 如要一鍵「確認並協商」，需在確認前顯示購地費及各筆預留，明定合併交易或分步結果。

自有重疊（v1.3）：預覽與確認允許覆蓋自己其他領地。這些格子不計費、不計入完整購買力門檻，也不會凍結；Quote 以 ownOverlap 回報格數與範圍。確認的方形完全包住同主其他領地（含同心與相同）時自動吸收合併並發出 TerritoryMerged，保留最早的 heldSince 與 createdAt——合併不是易主。依 D05 暫定規則，被併領地仍有非終態案件或有效第三方授權時跳過合併，兩塊並存，購買本身照常完成。SELF_OVERLAP 僅保留為相容代碼，引擎不再回傳。

## 錯誤處理

| 代碼 | 外殼行為 |
|---|---|
| INVALID_INPUT、OVERFLOW、OUT_OF_BOUNDS | 修正輸入，不能靜默縮地 |
| NOT_AUTHORIZED、OWNER_CHANGED | 取消操作，重新讀取權限 |
| QUOTE_EXPIRED、STALE_REVISION、POLICY_CHANGED | 重新預覽，請玩家重新確認 |
| CONFLICT_BLOCKED、NO_FREE_CELLS | 顯示衝突圖層與原因。自有重疊不計費，引擎不再回傳 SELF_OVERLAP（代碼保留供相容） |
| INSUFFICIENT_FUNDS、HOLD_TOO_LARGE | 顯示所需額度，只向本人提供帳戶餘額 |
| HOLD_TOO_SHORT、DUPLICATE_CASE、COOLDOWN | 顯示可發起時間或既有案件 |
| FEATURE_DISABLED、INVALID_TRANSITION、OFFER_STALE | 停止送出，刷新目前動作 |
| BID_BELOW_FLOOR、AUCTION_CLOSED、LOT_CHANGED | 取得新排名或最終收據 |
| IDEMPOTENCY_CONFLICT | 同 ID 不同內容，禁止自動重送 |
| CONCURRENT_WRITE、TEMPORARY_FAILURE | 依原 requestId 有界重試，先查前次結果 |
| PAYMENT_UNKNOWN | 凍結受影響的付款，對帳，禁止換新 ID 再扣 |

## 事件封套

eventId、schemaVersion、spaceId、sequence、aggregateId、aggregateVersion、occurredAt、causationId、correlationId、policyVersion、type、payload。sequence 在單一世界單調遞增。訂閱者依 eventId 去重。公共地圖不發布其他玩家的餘額、活動來源或隱私資料。競標是否公開即時排名由外殼按授權投影。展示模式可用合成資料完整顯示。
