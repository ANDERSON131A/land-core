# LandCore 0.1 預覽程式庫

解壓後把 `lib/` 的四個 JAR 一起放入 Java 21 以上的 classpath。無需伺服器、Gradle、網路或資料庫。驗證範例另需 Python 3.10 以上及 JDK：

```text
python tools/check_consumer.py
```

範例 `examples/consumer/Expand.java` 讀入由腳本展開的 `examples/contracts/expand.json`，在只開放 `java.base` 的 JVM 驗證購地、權限、重送、餘額與事件。引擎使用 `MemoryStore`，程序結束即失去狀態。範例的 `MutableClock` 僅供測試，宿主應自行注入可信時鐘。

## 相容與遷移

- 四個 JAR 使用同一版本，0.x 期間升級請重新編譯宿主。`land-api` 提供 ID 與結果碼，`land-domain` 提供幾何和分配，`land-core` 提供命令與查詢，`land-memory` 提供記憶體組裝。SQLite、網頁與 testkit 不在這個套件內。
- 從原型遷移時只傳操作意圖，不採信前端算出的價格或範圍。確認時保留報價 ID、版本與請求 ID。重試須沿用原參數，報價過期後重新預覽。升級前先完成未結操作與備份；不支援跨程序沿用未確認報價。
- 事件格式為 `schemaVersion=1`，按世界與序號續讀，以 `eventId` 去重。遇到未知格式或序號缺口先停止更新投影並重新同步。事件流含私人活動與案件，宿主依收件者過濾後才能展示。
- 契約 v1.1：`readEvents` 提供分頁及缺口偵測。投標回執只含本人的標單，排名改用 `standing`。預設嚴格核對世界版本；可選的 `RECHECK_FREE_CREATION` 只適用於完全無衝突的新建申請，仍屬實驗功能。
- 契約 v1.2：可信宿主可用 `externalClaims()` 預覽及替換唯讀矩形清單，先備份上版清單。自訂儲存實作在所有交易中都要保留 `World.external()`；舊建構式只應用於建立無外部保護的世界。
- 詳細語意見 `docs/contracts.md`、`docs/consistency.md`。這是本機候選包，非正式外部發布。
