# land-sqlite

SQLite JDBC 限於此模組。`SqliteStore` 同時提供 `PurchaseStore` 與 `IdSource`，必須把同一個實例傳給引擎，讓交易中的 ID 與狀態一起提交或回滾。

```java
try (var store = new SqliteStore(Path.of("land.db"))) {
    var engine = new PurchaseEngine(store, clock, store, Rules.defaults());
    // clock 由宿主提供。只在首次建立世界時 seed，重啟後直接查詢。
    var territories = engine.territories(new SpaceId("valley"));
    store.backup(Path.of("land-backup.db")); // 目標必須不存在
}
```

### 恢復與通知

- 關閉服務後用備份檔另開 `SqliteStore`。首次查詢由地權重建索引。補跑到期工作前先提交可信活動；停機時間不算離線證據。已成交的確認使用原請求、原報價 ID 及原版本重送；尚未確認的預覽需重做。
- `store.deliver(space, subscriber, limit, sink)` 僅供可信宿主使用，每個世界的每個訂閱者使用單一工作者。處理完一頁後確認一次，回呼拋錯時只確認已成功的連續前綴；程序突然中斷可能重送整頁。失敗時用相同訂閱者名稱續傳。消費端按事件 ID 去重；備份還原也可能重送已交付事件。
- 快照編碼 v2 新增 `World.external()`，可直接讀取 v1，下一次世界狀態更新時寫成 v2。降版需還原升級前備份；資料庫 schema 仍為 3。
- `PRAGMA user_version` 由 0 建表，1 → 2 新增投遞進度，2 → 3 新增付款複核紀錄，未知版本拒絕開啟。快照編碼版本獨立；修改 record 欄位順序、型別或列舉名稱時須保留舊版解碼器並做遷移。
- 本版以世界為單位重寫完整快照，適合本機驗證。尚未量測大世界吞吐量，不提供分散式寫入或外部支付。網頁沙盒仍為記憶體模式。

執行 `.\gradlew.bat :land-sqlite:test`，檢查重啟、退款與結算後狀態、跨連線查詢、備份、遷移及通知重試。

### 對帳與未知付款

`Reconciliation.audit(store.read(space), openingBalances)` 用獨立保存的開帳餘額重算購地及市場分錄。檢查 `balanced()`、`discrepancies()`、`booked()` 與 `treasury()`；即使總額不變，也會列出兩位玩家一多一少的差額。不可用當前餘額回填開帳值。

`PaymentReview` 是受信任宿主的獨立複核入口，網頁及既有內建帳本不發送外部扣款：

1. 在任何外部呼叫**之前**執行 `store.beginPayment(key, reference, amount)`。`key` 是世界、付款人及固定業務單號，重送不得另建業務單。只有 `firstAttempt()` 為真才能提交一次。相同業務單即使換交易參考仍回原紀錄。
2. 未取得可靠結果時維持 `PAYMENT_UNKNOWN`，停止該付款及相關授權。重啟後以 `pendingPayments(space)` 取回原交易參考查單。從舊備份恢復時須先和外部交易清單核對備份後的缺口。
3. 確認結果後由宿主呼叫 `resolvePayment(key, reference, status, reviewer, evidence)`，填 `PAID` 或 `NOT_CHARGED`、複核人及證據編號。相同結論可重送，衝突的結論拒絕覆蓋。這只記錄複核結果，不自動更改餘額、授權或地權。
