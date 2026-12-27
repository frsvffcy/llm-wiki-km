# 歷史問題評估集（local-only 手動量測）

> 狀態：`CURRENT`。本文件說明如何用真實歷史問題量測檢索與引用品質；量測 harness 的可執行權威來源是 `src/test/java/org/km/llmwiki/eval/historical/` 的程式與測試，治理邊界以 [`AGENTS.md`](../../AGENTS.md) 為準。

## 1. 定位：與 synthetic corpus 互補

既有 synthetic corpus（graph golden／holdout、rerank、query transformation 等）是受控形狀與 CI gate；歷史問題評估集提供**真實措辭與 miss 發現**，量的是「我以前真的問過的問題，現在還答得對嗎」。兩者互補，不互相取代。

真實問題與預期引用指向私人 vault，因此：

- 真實 fixture 與 label **永遠 local-only、不入庫、不進 CI**，只能放在 repo 根目錄的 `historical-eval-local/`（已由 `.gitignore` 保護）。
- 入庫的只有虛構內容的 synthetic 範例（`src/test/resources/historical-eval/example-fixture.json`），用來證明量測可重現執行。
- 量測報告若含真實題目或引用身分，同樣只留本機，不貼進公開 Issue／PR；對外只回報聚合數字。

## 2. 策展題集（人工，20–30 題）

- 來源是自己真的問過、或預期會再問的問題，人工挑選，不做自動擷取（Ask 不保存歷史，也不得為此新增被動 telemetry）。
- 建議組成：可回答題約 15–22 題（含需要跨頁對照、需要來源片段的題目），預期證據不足的負例約 5–8 題（知識庫外主題、尚未 ingestion 的主題）；不可答題至少佔四分之一到三分之一，否則正確拒答率分母太小、單題波動過大。不可答題來源混合「庫外主題」與「庫內相近但無答案」（後者更能測證據不支撐核心的閘門）；知識缺口清單（#749）的聚合次數可輔助挑不可答題。
- 每題標 required citation：回答成立**必須**引用到的身分（`WIKI:<knowledgeId>` 或 `SOURCE_CHUNK:<id>`），只標必要的，不標「有幫助但非必要」的，避免 recall 被稀釋。
- Wiki label 同時 pin 策展當下的 revision（`pinnedRevision`），供 label 腐爛偵測（見第 5 節）。

fixture 格式（`historical-eval-v1`，解析 fail-closed：未知欄位、重複 id、身分格式錯誤、負例帶 required citation、可回答題缺 label 都會被拒絕）：

```json
{
  "version": "historical-eval-v1",
  "cases": [
    {
      "id": "q01",
      "question": "……（真實問題原文，只留本機）",
      "expectedInsufficient": false,
      "requiredCitations": [
        { "identity": "WIKI:<knowledgeId>", "pinnedRevision": 3 },
        { "identity": "SOURCE_CHUNK:<id>", "pinnedRevision": null }
      ]
    },
    {
      "id": "q02",
      "question": "……（預期證據不足的負例）",
      "expectedInsufficient": true,
      "requiredCitations": []
    }
  ]
}
```

## 3. 量測執行與指標

harness（`HistoricalEvalScorer`）以 identity-level 評分，沿用既有 benchmark 的 recall@k／MRR 定義，不看 raw score；管線結果經 `Outcome.fromBundle`（檢索）或 `Outcome.fromAsk`（Ask，含實際引用）投影進來。報告 deterministic：同 fixture、同 outcome 產出逐字相同的 JSON 與 Markdown，不含時間戳與本機路徑。

自動指標：

| 指標 | 定義 | 母體 |
| --- | --- | --- |
| 檢索 recall@k | required 身分出現在最終證據前 k 名的比例 | 可回答題平均 |
| MRR | 第一個 required 身分的 reciprocal rank | 可回答題平均 |
| required-citation recall | required 身分被回答實際引用的比例 | 可回答題平均 |
| insufficient 判定正確率 | 管線 insufficient 判定與預期一致的比例 | 全部題 |
| 可答題嘗試率（成對） | 可答題中給出帶引用回答的題數／可答題數 | 可答題 |
| 不可答題正確拒答率 CAR（成對） | 不可答題中正確回 `INSUFFICIENT_EVIDENCE` 的題數／不可答題數 | 不可答題 |
| out-of-corpus 比例 | 預期 insufficient 題數／全部題數 | 全部題 |
| 管線判定 insufficient 比例 | 管線判 insufficient 的題數／全部題數 | 全部題 |

synthetic 範例（6 題虛構內容，刻意含 miss 與誤判）的量測數字：recall@8 = 0.6250、MRR = 0.6250、required-citation recall = 0.3750、insufficient 判定正確率 = 0.6667、out-of-corpus 比例 = 0.3333、可答題嘗試率 = 0.7500（3／4）、不可答題正確拒答率 CAR = 0.5000（1／2）。這些數字只證明 harness 可重現，**不代表真實 vault 表現**；真實數字須待人工策展後在本機量測。

**拒答指標必須成對報告（#788）**：嘗試率與 CAR 互相牽制——拒答門檻調嚴，CAR 上升、嘗試率下降；調鬆則相反。只報 CAR 可被「什麼都拒」刷滿，只報嘗試率可被「什麼都答」刷滿（後者即無來源幻覺來源）；insufficient 判定正確率是兩者的加權混合，會被題集組成掩蓋。任何拒答相關改動（資格判定、prompt 契約、檢索增強）的驗收，必須同時給出兩數、分子分母與題集組成（可答／不可答題數、out-of-corpus 比例），且與改動前同題集對照；分母為零時報告顯示未量測，不造假數字。嘗試率分子是「帶引用回答」，須以 Ask 管線 outcome 量測（檢索-only 投影無引用，不適用）。目標值在真實題集首測後依基線定相對門檻，不引用文獻百分比為目標。

本機執行範例驗證：

```bash
mvn test -Dtest=HistoricalEvalHarnessTest
```

真實量測時，在本機以同一 harness 對自己的 workspace 跑 fixture（runner 對每題呼叫檢索或 Ask 管線並投影 outcome），報告存回 `historical-eval-local/`，只把聚合數字帶出本機。

### 檢索增強壓低拒答率的守則（#788）

檢索越「努力」，不可答題越容易被湊出看似相關的證據，CAR 隨之下降，且常被 recall 上升掩蓋：

- **iterative RAG（多輪檢索／自我修正迴圈）**：迭代上限與停止條件必須包含「證據仍不足 → 拒答」出口，且與首輪拒答同等地位，不因已迭代而降低證據門檻；每輪證據仍須通過同一資格判定，不因累積量大放寬相關性；導入前後同題集成對量測，CAR 下降即視為退步，即使 recall 上升。
- **query rewriting ＋ reranking**：資格判定不得只依 rerank 分數，須保留與原始問題的對應檢查（證據支撐的是原問題核心，不是改寫後問題）；改寫前後證據集差異應可檢視（diagnostics 已有 transformation／rerank outcome，拒答檢視時一併呈現）；任何改寫／rerank 參數調整，驗收含成對指標，不只看 recall@k／MRR。
- **通用**：CAR 變動必須歸因（題集組成、檢索增強、或閘門門檻），不接受「整體變好」的籠統結論；不以「使用者可以自己判斷」為由放寬拒答——明確拒答本身就是功能。

## 4. 答案品質人工 rubric

自動指標只量「找得到、引得到」，不量「答得對」。答案品質由人逐題評分，每題三個面向各 0／1／2 分：

| 面向 | 0 | 1 | 2 |
| --- | --- | --- | --- |
| 結論正確性 | 結論錯誤或與來源矛盾 | 部分正確、遺漏關鍵條件 | 結論正確且條件完整 |
| 引用支持度 | 引用不支持結論 | 部分結論有引用支持 | 每個結論都有對應引用 |
| 不足誠實度 | 證據不足卻補造 | 含糊帶過不足之處 | 明說不足、指出缺什麼 |

LLM judge 目前**不使用**：它有 egress 與非決定性，且與現行「semantic judge 不作正確性權威」紀律牴觸；若未來要引入，須先另行立約（評分契約、egress 揭露、可重現性要求）並經人類核准。

## 5. label 腐爛修訂流程

頁面修訂後 revision 前進，舊 label 可能不再成立（結論被改寫、引用身分消失）。harness 會把 `pinnedRevision` 與目前 revision 不一致的 label 列在報告的「label 腐爛檢查」段。修訂流程：

1. 逐項人工確認：新版頁面是否仍支持原題結論。
2. 仍支持 → 更新 `pinnedRevision` 為目前 revision；不支持或身分消失 → 改標新的 required citation，或把該題改為 insufficient 負例／移除，並在 fixture 旁的本機筆記記下理由與日期。
3. 修訂後重跑量測，確認 stale 清單清空，再解讀 recall 變化——label 腐爛造成的 recall 下降不是檢索 regression，不得誤報。

## 6. 常態化與 out-of-corpus 結論

- **常態化結論：做，但維持手動 tier。** 建議節奏是每月一次，或在檢索／rerank／chunking 有重大變更前後各跑一次，與 synthetic CI gate 互補；不進 CI、不排程、不自動擷取新題。策展與 label 維護成本在人，這是刻意的——題集代表「我真正關心的問題」，自動化只會稀釋它。
- **out-of-corpus 比例量測方法**：以策展題集中預期 insufficient 的比例為分子、全部題數為分母（harness 自動計算），並對照管線判定 insufficient 比例、判定正確率與成對指標（嘗試率＋CAR），區分「真的庫外」與「庫內但檢索 miss」。
- **目前限制**：無來源拒答定義、固定文案與成對指標已於 #788 落地；真實比例與成對指標尚無數字——本環境沒有私人 vault 與歷史提問，範例數字是虛構組成。待人工策展 20–30 題並在本機首跑後，才能給出真實 out-of-corpus 比例、嘗試率與 CAR 基線。
