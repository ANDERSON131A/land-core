# 應用契約 v1 草案

下列名稱是語意契約。JSON 僅作跨語言測試交換，核心接受型別化物件。外殼必須從已驗證身份建立 ActorContext。範例中的 context 代表此受信任資料，不接受玩家自行宣稱為他人。

## 呼叫約定

- 命令攜帶 schemaVersion、requestId、spaceId、操作類型、目標版本、payload。執行時間及排序序號由權威端提供。拒絕不支援的 schema 版本與額外權限欄位。
- 回傳 resultCode、requestId、revision、資料或具體 reason，必要時提供可重試標誌。公開介面不暴露平台例外。查詢回傳一致快照版本及受限欄位。
- Preview 只讀，輸出規則版、地權版、範圍、費用、資格及有效期。確認必須帶回先前的 intent 與 quote 摘要。摘要代表正規化輸入、報價、讀取版本、身份與有效期限，由權威端簽發並驗證，或以可信記憶體快取保存。確認時仍須重算。
- 完整樣本見 [expand.json](../examples/contracts/expand.json)。該例固定 token 為測試代號，正式環境不可把使用者送回的價格當權威。

## 操作清單

| 階段 | 操作 | 主要輸入 | 輸出／事件 |
|---|---|---|---|
| P1 | PreviewTerritory | create 或 expand、中心或 territoryId、radius | Quote，無事件 |
| P2 | ConfirmTerritory | intent、quoteId、expectedRevision | TerritoryCreated 或 TerritoryExpanded、PurchaseBooked、ConflictDetected |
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

## 錯誤處理

| 代碼 | 外殼行為 |
|---|---|
| INVALID_INPUT、OVERFLOW、OUT_OF_BOUNDS | 修正輸入，不能靜默縮地 |
| NOT_AUTHORIZED、OWNER_CHANGED | 取消操作，重新讀取權限 |
| QUOTE_EXPIRED、STALE_REVISION、POLICY_CHANGED | 重新預覽，請玩家重新確認 |
| CONFLICT_BLOCKED、NO_FREE_CELLS、SELF_OVERLAP | 顯示衝突圖層與原因 |
| INSUFFICIENT_FUNDS、HOLD_TOO_LARGE | 顯示所需額度，只向本人提供帳戶餘額 |
| HOLD_TOO_SHORT、DUPLICATE_CASE、COOLDOWN | 顯示可發起時間或既有案件 |
| FEATURE_DISABLED、INVALID_TRANSITION、OFFER_STALE | 停止送出，刷新目前動作 |
| BID_BELOW_FLOOR、AUCTION_CLOSED、LOT_CHANGED | 取得新排名或最終收據 |
| IDEMPOTENCY_CONFLICT | 同 ID 不同內容，禁止自動重送 |
| CONCURRENT_WRITE、TEMPORARY_FAILURE | 依原 requestId 有界重試，先查前次結果 |
| PAYMENT_UNKNOWN | 凍結受影響的付款，對帳，禁止換新 ID 再扣 |

## 事件封套

eventId、schemaVersion、spaceId、sequence、aggregateId、aggregateVersion、occurredAt、causationId、correlationId、policyVersion、type、payload。sequence 在單一世界單調遞增。訂閱者依 eventId 去重。公共地圖不發布其他玩家的餘額、活動來源或隱私資料。競標是否公開即時排名由外殼按授權投影。展示模式可用合成資料完整顯示。
