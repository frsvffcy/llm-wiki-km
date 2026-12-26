# Developer test workflow

The test suite is divided with JUnit 5 tags and Maven profiles. Tags are assigned at the
test-class boundary so a test cannot silently move tiers because its class name changed.

| Tier | Tag | Scope | Typical use |
| --- | --- | --- | --- |
| L1 Unit / Fast | `unit` | Pure Java tests with no Spring application context | Every coding iteration |
| L2 Feature / Contract | `contract` | Stable domain, API-shape, and search-behavior contracts | Feature-ready changes |
| L3 Integration | `integration` | Spring, SQLite, Flyway, jOOQ, REST, filesystem, transaction, parser, and FTS tests | Affected feature validation |
| L4 Full regression | all Maven tests (no tag filter) | Complete Java regression coverage plus clean Maven lifecycle/code generation | Local final verification and main/nightly/manual canary |
| Build Integrity | test execution intentionally omitted | Clean Maven lifecycle, Flyway/jOOQ code generation, compilation, package, and verify | Pull-request evidence |

## Commands and default behavior

`mvn test` intentionally runs every test. It remains the safe default and must not be interpreted
as a fast-only run. The explicit profiles are:

```text
node --test src/test/js/ask-ui.test.mjs # Browser Ask UI contract regression suite
node --test src/test/js/navigation-ui.test.mjs # Browser navigation shell contract suite
node --test src/test/js/workspace-ui.test.mjs # Browser workspace UI contract suite
node --test src/test/js/inbox-ui.test.mjs # Browser inbox UI contract suite
node --test src/test/js/graph-operations-ui.test.mjs # Browser Graph operations UI contract suite
node --test src/test/js/pr-metadata.test.mjs # PR metadata guard regression suite
node --test src/test/js/merge-settings.test.mjs # merge settings coverage-contract suite
node --test src/test/js/merge-commit-guard.test.mjs # post-merge auto-close guard suite
node --test src/test/js/language-governance.test.mjs # 語言治理 workflow 契約測試（#501）
mvn test -Pfast         # unit + contract; no Spring context tests
mvn test -Pintegration  # integration-tagged tests
mvn clean verify -Pbuild-integrity # clean build evidence; test execution intentionally omitted
mvn clean verify -Pfull # all tests plus clean package/build-integrity checks
```

The Browser UI contract suites (Ask, navigation shell, workspace, inbox, and Graph operations)
run directly with the Node.js built-in test runner. They do not require npm dependencies, a
frontend build, a browser automation server, provider credentials, or network access. The PR
workflow pins its runtime to Node.js 22 LTS and runs every suite in the
`Fast unit and contract tests` job before the Maven fast tier. A failure in
any suite fails that job. The separate PR Metadata job executes the metadata guard regression
suite (含 #501 語言治理 workflow 契約測試）, `node scripts/check-language-governance.mjs` and validates
the live pull-request event. The `PR Gate` job aggregates PR Metadata, Fast, Integration,
production ArcadeDB Graph adapter, Build Integrity, and sqlite-vec smoke results and fails unless
every evidence job succeeds.

The `full` profile deliberately applies no include or exclude filter. This guarantees that adding
a new tagged test cannot accidentally remove it from the final gate. `fast` is feedback only; it
may be skipped while investigating an unrelated build failure, but the affected contract or
integration tests must run before a feature is declared ready.

`build-integrity` is a dedicated CI profile, not an ad-hoc `-DskipTests` invocation. It sets the
Surefire execution switch defined in `pom.xml`, so tests are still compiled while test execution is
intentionally omitted. `mvn clean verify -Pbuild-integrity` consequently retains the complete clean
Maven lifecycle: Flyway-backed jOOQ generation, compilation, Spring Boot packaging, and verify. It
is complementary to—not a replacement for—the Fast and Integration test inventories or the local
and canary `full` gate.

The `full` profile is Maven-only. The Full Regression Canary runs
`mvn --batch-mode clean verify -Pfull` plus the same required deterministic Browser
contract suite as the PR Fast job, both through the single classification authority
`scripts/run-browser-contract-tests.sh` (Refs #561). Every `src/test/js/*.test.mjs` Browser
UI suite must still be run locally whenever its JavaScript surface is touched.

## MCP task-level evaluation（#583）

MCP 的 protocol／schema／REST parity／SDK interop 綠燈，只能證明 adapter contract；
不能直接證明 tool-using model 看得懂工具說明或能完成 multi-tool composition。

Deterministic owner：

```text
src/test/resources/mcp-eval/task-corpus-v1.json
src/test/java/org/km/llmwiki/mcp/McpTaskEvaluationContractTest.java
src/test/java/org/km/llmwiki/mcp/McpTaskEvaluationFixtureIntegrationTest.java
```

重跑：

```bash
mvn test -Dtest=McpTaskEvaluationContractTest -Pfast
mvn test -Dtest=McpTaskEvaluationFixtureIntegrationTest -Pintegration
```

這兩個 suite 只驗 repository-owned corpus、scorer negative canary 與真實
Spring／SQLite／FTS／MCP executor 的 TOOL_CONTRACT substrate。真正的
DISCOVERABILITY／COMPOSITION 必須依
`docs/evaluations/2026-09-22-mcp-task-discoverability-evaluation.md`
執行 opt-in real-model run。

Real-model run：

- 不進 required PR CI；
- 不要求 CI secret；
- 不讀 private corpus；
- 每次必須 stamp model／provider／client／protocol／repo SHA／fixture version；
- raw provider trace 不進 Git；
- 無穩定 tool-using client evidence 時只能記 `CONDITIONAL GO`，不得把 deterministic test
  假裝成 model discoverability PASS。

## Local verification by change type

The local final gate depends on whether the change can affect product, test, build, or CI
behavior:

### General code, Test Architecture, and build changes

For production code, test code or Test Architecture, migration/persistence, generated sources,
Maven/package behavior, or CI changes, PR Ready requires both commands:

```bash
mvn clean verify -Pfull
git diff --check
```

Do not replace this final gate with `-DskipTests`, `mvn compile`, `mvn clean package`, or a
fast-only profile. The full command is the clean regression and build-integrity check, even when
earlier coding feedback used a narrower profile.

### Docs-only or AGENTS-only changes

When a change is limited to documentation and/or `AGENTS.md`, and does not affect production
behavior, test behavior or Test Architecture, migration/persistence, generated sources, Maven or
package behavior, or CI workflow behavior, a reasonable docs-only verification is sufficient. It
must include at least:

```bash
git diff --check
```

Review the complete diff as well, and state in the PR body that the local full gate was not run
because the change is docs-only and does not affect those behaviors. This exception changes only
the local verification expectation: the PR CI `PR Gate` job must still succeed before merge. It
must not be extended to Test Architecture, build, package, or CI
behavior changes.

The fast profile is not a substitute for the jOOQ/Flyway clean-build gate. Changes to migrations,
persistence wiring, generated sources, packaging, or build plugins require the full command even
when the coding loop is otherwise limited to unit and contract tests.

## Bounded vector scalability evidence

For storage-level vector KNN changes, scalability evidence must be deterministic and inspectable. A
test double, instrumentation hook, or query contract assertion must prove that application-side
vector decode and canonical authority revalidation are bounded by the configured over-fetch and
refill caps (currently `min(200, 5 * requestedLimit)` with at most five refill rounds), rather than
growing with the total number of projections in the workspace. The production adapter contract must
also show that distance calculation, ordering, `LIMIT` and `OFFSET` remain inside the storage/native
boundary and that unrelated workspace/corpus/provider/model/dimension/version/freshness rows are
filtered before they can reach the application.

Wall-clock benchmarks may be recorded as supplemental observations, but a timing threshold is not
acceptable as the sole acceptance criterion because runner load, native extension loading and cache
state vary. A result count below the requested limit is valid when authority revalidation rejects
stale, ineligible or drifted rows; it must never be filled by an unbounded workspace scan or by
treating projection data as canonical authority.

## Phase 3 Graph capability boundary

Phase 3 is a provider-neutral Knowledge Graph, bounded Graph Retrieval, and GraphRAG capability;
it is not a commitment to a vendor as domain authority. Phase 3A owns the immutable
domain/projection contract. Issue #244 adds a safe-default disabled production ArcadeDB Graph
projection adapter plus SQLite-authoritative lifecycle/readiness. Issue #252 adds the independent
provider-neutral bounded traversal read contract and query-time exact-snapshot validation, but still
introduces no Evidence integration, Graph REST/UI, Ask mode, fusion, or GraphRAG surface. The
lexical/vector retrieval baseline and its evidence contracts remain the active product surface. The
architecture and production adoption decisions are recorded in
[ADR 0007](../adr/0007-provider-neutral-knowledge-graph-and-graph-retrieval.md) and
[ADR 0009](../adr/0009-arcadedb-production-projection-adoption.md); bounded traversal is recorded in
[ADR 0011](../adr/0011-bounded-graph-retrieval-snapshot-currentness.md).

Graph work must provide evidence at each boundary:

- `org.km.llmwiki.graph.GraphDomainContractTest` and
  `org.km.llmwiki.graph.GraphProjectionContractTest` own the Phase 3A contract for Graph Entity,
  Relation, Provenance, stable identity, workspace scope, bounded metadata, deterministic
  rebuild input, projection snapshots, and typed failures. The
  `org.km.llmwiki.graph.GraphVendorNeutralContractTest` guards the production package against
  vendor API/query references. Cypher, GQL, SQL-PGQ, and vendor DTOs stay in adapter tests.
- `GraphProjectionLifecycleServiceTest` owns cross-database ordering, interrupted operation
  reconciliation, readiness degradation, lost-CAS revalidation, typed failure mapping, and
  generation-owned clear semantics without process-local correctness locks.
- `JooqGraphProjectionLifecycleRepositoryIntegrationTest` owns SQLite durable monotonic generation,
  concurrent reservation, stale callback rejection, provider/version drift, migration constraints,
  and reset completeness. SQLite stores only control/readiness proof, not Graph content.
- `ArcadeDbGraphProjectionLifecycleIntegrationTest`, `ArcadeDbGraphProjectionBackendFactoryTest`,
  and the production writer/rebuilder tests own real embedded backend evidence: staged/publish crash
  windows, restart, repair, clear/rebuild, workspace isolation, missing/incompatible proof,
  deterministic close/reopen, and same-path lock failure. These tests are integration-tier evidence;
  Linux also runs the lifecycle/factory subset as a distinct PR job.
- Projection input remains deterministic and workspace-scoped, assembled from prevalidated
  canonical `archive/`/`vault/` content and authoritative metadata; adapter recovery may rebuild
  derived state but never grants projection data canonical authority.
- `GraphTraversalContractTest`、`GraphTraversalServiceTest` 與
  `GraphVendorNeutralContractTest` 持有 seed/depth/fan-out/visited/candidate hard caps、read/write port
  分離、proof ordering、typed failure 與 materialized result validation。`ArcadeDbGraphTraversalTest`
  持有 deterministic BFS/restart、cycle、每一種 truncation、composite-prefix source/workspace isolation、
  malformed/orphan relation 與 RID-independent ordering；`CanonicalGraphTraversalIntegrationTest`
  持有 canonical mutation 後拒絕 A 與 B publish 後拒絕 late A。Query-time snapshot currentness 的
  共用 contract 由 `GraphSnapshotCurrentness` 單一來源持有（traversal serving 與 evidence admission
  共用），不得複製等價邏輯。
- `rag.GraphEvidenceAdmissionServiceTest`、`rag.GraphEvidenceVendorNeutralContractTest`、
  `rag.GraphEvidenceAdmissionBudgetTest` 與 `rag.GraphEvidenceAdmissionIntegrationTest` 持有 Graph
  candidate → canonical evidence admission boundary：consumption-window snapshot revalidation（含
  deterministic two-phase readiness stub 與 canonical mutation/rebuild race）、per-candidate
  workspace/authority/provenance/freshness/eligibility revalidation、admitted relation profile
  enforcement、non-evidence entity 與 non-citation authority 語意、canonical evidence identity、
  hard admission budget、deterministic ordering 與 restart 後相等性。
- Retrieval tests prove graph candidates undergo authority, provenance, freshness, and eligibility
  revalidation before `EvidenceBundle` assembly, citation creation, and grounded Answer validation.
  The admission boundary itself is owned by the Graph evidence admission suites above; lexical +
  vector + graph fusion ranking and the Ask-facing orchestration are owned by the Phase 3D (#262)
  and Phase 3E (#264) suites below.
- Adapter-unavailable tests prove lexical/vector retrieval remains usable and that operational
  failure is not reported as a false empty graph result. Cloud adapter evaluation must also record
  local-first/offline fit, latency, projection/sync complexity, cost, IAM/security,
  residency/privacy, operability, scale, developer ergonomics, and portability/lock-in.

These checks are selected by changed surface and must be assigned to the existing unit, contract,
or integration tiers; introducing a graph backend does not justify bypassing the current
authority/evidence suites or making a vendor the default solely because it is generally available.

## PR CI and merge gate

Every pull request runs `.github/workflows/pr-ci.yml` with six complementary evidence jobs and one
aggregate merge gate. A non-`main` stacked PR must carry the explicit metadata exception described
below; ordinary delivery still targets `main`:

| CI job | Command | Purpose |
| --- | --- | --- |
| PR metadata | `sh scripts/run-browser-contract-tests.sh governance`<br>`node scripts/check-language-governance.mjs`<br>`node scripts/validate-pr-metadata.mjs`<br>`node scripts/audit-merge-settings.mjs` | Validates the `main` base, explicit stacked/non-Issue exception, absence of auto-closing keywords in **the PR title, the PR body and every source commit message** (`Closes/Fixes/Resolves` ＋ `#N`／`owner/repo#N`／issue URL，colon/uppercase 變形，任何 target repository；以單一 closing-reference grammar 掃描；title/commit 掃 raw text 不享 Markdown-strip 特權；commit retrieval 失敗 fail-closed — Issues close only after the Completion Audit；#349／#357), non-closing Issue references (`Refs #N`), and same-repository Issue existence with a read-only token。Issue linkage（`Refs #N`／bare `#N`）與 PR lineage（`PR #N`／`Pull Request #N`／`/pull/N` URL）為分層契約（#411）：PR reference 不充當 Issue linkage、不觸發 Issue-existence error，`Refs #N` 指向 PR 仍 fail closed。Title/body/base 以當下 GitHub PR metadata（live API）為 authority，workflow rerun 不重用 stale event snapshot；current metadata 取回失敗 fail-closed。`audit-merge-settings.mjs` 以官方 enum＋recorded baseline 驗證 repository merge/squash/rebase 設定，證明 merge-generated commit text 皆可追溯到已受 guard 的 title/body/source commits（#357）；Actions `GITHUB_TOKEN` 只能取得 reduced repository object（無 merge settings 欄位）時進入 documented safe fallback（structural enum coverage 測試＋post-merge guard 承接；見 github-delivery-governance.md）。`check-language-governance.mjs` 為 current UI 與治理入口的 bounded 回歸提醒（#501），失敗即 fail-closed；術語唯一詳細來源仍為 `language-and-terminology.md` |
| Fast unit and contract tests | `sh scripts/run-browser-contract-tests.sh check`<br>`sh scripts/run-browser-contract-tests.sh required`<br>`sh scripts/tests/test-browser-first-mile-smoke.sh`<br>`mvn --batch-mode test -Pfast` | Browser UI contract regression through the shared runner (classification completeness guard plus the deterministic offline suite including the wiring lock, each file exactly once) and the packaged-gate fixture matrix, plus quick feedback for pure Java and contract coverage |
| Integration tests | `mvn --batch-mode test -Pintegration` | Spring, SQLite, Flyway, filesystem, REST, parser, and FTS coverage |
| Production ArcadeDB graph adapter smoke | `mvn --batch-mode -Dtest=ArcadeDbGraphProjectionLifecycleIntegrationTest,ArcadeDbGraphProjectionBackendFactoryTest,CanonicalGraphIngressIntegrationTest,ArcadeDbGraphTraversalTest,CanonicalGraphTraversalIntegrationTest,GraphEvidenceAdmissionIntegrationTest,GraphProjectionOperationalApiIntegrationTest test` | Linux／Java 21 evidence for the production embedded lifecycle, canonical ingress/currentness, deterministic bounded traversal, graph evidence admission, operational API lifecycle, restart/recovery, workspace isolation, file locking, and deterministic resource close/reopen contract |
| Build integrity | `git diff --check`<br>`mvn --batch-mode clean verify -Pbuild-integrity` | Whitespace check plus clean Flyway/jOOQ source generation, compilation, verification, and package; Java tests are not re-executed |
| sqlite-vec JDBC smoke | Pinned Linux archive download, checksum, and `scripts/sqlite-vec-jdbc-smoke.sh` | Linux JDBC/native extension portability evidence with a distinct failure stage |
| PR Gate | Requires all six jobs above to succeed | Stable aggregate merge gate; fails on any upstream failure, cancellation, or skip |

The six evidence jobs retain independent coverage, while `PR Gate` is the stable aggregate PR
safety gate. It uses the workflow `needs` results and succeeds only when PR Metadata, Fast,
Integration, production ArcadeDB Graph adapter, Build Integrity, and sqlite-vec Smoke all report
`success`; an upstream failure, cancellation, or skip cannot produce a green gate. The Build
Integrity job's `clean` phase removes generated build output
before Maven runs `generate-sources`; the jOOQ generator then applies all published Flyway
migrations to a fresh temporary SQLite database and the generated sources are compiled into the
package. Maven dependency caching only reuses downloaded dependencies and does not replace this
clean-build semantics. This job runs `git diff --check` and uploads package artifacts, while test
reports remain attributable to the Fast and Integration jobs.

The sqlite-vec job downloads the official v0.1.9 Linux x86_64 loadable archive, verifies its
SHA-256, and checks Java 21 plus the project's pinned Xerial driver, extension loading, `vec0`, and
a 3-dimensional nearest-neighbour query. This is capability evidence only; it does not enable the
application capability or create vector persistence. The local macOS Apple Silicon variant uses the
same source with the official macOS aarch64 archive. See
[ADR 0003](../adr/0003-vector-capability-and-sqlite-vec-feasibility.md) for the platform matrix and
exact checksums.

`.github/workflows/full-regression-canary.yml` runs `mvn --batch-mode clean verify -Pfull` as
Maven clean end-to-end evidence on every push to `main`, daily at 02:17 Asia/Taipei, and on
manual dispatch, followed by the same required deterministic Browser contract suite the PR
Fast job gates (`sh scripts/run-browser-contract-tests.sh check` then `required`, Refs #561).
This keeps one classification authority across PR and canary instead of two drifting file
lists, while the complete Maven regression canary and the PR's complementary evidence jobs
retain their split without removing the full safety net.

Before this split, PR #216 recorded Fast 339 + Integration 249 = Full 588 Java test executions,
so the PR workflow repeated the Java regression inventory. After this split, Fast and Integration
remain the only PR Java test tiers; Build Integrity executes no Java tests. Record the actual job
durations and Maven/Surefire counts from the PR workflow in the PR description for before/after
wall-clock evidence. These figures are observations rather than an SLA because runner load and
dependency-cache state vary.

The Logical PR Gate always requires a pull request targeting `main` plus successful PR Metadata,
Fast, Integration, production ArcadeDB Graph adapter, Build Integrity, sqlite-vec Smoke, and
aggregate `PR Gate` checks. A GitHub
branch protection rule or ruleset may additionally make `PR Gate` a server-enforced required check,
but plan, visibility, or permissions can make that enforcement unavailable or unverifiable. In that
case, contributors must not claim it is enforced and must explicitly inspect every Logical PR Gate
check before merging. Do not remove any Browser UI command from the Fast job or reduce any
existing coverage. See [GitHub delivery governance](github-delivery-governance.md) for the current
capability evidence and private-repository fallback.

## Tag/profile smoke checks

The frontend commands must report every Browser UI contract suite passing. When recording smoke
evidence, report the actual test counts from the `src/test/js/*.test.mjs` suites rather than
relying on hard-coded counts. Profile
selection is verified by running each Maven command and inspecting the Surefire summary. The fast
run must report zero skipped integration classes; the integration run must execute the
integration-tagged classes; and the full run must execute the union of the Maven unit, contract,
and integration sets. Keep these checks in the PR description when changing test tags or Maven
configuration.

## Evaluation report convention

評測或 repository review 的報告檔名採 `<topic>-YYYYMMDD.md`。每份報告至少記錄 branch、HEAD SHA、
當時 `origin/main` SHA，以及此次是 read-only review 還是實際執行測試／benchmark；同時列出
evidence sources、finding priority、residual risk 與 non-goal。

Benchmark 或 metric 是帶有 corpus、policy、版本與 revision 脈絡的 versioned observation，
不是 universal guarantee 或固定 SLA。

### Retrieval evaluation trust contract（#541）

可用於 roadmap/default decision 的 retrieval benchmark，必須先證明「這次實驗有效」，再解讀
recall/MRR/precision 等品質分數。共通規則：

- **Environment stamp**：至少記錄 corpus/fixture identity、ranking/policy version、enabled
  channels、適用時的 Graph projection version + generation、provider/model（若不適用明記
  `N/A`）、cache/seed identity（無 cache 明記 `N/A`）、deterministic/stochastic 與 run kind；
  tracked/report convention 仍須依上文保留 branch／HEAD／origin-main revision。
- **Substrate liveness**：需要 Graph/vector/rerank/rewrite substrate 的 benchmark，在量測前／量測中
  必須有 executable observation 證明 substrate真的可用。必要 substrate 不成立時結果為
  `EVAL_REFUSED`／`UNOBSERVED`，不得輸出可被誤讀成「功能沒幫助」的 decision-grade headline。
- **Channel attribution**：report至少能回答 feature/channel 是否真的被 touched；對會改候選集／排序的
  feature，同時記錄是否觀察到 candidate/ranking delta。Metadata/diagnostic 不因此升格為
  Evidence/citation authority。
- **A/A noise floor**：只有 provider、approximate index、外部 runtime、stochastic ordering 等真的有
  measurable noise 的 evaluation 才要求 A/A。完全 deterministic fixture 不為 ceremony 強制 A/A。
- **Cache/currentness**：重用 expensive cache/seed 時，identity 必須包含會影響 substrate 的
  code/config/fixture content identity；mismatch fail closed。無 cache 的 harness 明記 `N/A`。
- **Evidence strength**：沿 #509 使用 `MEASURED`／`DERIVED_PROXY`／`UNOBSERVED`；
  `EVAL_REFUSED / UNOBSERVED ≠ PASS ≠ NO BENEFIT`。

Current applicability：

| Evaluation | Substrate requirement | Attribution / trust rule |
| --- | --- | --- |
| Hybrid deterministic fixture | in-memory lexical + vector fixture；無 external provider/cache | fixture fingerprint + lexical/vector touched；deterministic，因此 A/A = N/A |
| Graph quality/generalization | READY/current Graph projection + production-equivalent lexical/vector/graph runners | 三個 mode 都需 live/touched；report帶 projection version/generation + trust assessment |
| Rerank | non-empty qualified baseline candidate window + 至少一個 non-control rerank policy | per-query `rerankTouched` 與 `rankingChanged`；沒候選或沒執行 rerank則拒絕解讀 |
| Query Transformation | production-equivalent retrieval baseline + 至少一個 non-control transformation plan | per-query rewrite touch / retrieval delta；全部退回 ORIGINAL 而無 rewrite input 時為 UNOBSERVED |

共通 executable owner 是
`rag.EvaluationTrustContract`／`rag.EvaluationTrustContractTest`（test-only，不進 production
serving path）。Negative canary 至少覆蓋：starved substrate、live-but-untouched channel、
stale/mismatched fixture stamp；這些 case 必須讓 verifier 變紅，而不是產生看似正常的 score。`target/quality-reports/` 可維持 git-ignored runtime
evidence；若要保存 tracked summary，必須說明用途，且不得取代本文件的 canonical test ownership。
`.ai_llm_wiki_km/` 若為 local-only／git-ignored，只能在 tracked 文件中描述其 authority 與保存
邊界，不得假裝已透過 GitHub PR 更新私人檔案。

## Canonical 契約測試擁有權

跨 Story 的 invariant 由既有 canonical suite 負責；若 invariant 沒有改變，後續 Story 應回歸或擴充下列 suite，不另建等價的 integration scenario：

| Invariant | Canonical owner | 驗證重點 |
| --- | --- | --- |
| Workspace isolation | `workspace.WorkspaceApiIntegrationTest`、`workspace.WorkspaceOpenIntegrationTest` | active workspace、目錄邊界、可修復目錄與既有資料保留 |
| FTS serving freshness / projection version | `search.FtsSearchIndexRepositoryIntegrationTest`、`search.SourceChunkIndexingServiceIntegrationTest`、`search.SearchApiIntegrationTest` | canonical hash／revision／eligibility、workspace scope、provenance 與 projection version |
| Structure-preserving parse 與 chunking policy version | `source.FlatTextStructureSegmenterTest`、`source.SourceChunkerTest`、`source.HeadingAnchoredChunkingPolicyTest`、`source.ChunkingPolicyRegistryTest`、`source.ParsedDocumentTest`、`source.SourceChunkIntegrationTest`、`source.TikaDocumentParserIntegrationTest` | application-owned block ordinals／provenance、v1 byte-equivalence、policy version stamping 與 stale-version hook、parser/chunking 分離 |
| Embedding projection lifecycle / readiness | `search.embedding.EmbeddingProjectionServiceTest`、`search.embedding.EmbeddingProjectionRepositoryIntegrationTest`、`search.embedding.EmbeddingProjectionReadinessRepositoryIntegrationTest` | authority-derived projection、workspace isolation、freshness、partial/ready/stale/failed 狀態與 interrupted recovery |
| Graph projection lifecycle / readiness | `graph.GraphProjectionLifecycleServiceTest`、`persistence.graph.JooqGraphProjectionLifecycleRepositoryIntegrationTest`、`persistence.graph.arcadedb.ArcadeDbGraphProjectionLifecycleIntegrationTest`、`persistence.graph.arcadedb.ArcadeDbGraphProjectionBackendFactoryTest` | SQLite-authoritative generation/readiness、crash ordering/reconciliation、repair/clear、workspace isolation、proof mismatch、file locking 與 deterministic resource lifecycle |
| Retrieval failure semantics | `rag.RetrievalServiceIntegrationTest`、`rag.RetrievalServiceTest` | authority drift、workspace scope 與 fail-closed evidence assembly |
| FTS rebuild / health / restart recovery | `search.FtsRebuildHealthIntegrationTest` | rebuild、missing/stale/orphan、partial failure、queued/running recovery 與 health state |
| CJK search quality | `search.CjkFtsSearchQualitySpikeTest`、`search.CjkBigramProjectorTest` | CJK 短詞／bigram、技術 token、literal query 與可重現 recall/precision evidence |

## Workspace layout 驗證／explicit repair 測試責任（#284）

`workspace.WorkspaceLayoutValidatorTest` 負責驗證 layout validator 的副作用邊界：
`validate(Path)` 只能讀取 root 與七個 rebuildable child directories；缺少目錄、普通檔案、
root 不存在與 filesystem unavailable 都必須以 deterministic、經 `DiagnosticRedaction` 處理的
問題回報，且 `repairedDirectories` 必須保持空白。只有明確呼叫 `repair(Path)` 才可建立缺少的
child directories；root 本身不由 repair 建立。

`workspace.WorkspaceOpenIntegrationTest` 持有 application/API contract：workspace create 仍
建立完整 layout；startup、`GET /api/v1/workspaces/current` 與 `PUT /api/v1/workspaces/current`
只做 read-only validation，不因重複讀取或 open 而改變 filesystem；`POST
/api/v1/workspaces/current/repair` 與 registered workspace ID repair 才是 mutation，且不得
接受 arbitrary root path、不得改動 `archive/`／`vault/` canonical content，也不得破壞
single-active workspace invariant。Controller 只轉送 workspace authority，repair policy 由
`WorkspaceService`／`WorkspaceLayoutValidator` 持有。

重跑命令：

```bash
mvn test -Dtest=WorkspaceLayoutValidatorTest -Pfast
mvn test -Dtest=WorkspaceOpenIntegrationTest -Pintegration
```

### Sprint 6 Ask/Answer canonical ownership

Sprint 6 的 Ask/Answer 是 stateless、ephemeral response surface；以下 suites 負責其跨 Story
invariants。這些測試只驗證 grounded response、citation、provider transport、orchestration
與 presentation contract，不代表 Answer 已進入持久知識變更流程；任何 Save Answer to
Knowledge capability 仍須回到 Proposal → Draft → Human Review → Publish。

| Invariant | Canonical owner | 驗證重點 |
| --- | --- | --- |
| Grounded prompt / response contract | `ai.answer.GroundedAnswerPromptContractTest`、`ai.answer.GroundedAnswerResponseContractTest` | `grounded-answer@v2` prompt/schema、unknown-field rejection、escaped/untrusted evidence boundary、grounded answer 與 citation validation |
| Evidence-to-context / citation identity | `ai.answer.AnswerContextAssemblerTest` | bounded context、evidence identity、citation mapping 與 evidence ordering |
| Provider transport / failure taxonomy | `ai.provider.ProviderEndpointSecurityPolicyTest`、`ai.answer.provider.openai.OpenAiCompatibleAnswerClientTest`、`ai.answer.provider.openai.OpenAiCompatibleAnswerClientHttpIntegrationTest`、`ai.answer.AnswerFailureTest` | 共用 endpoint security policy、request transport、response mapping、timeout/HTTP/parse failure 與 typed failure semantics |
| Ask orchestration / insufficient evidence / provider failure mapping | `ai.ask.AskServiceTest` | retrieval-to-answer orchestration、insufficient evidence、provider failure 與 stateless result mapping |
| Ask REST request / response / error contract | `ai.ask.AskApiContractTest`、`ai.ask.AskApiIntegrationTest` | request validation、`ApiResponse` shape、error mapping、HTTP boundary 與 provider-disabled behavior |
| Browser Ask UI rendering / stateless / security behavior | `src/test/js/ask-ui.test.mjs` | citation rendering、independent submissions、safe error display，以及 browser 不接觸 provider credential 或 local files |
| Browser Graph projection operations UI adapter / security behavior | `src/test/js/graph-operations-ui.test.mjs` | readiness rendering、explicit rebuild/repair、typed operation errors、double-submit protection、unknown-on-readiness-failure，以及 browser 不接觸 graph backend internals 或 destructive controls |

### Graph-grounded Ask productization 測試責任（#265）

REST 與 Browser 為 adapter-only：mode selection/validation、DTO mapping、HTTP error mapping、
safe diagnostics presentation 與 answer/citation rendering；controller/UI 不得重新實作 seed
selection、traversal、authority revalidation、fusion/ranking、currentness、dedupe 或 citation
identity。此 invariant 由 `ai.ask.AskApiContractTest.controllerOwnsNoRetrievalFusionOrGraphPolicy`
（controller declared fields 不得引用 graph/fusion 型別）與 `src/test/js/ask-ui.test.mjs` 的
static-source guard（不得出現 vendor/internal identifiers、不得呼叫 ask 以外的 `/api/v1` endpoint）
共同鎖住。

`HYBRID_GRAPH` 的 public surface 覆蓋：`AskApiContractTest` 驗證七個 public mode 走同一 JSON
boundary、omitted mode 無 default injection、unknown mode 拒絕；`AskApiIntegrationTest` 驗證
`HYBRID_GRAPH` 200/ANSWERED、Graph degraded 但 lexical/vector baseline 足夠時仍為
`ANSWERED` + valid citations（degradation 僅為 typed metadata，不得偽裝成整體 failure）、
internal detail 不外洩。`ask-ui.test.mjs` 驗證 mode selector additive（`HYBRID_FTS` 仍為
第一個選項且語意不變、label 為圖譜增強且不含 backend 實作詞）、submit 傳送所選 mode、
graph degraded/unavailable 呈現為 safe notice 而非 failure/insufficient masquerade、
browser 依 server 順序渲染 citation 不重排。

### Sprint 7 Embedding canonical ownership

Embedding 是獨立於 Answer 的 provider-neutral boundary。`ai.embedding.EmbeddingContractTest`、
`ai.embedding.EmbeddingFailureTest` 與
`ai.embedding.provider.openai.OpenAiCompatibleEmbeddingClientTest` 負責 input identity、bounded
single/batch contract、finite/dimension/cardinality/order validation、authoritative metadata、
usage 與 typed failure taxonomy。`ProviderEndpointSecurityPolicyTest` 與兩個 provider adapter
共同驗證 HTTPS、loopback HTTP、remote HTTP explicit opt-in 與 fail-closed 行為。
`OpenAiCompatibleEmbeddingClientHttpIntegrationTest` 使用
localhost deterministic fixture 驗證 `/embeddings` transport 與 credential boundary；不使用真實
provider/network/key。

`EmbeddingRequest`/`EmbeddingResult` 的 identity、vector dimension、values、provider/model
metadata 與 optional usage 僅供 provider-neutral vector candidate boundary 使用；不得依賴
OpenAI-compatible JSON、transport 或 credential。Embedding contract 不把 raw vectors 變成
Ask、REST 或 Browser 公開資料。

### Sprint 7 Ask semantic/hybrid canonical ownership

Ask 沿用 `RetrievalRequest`、`RetrievalStrategy`、`RetrievalDiagnostics` 與既有
authority revalidation → `EvidenceBundle` → `AnswerContextAssembler` → `grounded-answer@v2`
流程。`WIKI_ONLY`、`SOURCE_ONLY`、`HYBRID_FTS` 維持原語意；新增 `SEMANTIC_WIKI`、
`SEMANTIC_SOURCE`、`HYBRID_VECTOR` 只透過既有 `retrievalMode` enum 擴充 request shape。
`HYBRID_VECTOR` 的 lexical fallback 以安全 retrieval metadata 標示 degraded；semantic vector
unavailable 回傳 `RETRIEVAL_VECTOR_UNAVAILABLE`/503，與 `INSUFFICIENT_EVIDENCE`/200 分離。
REST/Browser 僅顯示 strategy 與 signal 狀態，不顯示 raw score、embedding、native path 或
provider credential。Browser contract suite 持續驗證 selector、citation、typed error、degraded
notice、double-submit 與 stateless/safe DOM invariants；PR 與 smoke evidence 必須回報當次實際
執行的測試數，不得維護固定數字。

### Sprint 7 Embedding Projection lifecycle/readiness ownership

`search.embedding.EmbeddingProjectionServiceTest` 驗證從 authoritative Wiki／Source content
建立 projection、內容變更 freshness 與 provider failure；
`search.embedding.EmbeddingProjectionRepositoryIntegrationTest` 驗證 projection persistence、
workspace isolation、failed row 與 schema boundary；
`search.embedding.EmbeddingProjectionReadinessRepositoryIntegrationTest` 驗證
`QUEUED` → `REBUILDING` → `PARTIAL`／`READY`、`STALE` 與 linked interrupted recovery。
`EmbeddingProjectionJobService` 的非同步 enqueue/rebuild 入口與
`EmbeddingProjectionStartupReconciler` 的啟動復原是這些 readiness invariants 的 production
wiring；若修改其 orchestration，必須補充或更新受影響的 integration/contract evidence，不得
以 service/repository unit coverage 推定 REST 或 startup 行為已被覆蓋。

Issue #214 的 generation-aware lifecycle evidence 由 V25--V27 提供：V25 的
`embedding_projection_operation` 是每個 workspace/corpus/processing-job 的 immutable
generation ledger；V26 持久化 `target_generation`、`applied_generation` 與
`projection_snapshot_token`；V27 將每個 projection row 綁定至 `projection_generation`。
`READY` 必須同時滿足 target operation 已完成、effective generations 沒有 queued/running/
latest failure、`applied_generation == target_generation`、authority 與 projection stable-ID
集合相等、內容 hash 相等、所有 row 都是合法同一 projection identity，且 snapshot token
存在。這些條件是 persisted proof，不以目前 executor 的單執行緒順序作 correctness 前提。

測試必須覆蓋：同 corpus 連續兩個 queued incrementals 完成後回到 `READY`；較舊 completion
在較新 generation pending 時不得恢復 `READY`；較舊 failure 不得覆寫較新完整 proof，而
最新 effective failure 必須 fail closed；full→incremental 與 incremental→full overlap；
provider/model/dimension/projection-version drift 與 mixed metadata（不依賴 row ordering）；
legacy generation-zero row 不得成為新 proof；empty-corpus full rebuild 可 deterministic
`READY`；workspace isolation；以及 restart 時多個 queued/running generations 的
`EmbeddingProjectionStartupReconciler` recovery。Full operation 在 persisted generation boundary
上 supersede earlier operations，later incrementals 再以 current authority/projection proof
驗證；因此 completion/failure race 的結果由 generation/operation state 決定，不由 thread timing
決定。`target_generation` 與 `projection_snapshot_token` 也必須穩定地保留給 #215 的 query
snapshot/revalidation boundary；#215 的 TOCTOU contract 不在本 Issue 實作。

Issue #210 的 lifecycle evidence 必須明確覆蓋以下 transition：prior `READY` 在 Wiki
incremental 成功、Source add/update 成功，以及 orphan/superseded/ineligible cleanup 成功後
仍為 `READY`；prior `PARTIAL`、`FAILED`、`STALE` 或 `NOT_BUILT` 不得因單筆 incremental
success 提升為 `READY`；provider/authority failure 必須保持 fail-closed；canonical mutation
commit 後若 transaction create、durable enqueue 或 dispatch 失敗，readiness 必須留下
`STALE`/repair-needed persisted state。`incremental_prior_ready` 只保留作為 legacy schema／
相容欄位，不能作為 completion authority 或由 readiness API 暴露成 serving-ready；generation
ledger 與 set-based proof 才是目前 invariant。

Incremental operation counters 的測試要區分 `attempted`、`fresh/success`、`failed`、`removed`
與 `skipped`。正常 cleanup 不得增加 `failedCount`，且完成時必須驗證 `failedCount <=
expectedCount`、`processedCount == totalCount`；既有 Processing Job API 沒有另行公開
`removedCount`，因此 cleanup 以相容的 `skippedCount` 表達。Job query 的
`PARTIAL_FAILURE` 只可由真正 failed items 觸發。Semantic-only 在 readiness 非 `READY` 時必須
fail closed；`HYBRID_VECTOR` 只能沿用既有 degraded lexical fallback，不能把 scheduling
failure 顯示成 READY + zero-match。#211 的 immutable job corpus metadata 不屬於本組測試與修正
範圍。

這些 suite 是 ownership map，不表示每個 Story 都要重跑全部 suite；依 changed surface 執行 affected owner，PR Ready 再由 full gate 做完整 regression。

### Issue #211 Processing Job metadata 與 readiness 分離

`processing_job.operation_metadata_json` 是 generic、nullable 的 immutable operation history
欄位。`EMBEDDING_REBUILD` 建立時由 embedding-owned codec 寫入 bounded canonical
`embedding-rebuild-operation-v1` JSON，只允許 `schema` 與 `corpus`（`WIKI`、`SOURCE`、`ALL`）。
Job query 只從這份建立時 metadata 讀取 corpus；不得使用
`embedding_projection_readiness.processing_job_id` 反推歷史 operation scope。

Readiness 仍是每個 workspace/corpus 的 current serving state 與 current linked job，不是
歷史表。後續 rebuild 或 incremental job 改變 current link 時，舊 job response 必須維持原本
的 metadata。既有 legacy job 沒有 metadata，或 metadata 缺欄位、格式錯誤、超過上限、含
未知欄位或不在 allowlist 的值時，測試應驗證 deterministic unknown semantics：API 省略
`corpus`（domain value 為 `null`），且絕不從 readiness 猜測。

此範圍的 affected evidence 至少包括 `EmbeddingProjectionJobQueryIntegrationTest` 的歷史
immutability、ALL/WIKI/SOURCE、workspace isolation、unrelated job、legacy metadata 與
failure sanitization cases，以及 `EmbeddingProjectionJobServiceTest` 的建立時 metadata
assertions、`EmbeddingRebuildOperationMetadataCodecTest` 的 bounded/allowlist validation。

## 自動化 tier 與 cleanup guard

`testsupport.TestTierCoverageGuard` 掃描已編譯的 `target/test-classes`，以 JUnit `@Testable` 與 executable method 判定測試，不依賴檔名 regex。它解析 direct、composed、inherited 及 enclosing-class annotations，因此 `@SpringIntegrationTest`、nested test 與共用 base class 都會取得正確 tier；abstract、interface、annotation、enum 與非 executable support class 會排除。每個 executable test class 必須有 `unit`、`contract` 或 `integration` 至少一層；full-only 例外必須同時加入 explicit whitelist、理由與本文件說明，目前 whitelist 為空。

`testsupport.DatabaseCleanupPolicy` 在每次 shared SQLite reset 前查詢 `sqlite_master`，對照 application schema 與 hard-coded cleanup order。新 application／FTS table 未納入 cleanup 時會 fail-fast；`flyway_schema_history`、`sqlite_sequence`、FTS shadow tables，以及 migration-owned immutable `search_index_contract` 會明確保留，不以刪除 metadata 或破壞 FTS isolation 來通過檢查。測試專用 schema probe 必須在自身 `@AfterEach` 清除。

Tier inventory 的驗收條件是：unclassified executable tests = 0；`fast` + `integration` 應覆蓋 full inventory，若日後存在 full-only test，必須有上述 explicit documented whitelist。PR body 應記錄各 tier 與 full 的實際 test count，以及 smoke command 的結果。

## Canonical Graph ingress 測試責任（#246）

`persistence.graph.CanonicalGraphIngressIntegrationTest` 持有 production assembler/currentness 的 canonical mapping、chunk reextraction identity、freshness、read-time invalidation、restart、workspace isolation、publication ledger 與 SQLite writer reservation、stale/newer operation race、budget 及 unavailable 路徑。使用既有 isolated integration context 與真實 ArcadeDB，納入 integration/full 及 production smoke。底層 lifecycle/CAS/vendor-neutral invariant 繼續由既有 suite 持有，不重複建立等價測試。

`testsupport.AssumedCurrentGraphFixture` 僅供 synthetic input 的低層 lifecycle/backend tests 顯式假設 canonical currentness；production integration 使用實際 `SqliteGraphCanonicalCurrentness`，不得以 fixture 證明 production READY。

## Bounded Graph Retrieval 測試責任（#252）

`graph.GraphTraversalContractTest` 驗證 query/bounds/candidate contract 與 hard maxima；`graph.GraphTraversalServiceTest` 驗證 lifecycle → backend proof → traversal → backend proof → final lifecycle/canonical check 的 ordering、typed drift 與 fail-closed result validation。`persistence.graph.arcadedb.ArcadeDbGraphTraversalTest` 使用真實 production adapter 驗證 deterministic directed BFS、restart、cycle、所有 hard-stop diagnostics、composite index prefix、workspace、row proof 及 orphan/endpoint corruption。`persistence.graph.CanonicalGraphTraversalIntegrationTest` 使用隔離 SQLite、production canonical assembler/lifecycle 與真實 ArcadeDB 重現 canonical mutation A 及 late callback A/B race。

這些 tests 不證明 `EvidenceBundle`、Ask、REST/UI、fusion 或 GraphRAG；Graph candidate 尚未取得 citation authority。L5 challenge 必須另行檢查 stale topology、SQLite/backend generation mismatch、fingerprint/version/workspace drift、RID/vendor ordering leakage 與極端 bounds，並在 PR 記錄 reviewer independence limitation。

## Graph Evidence admission 測試責任（#260）

`rag.GraphEvidenceAdmissionServiceTest` 以 deterministic two-phase readiness stub（非 sleep/retry）驗證 consumption-window TOCTOU：traversal 回傳後 canonical/projection drift 於 admission 前 fail closed、authority read 期間 drift 於 final check 丟棄整批、disabled/not-ready/backend unavailable 維持 typed failure、per-candidate workspace/authority/provenance/freshness/eligibility drift 以 typed rejection 拒絕、`MENTIONS`/`RELATED_TO` path 不得成為 evidence path、non-evidence entity 與 SOURCE_DOCUMENT non-citation authority 語意、duplicate identity dedup、hard admission budget、depth-derived deterministic score 與 authority read failure 不得偽裝成 insufficient evidence。

`rag.GraphEvidenceVendorNeutralContractTest` 持有 admission production sources 的 vendor-neutral 掃描、provider-neutral contract surface（record components/package）、canonical `WIKI:`/`SOURCE_CHUNK:` evidence identity contract 與 bounded rejection diagnostics。`rag.GraphEvidenceAdmissionBudgetTest` 持有 hard budget bounds。

`rag.GraphEvidenceAdmissionIntegrationTest` 使用隔離 SQLite、production canonical assembler/lifecycle 與真實 ArcadeDB 驗證 production traversal → admission → canonical evidence：wiki/source chunk canonical identity、canonical mutation race、projection rebuild race、backend restart 後 admission 相等性，以及 graph disabled 時 typed `CAPABILITY_DISABLED` 且 lexical baseline（`RetrievalService`）完全不受影響。納入 integration/full 與 production ArcadeDB graph adapter smoke job。

Admission 產出的是 revalidated canonical `EvidenceItem`，不等於 fusion/Ask/REST 接入；lexical + vector + graph fusion ranking 與 degraded modality contract 屬後續 Phase 3D story。

## Modality fusion 與 publication currentness 測試責任（#262）

`rag.ModalityRankFusionTest` 持有 identity 級 reciprocal rank fusion 的數學：per-channel one-based rank、跨 channel 累加、tie-break identity、channel completion order 無關性、per-channel duplicate 不得放大 rank、raw score 完全不在 contract 內。

`rag.FusedEvidenceServiceTest` 以 deterministic two-phase stub 與真實 `GraphTraversalService`（mock ports）驗證三模 fusion：raw score scale 不主導 fused order、cross-modality hit 折疊為單一 canonical identity、terminal projection drift drop graph-only evidence 且保留 lexical baseline、terminal canonical revision/eligibility drift drop stale evidence、terminal reject 不補位、graph disabled/stale/infrastructure failure 的 typed degradation、vector unavailable 保留 lexical、lexical infrastructure failure typed（非 insufficient evidence）、cross-workspace candidate 於 channel revalidation 被拒、duplicate hits 不得繞過 global budget、traversal query 的 relation vocabulary 僅限 admitted profile（`MENTIONS`/`RELATED_TO` 不得進入）、重複呼叫 deterministic。

`rag.FusedEvidenceIntegrationTest` 使用隔離 SQLite、真實 FTS serving、production canonical assembler/lifecycle 與真實 ArcadeDB：三模端到端 fusion（lexical-discovered seed + graph-discovered non-seed target）、canonical mutation 以 call-count barrier 發生在 channel revalidation 與 terminal publication 之間並由 terminal guard 拒絕、projection rebuild 後 fusion 僅以 generation B served 且 stale lexical candidates 被 revalidation 拒絕、graph excluded/disabled 時 typed DISABLED 且 lexical baseline 完整。納入 integration/full。

Fusion 輸出 `FusedEvidenceResult`（revalidated、deduped、budget-bounded、terminal-guarded items，並攜帶 per-item modality provenance 與 admitted graph snapshot 作為 handoff diagnostics），本身不接 Ask/REST；Graph-grounded Ask surface 由 #264 的 fused retrieval orchestration 接續。

## Graph-grounded Ask orchestration 與 last-mile handoff currentness 測試責任（#264）

`rag.FusedRetrievalOrchestratorTest` 持有 `HYBRID_GRAPH` Ask-facing orchestration 的 unit contract：`FusedEvidenceResult` → `EvidenceBundle` 保留 canonical identity/order/mode/budget、last-mile canonical revision 與 source eligibility drift 於 handoff 被 drop 且 fuse 只呼叫一次（no silent backfill）、last-mile projection drift drop graph-only evidence 且 cross-modality evidence 保留獨立 lexical 證明鏈、graph degradation 不得拖垮 lexical baseline、handoff infrastructure failure 為 typed `RetrievalUnavailableException`（非 insufficient evidence）、cross-workspace identity 於 handoff 被拒、handoff drop 後 budget/counts 反映 survivors 且 selection truncation 保留、重複呼叫 deterministic、graph 未參與時不進行 projection check、`FusedModalityDiagnostics` → `RetrievalDiagnostics` 的 typed degradation mapping（degraded ≠ normal zero result）。

`rag.RetrievalServiceTest` 補上 `FUSED` strategy 分派（delegate 至 orchestrator、不得直接觸碰 channel）、未接線時 fail closed，以及 explicit contract：`HYBRID_GRAPH` 為 additive mode，既有六個 mode 的 corpus/strategy 語意完全不變。`ai.ask.AskServiceTest` 驗證 FUSED retrieval failure 保留 typed failure 與 fused diagnostics；`AskApiContractTest`/`AskApiIntegrationTest` 驗證 `HYBRID_GRAPH` 於 API 邊界被接受、graph signal metadata 可達 Browser 且不含內部 detail。

`rag.FusedRetrievalOrchestrationIntegrationTest` 使用隔離 SQLite、真實 FTS、production canonical assembler/lifecycle 與真實 ArcadeDB：三模端到端 bundle（lexical seed + graph-discovered target、deterministic repeat）、canonical mutation 以 probe + call-count barrier 精確發生在 Ask handoff revalidation 並被 drop（fusion terminal guard 仍見 current state）、projection drift 以 readiness reader barrier 在 handoff 觸發 rebuild 至 generation B，graph-only evidence 被拒而 lexical baseline 存活；shared context 的 disabled projection 經 shared orchestrator 仍服務 lexical baseline。納入 integration/full。

Graph-grounded Ask 仍為 stateless/read-only；`FusedRetrievalOrchestrator` 不寫入 `vault/`/`archive/`，graph evidence 僅能經 STORY-807 admission 進入 bundle，`MENTIONS`/`RELATED_TO` 無法繞過 relation profile。REST productization、Browser mode selector、Graph REST/UI 依後續 story 另行建立。

## Graph retrieval failure normalization 測試責任（#268）

`rag.GraphRetrievalFailurePolicyTest` 持有 optional-graph 邊界共用的 failure normalization contract：recognized operational failure（`GraphProjectionFailureType` operational family 與 control-plane `DataAccessException`）→ typed `DEGRADE`（DISABLED/NOT_READY/DEGRADED/UNAVAILABLE + bounded vendor-free detail）；integrity/correctness violation（`PROJECTION_CORRUPT`/`INVALID_PROJECTION_INPUT`/`INVALID_PROVENANCE`/`CROSS_WORKSPACE`/`INVALID_TRAVERSAL_BOUNDS`/`LOCAL_VALIDATION`）→ `FAIL_CLOSED`，以 `RetrievalUnavailableException(Dependency.GRAPH)` typed fail，不得偽裝成 optional-modality degradation；unrecognized runtime fault → `PROPAGATE`（不得 blanket 吞成 degradation）。

`rag.FusedEvidenceServiceTest` 以 deterministic fault injection 驗證 initial readiness、traversal pre-check、backend open/read/traverse、terminal publication guard 各邊界：control-plane/backend 基礎設施故障 → graph modality typed UNAVAILABLE/DEGRADED 且 lexical/vector baseline 完整；terminal 基礎設施故障 drop graph-only evidence（`terminalRejectedCount` 計入、no silent backfill）、cross-modality/lexical evidence 保留獨立證明鏈；corrupt proof 與 cross-workspace → typed `GRAPH` fail closed；unexpected runtime defect 原樣傳播。此 suite 同時鎖住 backend invariant-breaking result（如 visitedNodeCount < seeds）不得被吞成 degradation。

`rag.FusedRetrievalOrchestratorTest` 覆蓋 Ask handoff 邊界的同一 policy：handoff readiness 基礎設施故障 → graph-only fail closed、cross-modality 保留、baseline 繼續、`graphUnavailable` typed diagnostics、fuse 只呼叫一次；corrupt proof → typed `GRAPH` fail closed；unexpected runtime defect 傳播。`ai.ask.AskServiceTest`/`AskApiIntegrationTest` 驗證 typed `GRAPH` failure 映射為 `RETRIEVAL_UNAVAILABLE`（非 `INSUFFICIENT_EVIDENCE`）、graph unavailable/degradation + 足夠 baseline 仍 `ANSWERED` + valid citations、內部 detail 不外洩 REST/Browser。既有七個 public mode 語意不變（`HYBRID_FTS`/`HYBRID_VECTOR` 未被改義）。

## Graph projection operational API 測試責任（#271）

`graph.GraphProjectionStatusResponseTest` 持有 safe public status projection 的 contract：record 結構不得含 fingerprint/token/owner/path 欄位、ready/BUILDING（含 operation kind）/STALE/REPAIR_REQUIRED/backend failure/corrupt 的 status、generation、failure code、retryable 與 repair recommendation 推導，且 string values 不得攜帶 hex fingerprint、snapshot token 或 owner material。

`graph.GraphProjectionApiIntegrationTest` 持有 operational REST contract：readiness 為純 status query（DISABLED 亦回 200）、rebuild/repair 成功回 READY DTO、disabled/not-configured 操作拒絕為 409 typed（非 fake success）、superseded → 409、backend locked/filesystem → 503、corrupt → 500（不得偽裝成 unavailable）、無 active workspace → 404、controller 以 active workspace 為 target、controller declared fields 不得引用 backend/persistence 型別。

`persistence.graph.GraphProjectionOperationalApiIntegrationTest` 使用隔離 SQLite 與真實 ArcadeDB：rebuild → READY（DTO 不含 canonical fingerprint/vault path）→ canonical 刪除 → STALE + repair recommendation → repair → READY generation monotonic；late rebuild completion 經 operations port 仍被 lifecycle CAS 拒絕且最終 READY 為較新 generation；併發 rebuild 一律 typed（不得 untyped fault）且事後 sequential rebuild 收斂 READY；planted active operation 呈現 BUILDING/operation kind 而非 READY；HYBRID_GRAPH retrieval 在 NOT_READY 下僅 typed degradation、generation 不變（Ask 不得自動 rebuild）。此 suite 納入 PR CI 的 production ArcadeDB smoke 清單。

## Browser Graph projection operations UI 測試責任（#277）

`src/test/js/graph-operations-ui.test.mjs` 持有 Browser Graph projection operations 的 adapter 與安全 contract：readiness lifecycle label、projection version／generation／operation／failure 的 safe DTO rendering、明確 `Rebuild`／`Repair` POST、操作後 readiness refresh、pending double-submit lock、409／503／500 typed error、malformed／network response 的 `UNKNOWN` fallback，以及不提供 destructive controls、不接觸 Graph backend internals、path、RID、token 或 raw exception。Browser 不持有 Graph lifecycle/currentness policy；REST status、failure taxonomy 與 SQLite-authoritative correctness 仍由 #271 的 Java contract/integration suites 負責。

重跑命令：

```bash
node --test src/test/js/graph-operations-ui.test.mjs
```

## Graph-grounded retrieval quality gate 測試責任（#272）

`rag.GraphRetrievalQualityGateTest`（integration tier）持有確定性離線 graph-grounded retrieval 品質 gate：以 versioned golden corpus（`rag.GraphRetrievalGoldenCorpus`，`graph-retrieval-golden-v1`）驅動生產等價的 application contract pipeline——真實 SQLite FTS、真實 `VectorCandidateSearchService`（readiness snapshot + authority revalidation + identity tie-break）、真實 ArcadeDB projection lifecycle/traversal/admission、真實 `FusedEvidenceService`/`FusedRetrievalOrchestrator`——在 `HYBRID_FTS`/`HYBRID_VECTOR`/`HYBRID_GRAPH` 三種 mode 下計算 identity-level recall@k=8、MRR、noise、graph-added discovery，寫出 `target/quality-reports/graph-retrieval-quality.json` 與 `.md` 報告。

兩個 deterministic fixture 邊界必須區分清楚：`rag.DeterministicConceptEmbeddingClient` 取代外部 embedding provider（12 維概念向量、無網路、無 sleep；`EmbeddingClient` 是既有可替換 provider contract）；`rag.DeterministicVectorSimilaritySearch` 取代 SQLite + sqlite-vec KNN storage adapter（實作同一 bounded KNN contract：freshness/metadata filter、cosine 正規化到 [0,1]、相同 `distance ASC, evidence_kind ASC, stable_id ASC` 決定性 ordering，於記憶體對 persisted `embedding_projection` rows 計算）。production SQLite/sqlite-vec adapter 的正確性仍由其專屬 contract tests 與 CI sqlite-vec smoke 持有；本 suite 不取代兩者的既有證據，也不因 fixture 而繞過任何 authority/currentness 邊界。

Hard gates（任何一項違反即 fail）：safety violations 恆為空（stale hash、外部 workspace、`MENTIONS`-only 三類負向樣本在任何 mode 都不得被 retrieve）；baseline modes 的 graph-only found 恆為 0；`HYBRID_GRAPH` 必須找回 graph-only relevant target（graph-added 增益不是 fixture artifact）；rebuild 前 `HYBRID_GRAPH` 對 NOT_READY projection 必須 typed degradation 且保留 lexical+vector baseline（`degradedBaselineRetained`）。Metric floors 為量測 baseline 減 headroom（floors 是 floor 不是 pin，低於 floor 的下降才視為 regression）：STORY-812 初版量測 HYBRID_FTS 0.444/0.667、HYBRID_VECTOR 0.889/1.000、HYBRID_GRAPH 1.000/0.833，並經 STORY-813 ranking calibration 後 HYBRID_GRAPH 量測值為 1.000/1.000、floors 更新為 0.40/0.60、0.80/0.90、0.95/0.90；更新 corpus 或 ranking 後必須同步檢查 baseline 記錄。此 suite 的 report 是文字資產、不進 Git；重跑命令：`mvn test -Dtest=GraphRetrievalQualityGateTest -Pintegration`。

## Fusion ranking calibration 測試責任（#276）

`rag.GraphFusionRankingCalibrationTest`（integration tier）持有 application-owned fusion ranking policy 的 offline calibration 與 selection regression contract：以 `fusion-rrf-v1`（k=60 uniform，STORY-812 baseline）為對照，對 bounded deterministic candidate policies（不同 k、bounded modality weighting）在 golden corpus（`graph-retrieval-golden-v1`，獨立 workspace）與 holdout corpus（`graph-retrieval-holdout-v1`，另一獨立 workspace）上計算 identity-level recall@8/MRR/graph-added，寫出 `target/quality-reports/fusion-ranking-calibration.json` 與 `.md`。Holdout corpus 刻意重現 golden Q2 的 tie-break 缺陷機制（graph-only noise identity 在字序上排在 relevant vector hit 之前），使 selection 必須在全新資料上成立；holdout 並攜帶自有 stale hash 負向樣本（`holdout-stale-db`，於 holdout workspace 內被任何 mode retrieve 即 safety violation）與外部 workspace 負向樣本，safety 檢查不是空集合。

選定 policy 為 `fusion-rrf-v2-graph-damped`（k=60 不變；GRAPH channel contribution 乘上 bounded 0.75 權重）。量測：golden HYBRID_GRAPH MRR 0.8333→1.0000、holdout 0.8333→1.0000（combined 0.8333→1.0000），recall@8 與 graph-added discovery（2/2）不變，`HYBRID_FTS`/`HYBRID_VECTOR` aggregates 跨 policy 完全一致（fusion policy 只作用於 fused boundary）。被拒候選：`cand-k20-uniform`（0.8333，k 不是此缺陷的槓桿）、`cand-k20-graph-damped`（1.0000，但 k 變更為非必要 delta）、`cand-k60-vector-boost`（1.0000，boost vector 的改動面大於 damping 噪聲 channel）。Anti-overfit evidence：leave-one-query-out 六個 fold 全部 selected ≥ baseline、sensitivity 鄰域 k∈{40,60,80}×w∈{0.65,0.75,0.85} 九點全部保持 graph-added 2/2、recall 1.0、MRR ≥ baseline（選定點不是 needle）。

契約要點：`rag.FusionRankingPolicy` 為 versioned/bounded value object（k∈[1,200]、weights∈[0.25,2.0]、全部 modality 必須有 weight、unknown version fail-fast）；`rag.ModalityRankFusion.fuse(channels, policy)` 維持 one-based rank、in-channel first-rank dedupe、identity-ascending tie-break；weights 是 application 常數，raw FTS score/vector similarity/path multiplicity/backend order 一律不進 fusion arithmetic。Production wiring：`rag.FusionRankingPolicyProvider`（`km.rag.fusion.policy-version`，預設 `fusion-rrf-v2-graph-damped`）→ `FusedEvidenceService`；`ReciprocalRankFusion`（`HYBRID_FTS`/`HYBRID_VECTOR` 的兩通道 boundary）刻意不動，observable semantics 不變。Graph seed selection 刻意維持 uniform baseline policy。Calibration 測試同時 re-verify `FusionRankingPolicy.production()` == 測試內 SELECTED policy，未經記錄的 policy 抽換會 fail。Gate floors 依新量測值更新（HYBRID_GRAPH floor MRR 0.75→0.90）。

## Graph ranking generalization 評測責任（#280）

`rag.GraphRetrievalGeneralizationEvaluationTest`（integration tier）持有 fusion ranking 的 versioned 泛化評測 gate：以多元化 corpus（`rag.GraphRetrievalEvaluationCorpusV2`，`graph-retrieval-evaluation-v2`，獨立 workspace）驅動與 STORY-812/813 相同的生產等價 pipeline（真實 FTS、真實 `VectorCandidateSearchService`、真實 ArcadeDB projection traversal/admission/fusion），在 `HYBRID_FTS`/`HYBRID_VECTOR`/`HYBRID_GRAPH` 三 mode 下、分別以 `fusion-rrf-v1`（baseline）與 `fusion-rrf-v2-graph-damped`（production）各跑一次，寫出 `target/quality-reports/graph-retrieval-generalization-v2.json` 與 `.md`（含 per-queryClass/per-relation 診斷）。Corpus 覆蓋全部 admitted relation 情境：`LINKS_TO` 1-hop（含 cross-modality duplicate collapse）、`LINKS_TO` 2-hop（經 intermediate hub）、`LINKS_TO` multi-target（單一 seed 兩個 graph-only target）、`DERIVED_FROM`→`CONTAINS` 2-hop 到 `SOURCE_CHUNK` citation authority（`SOURCE_DOCUMENT` 為 non-citation authority 必須被 admission 拒絕）、`MENTIONS` plain-text NO-GO 負向（mentioned page 為 forbidden identity）；`TAGGED_WITH` 以 dead-end TAG node 呈現（tag 永遠無法產生 traversal path，虛假 tag 增益會以 safety violation 呈現）。Safety 負向：stale hash 頁、deleted legacy document 的 chunk identity（canonical projection 必須排除）、外部 workspace 頁。

設計約束（生產語意，不是 fixture 自由度）：vector channel 是 thresholdless top-K（每個 embedded 頁面在每個 query 都是 candidate，與 concept 重疊無關）、graph admission budget 每 query 最多 4 個 evidence items 並依 traversal 順序截斷、fused budget 服務 k=8、production policy 對 graph channel 有 0.75 damping。Corpus 因此只保留兩個 embedded 頁面（cross-modality duplicate 與 stale 安全頁），使每個 query 的 baseline channels 最多貢獻兩個 identity、每個 query 最多兩個可 admission 的 traversal candidates，所有 graph-only relevant target 在兩種 policy 下都落在服務窗口內；corpus 膨脹量測的是 budget 壓力而非 ranking 品質。此 corpus 量測泛化（relation 覆蓋、budget fit、跨 policy 無退化），不是 ranking 區辨力——tie-break 缺陷機制由 holdout corpus 持有。

Hard gates：兩次 evaluation 的 safety violations 恆為空；`HYBRID_FTS`/`HYBRID_VECTOR` 的 graph-added found 恆為 0；selected policy 下每個情境的 graph-only relevant 必須被 `HYBRID_GRAPH` 完整找回（缺一即 NO-GO）；每個 query 的 selected `HYBRID_GRAPH` recall/MRR 不得低於 baseline policy；`HYBRID_FTS`/`HYBRID_VECTOR` 的 per-query retrieved 順序跨 policy 完全一致（fusion policy 只作用於 fused boundary）；`FusionRankingPolicy.production()` 版本維持 `fusion-rrf-v2-graph-damped`，未經記錄的抽換即 fail。量測（#280 初版）：HYBRID_GRAPH recall 1.000、MRR 1.000（baseline 0.900）、graph-added 5/5；`HYBRID_FTS`/`HYBRID_VECTOR` recall 0.600/MRR 1.000 跨 policy 一致；decision GO。重跑命令：`mvn test -Dtest=GraphRetrievalGeneralizationEvaluationTest -Pintegration`。

## Diagnostic redaction 測試責任（#282）

`web.DiagnosticRedactionTest`（unit tier）持有單一 application-owned diagnostic redaction policy 的 contract：以主動 falsification 字串驗證本機絕對路徑（POSIX/Windows）、`Authorization: Bearer`、secret-like assignment（api key/token/password）、`sk-` 形式 key、ArcadeDB RID-like `#N:N`、SQL fragment（`SELECT ... FROM`/`INSERT INTO`/`CREATE TRIGGER`/`jdbc:`）、provider raw response JSON 片段與 stack frame 樣式全部不得通過——secret/identity/path 以 `[REDACTED]` token 取代，unsafe internal marker 直接 collapse 到 caller fallback；長度以 `MAX_LENGTH=256` 硬上界（Ask/Embedding/Answer 沿用既有 160 bound 參數化）、deterministic、locale-independent；`persistedFailure(stableReason, throwable)` 只取 top-level message、永不包含 exception class simple name 或 nested cause chain。`web.GlobalExceptionHandlerTest`（contract tier）持有 public REST error mapping：DuplicateWorkspace 的 root path 不得回 body（固定訊息）、hostile `IllegalArgumentException`/Wiki/Extraction 訊息 collapse 到 per-type fallback、not-found 的安全 resource identifier 保留、Graph/Ask/Retrieval typed mapping 的 code/HTTP status 不得被 sanitization 改變。

`search.FtsRebuildHealthIntegrationTest` 擴充（integration tier）持有 persisted diagnostic 的端到端紅線：FTS rebuild failure 由 hostile SQLite trigger 訊息觸發時，`search_index_rebuild_state.failure_detail`、`processing_log.metadata` 與 `/api/v1/search/index/health` response 只出現 `fts_rebuild_failed: <sanitized summary>`（`FtsRebuildService` 為唯一寫入點，完整 root cause 只進 server-side log）；直接以 raw hostile failure_detail 寫入 state row（模擬 legacy/pre-fix 資料）時，health 讀取投影必須在回應前重新套用 redaction（path-only 訊息以 `[REDACTED]` token 呈現、unsafe 訊息 collapse）。既有 Ask/Embedding/Answer/Graph failure 型別委派同一 policy，長度與 fallback 語意不變；已建立的 typed failure code／HTTP status 不得 silent break。

同一 policy 亦涵蓋其餘會被 public/read-only API 讀取的 persisted/derived diagnostics：`EmbeddingProjectionService` 的 non-typed projection 失敗、`EmbeddingProjectionJobService.recordFailure`（allow-listed reason + sanitized summary，不再包含 exception class simple name）、`/api/v1/search/index/embedding/readiness` 的讀取投影（`EmbeddingProjectionJobQueryIntegrationTest.readinessProjectionRedactsLegacyRawFailureDetails`）、`WorkspaceLayoutValidator` 的 layout problems（`WorkspaceLayoutValidatorTest`）、batch upload 的 per-file failure message（`InboxFileService`）、Wiki publish 補償／recovery ledger（`WikiCreatePublishService`/`WikiMergePublishService` 的 `wiki_publish_operation.failure_detail`，stable reason + sanitized summary，不再包含 class simple name）與 Wiki FTS sync ledger（`PublishedWikiIndexingService`，detail 僅含 sanitized 訊息）。`GlobalExceptionHandler` 對每個 mapped exception 於 server-side log 保留完整 cause chain（DEBUG level），response 只含 sanitized projection。`DiagnosticRedaction` 的 unsafe 判定刻意不讓 bare `exception` keyword 在類名子字串（如 `IllegalStateException`）中誤爆——writer 端不再輸出 class simple name，FQCN 形式與真正的 standalone `exception` 字樣仍 collapse。

## FTS rebuild atomic admission 測試責任（#283）

`search.FtsRebuildAdmissionIntegrationTest`（integration tier）持有 FTS rebuild 的 deterministic 並發 admission contract。Duplicate semantics 為 **typed reject**：同一 workspace 的 physical corpora（`ALL` = `WIKI`+`SOURCE`）與任何 QUEUED/RUNNING 的 row 相 overlapping 即拒絕，HTTP 409 + stable code `FTS_REBUILD_IN_PROGRESS`（`FtsRebuildAdmissionConflictException`，不再以 generic `IllegalStateException` 500 作 conflict 語意）；`WIKI` 與 `SOURCE` 可並行 admission，`ALL` 與兩者皆互斥。Atomic ownership：`FtsRebuildService.start` 在單一 transaction 內先 `processing_job` INSERT（交易首個寫入語句，於 SQLite write lock 取得最新 committed snapshot），再由 `FtsRebuildStateRepository.claimQueued` 於同一寫入鎖內對每個 corpus 執行「terminal row re-queue UPDATE；否則 guarded `INSERT … WHERE NOT EXISTS (in-progress)`」——claim 回傳數少於請求 corpus 數即 typed conflict 並整體 rollback（被拒 admission 不留 orphan job、不偷走 owner）。可觀察的 SQLite 行為由兩條 two-connection 測試鎖定：legacy check-then-create 的 stale-snapshot write 以 `SQLITE_BUSY` typed-fail（不會 silent double-admit），未 commit owner 讓 competitor 的首個寫入等待 busy_timeout 後 lock-fail 且不留下任何 ledger 殘留。Ownership 完整性：`markRunning`/`markCompleted`/`markFailed` 皆以 `processing_job_id` 為條件，late callback 對已換手的 state 更新 0 rows。Startup reconciler 只 recover QUEUED/RUNNING（reconcile 後 COMPLETED owner 不動、health 維持 HEALTHY）。Busy timeout 角色：timeout 不是 race fix；`SQLiteProperties` 的 property binding 會在 application startup fail fast 拒絕 `<= 0`，預設為 `5000`，且每個 connection 仍套用該設定。極端鎖競爭（admission 交易超過對手連線的 busy_timeout）會以 SQLite busy failure fail-closed（交易 rollback、無 ledger 殘留），該路徑為基礎設施層 observable 而非 duplicate-admission decision，不屬於 typed 409 語意。重跑命令：`mvn test -Dtest=FtsRebuildAdmissionIntegrationTest -Pintegration`。

## Processing Job status query 測試責任（#286）

Processing job status 的共用 public projection 只允許
`QUEUED`／`RUNNING`／`COMPLETED`／`FAILED`／`CANCELLED`／`PAUSED` 六種 persisted status。
`COMPLETED` 的語意是 runner 完成，不是所有 item 成功；`totalCount`、`processedCount`、
`successCount`、`failedCount` 與 `skippedCount` 是 partial semantics authority。當
`COMPLETED + failedCount > 0` 時，status 保持 `COMPLETED`，另以 `PARTIAL_FAILURE` failure
code 表示部分失敗。Analysis 與 FTS rebuild status query 都是 read-only，不得觸發 retry、
repair、rebuild、enqueue 或任何 canonical／projection mutation。

`processing.DocumentAnalysisJobIntegrationTest`（integration tier）驗證
`GET /api/v1/analysis/jobs/{jobId}` 的 accepted lifecycle、counters、partial failure、safe
failure code／summary，以及 unknown、cross-workspace、wrong-type job id 統一為
`404 PROCESSING_JOB_NOT_FOUND`。`search.FtsRebuildHealthIntegrationTest` 擴充驗證
`GET /api/v1/search/index/rebuild/{jobId}` 的相同 lifecycle／partial semantics、immutable
FTS corpus metadata、safe failure projection 與 workspace/type isolation；legacy 或 malformed
metadata 必須回報 unknown corpus，不得從目前 `/api/v1/search/index/health` 狀態猜測。
`search.FtsRebuildOperationMetadataCodecTest`（unit tier）則鎖定 bounded canonical metadata
的 allow-list、canonical encoding 與 legacy／malformed rejection。

Operation status 與 `/api/v1/search/index/health` 的 ownership 必須分離：status endpoint
描述單一 processing job 的生命週期與 counters，health endpoint 描述 active
workspace／corpus 的 current serving readiness 與 missing／stale／orphan projection health。
兩個 endpoint 都只能回傳 operator-safe failure code／summary；raw exception、stack trace、
path、SQL、credentials、provider/backend detail 不得越過 REST boundary。

受影響測試與完整 gate：

```bash
mvn -Dtest=DocumentAnalysisJobIntegrationTest test -Pintegration
mvn -Dtest=FtsRebuildHealthIntegrationTest test -Pintegration
mvn -Dtest=FtsRebuildOperationMetadataCodecTest test -Pfast
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Structure-preserving ingestion 與 versioned chunking policy 測試責任（#291）

`source.ParsedDocument` 除既有 `content`/`metadata` 外，攜帶 application-owned typed
structure（`source.ParsedBlock`：stable ordinal、`ParsedBlockKind` 最小集合
`HEADING`/`PARAGRAPH`/`TABLE`/`FIGURE`/`CAPTION`、heading level、page no、heading title、
optional nullable `boundingBox`）與 parser provenance（`parserId`/`parserVersion`）。
Block ordinal 由 application 在 parse order 內指派（1-based、gapless），vendor block id、
layout metadata 與 raw score 一律不跨 parser boundary；Tika baseline 永遠不虛構
`TABLE`/`FIGURE`/`CAPTION` 或 bounding box，weak parser 必須輸出 null locator。

`source.FlatTextStructureSegmenter`（unit tier）持有 flat text → typed blocks 的單一
segmentation rules contract：`\f` 頁界（1-based page no）、blank-line paragraph 邊界、
Markdown heading 偵測（含 trailing `#` 與 no-space 非標題負向）、boundary whitespace trim、
whitespace-only block 跳過、gapless ordinals，以及 `STRUCTURE_BLOCKS` typed resource
limit（超過 `maxStructureBlocks` 即 fail，不 silent truncate）。

Chunking 與 parser 真分離：`source.ChunkingPolicy` 為 versioned policy interface，policy
消費 typed blocks 而非從 flat text 反推結構。`source.SourceChunkerTest`（unit tier）以
測試內獨立保存的 legacy flat-text reference 實作，鎖定 v1 block-driven policy
（`chunk-policy-v1-current`）在 headings/paragraphs/pages、oversized paragraph、trailing
hash、level skip、CRLF、whitespace-only、`\f` 邊界等 fixtures 上與重構前行為
byte-equivalent；v1 亦為 production 預設。`source.HeadingAnchoredChunkingPolicy`
（`chunk-policy-v2-heading-anchor`，非 default）的 structure-aware 語意由
`source.HeadingAnchoredChunkingPolicyTest` 持有：heading 綁定其後第一個 paragraph（不因
純字數 boundary 分離）、`TABLE`/`FIGURE`/`CAPTION` 為 standalone atomic chunk、heading
context 跨 atomic chunk 與 page flush 仍可追溯、單一 oversized block 永不被切割、輸出
deterministic。`source.ChunkingPolicyRegistryTest` 鎖定 unknown version fail-fast 與
duplicate version 拒絕；active version 由 `app.source.chunking.policy-version`
（default `chunk-policy-v1-current`）選擇。

Versioned provenance 與下游重建契約：`source_chunk.chunk_policy_version`（V29 migration，
既有 rows backfill 為 v1-current）由 `SourceChunkDraft` → repository 寫入，並隨
`SourceChunk` read model 經 REST 暴露；`source.SourceChunkIntegrationTest` 驗證每次
extraction 皆以 active version 蓋章、manual stale version 經
`SourceChunkRepository.findDocumentIdsWithStaleChunkPolicy` 可偵測、重新 extraction 後
hook 回空且全部 rows 回到 active version。此 hook 是下游 invalidation 的 executable
entry point：policy version 變更要求重新 extraction（重寫 chunks 與 content hash 並沿既有
FTS sync／embedding 路徑更新 projection），不得靜默混用多個 policy version 的 chunks。
FTS eligibility fingerprint、canonical authority 與 chunk 推導性質（parsed structure 與
chunks 皆為 derived、可重建，永遠不是 citation authority）不因本契約改變。
`source.TikaDocumentParserIntegrationTest` 另鎖定 baseline parser 的 block 產出、parser
provenance、null bounding box、parse-failure path 的空 blocks，以及
`STRUCTURE_BLOCKS` resource limit。`source.DocumentParserResourceContractTest` 鎖定
`maxStructureBlocks` 的 limits 契約與 property ceiling。

Versioned normalization policy（#412，decision authority #380）：`source.NormalizationPolicy`
為 versioned interface（`normalization-policy-v1-current` baseline/rollback target、
`normalization-policy-v2-selected-cf-strip` production default），`source.NormalizationPolicyRegistry`
以 unknown/blank/duplicate fail-fast 解析 active version（`app.extraction.normalization.policy-version`）。
Strip matrix 唯一 authority 為 `source.NormalizationPolicyV2SelectedCfStrip`（僅 U+00AD/U+200B/U+2060/非開頭
U+FEFF；ZWJ/ZWNJ/BiDi 永不 strip；deterministic、provider-free、locale-independent），經
`source.ExtractedContentNormalizer` 單一 ordering 套用（line endings → NFC → selected-Cf policy →
ISO-Control → trailing WS → repeated edges → blank-line collapse）。Lineage 由
`source_chunk.normalization_policy_version` + `document_extracted_content.normalization_policy_version`
承載（V34 migration，historical rows backfill 為 v1-current；chunking 與 normalization 為正交維度，不得重用
`chunk_policy_version` 窗口）；`SourceChunkRepository.findDocumentIdsWithStaleNormalizationPolicy`
為 executable stale hook，upgrade 唯一路徑為既有 re-extraction（bytes + version 同一 transaction 原子重寫，
failure path 刪除兩側不留 mixed state；rollback 亦需 re-extraction）。`ExtractionResponse.normalizationPolicyVersion`
與 `SourceChunk` read model 經 REST 暴露 current 版本（operator-safe metadata，無 path/secret）。
`source.NormalizationPolicyV2SelectedCfStripTest`、`source.NormalizationPolicyRegistryTest`、
`source.NormalizationPolicyNormalizerTest`（unit tier）持有 strip/keep/BOM-contextual/registry fail-fast 與
production-normalizer matching 恢復；`source.NormalizationPolicyExtractionIntegrationTest`（integration tier）
持有 extraction 蓋章、V1-stale → re-extraction upgrade、FTS clean-query matching、locator CURRENT/404、
failure 無錯配；historical backfill 由 `persistence.HistoricalUpgradeMatrixIntegrationTest` 與
`persistence.HistoricalUpgradeSmokeIntegrationTest` 持有。

受影響測試與完整 gate：

```bash
mvn -Dtest='SourceChunkerTest,FlatTextStructureSegmenterTest,HeadingAnchoredChunkingPolicyTest,ChunkingPolicyRegistryTest,ParsedDocumentTest' test -Pfast
mvn -Dtest='TikaDocumentParserIntegrationTest,SourceChunkIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Source Chunk citation locator 測試責任（#293）

`source.SourceChunkLocatorService` 是 cited Source Chunk 的 read-only navigation boundary：locator 只能由 canonical authority snapshot（`SourceSearchAuthorityRepository` + `SourceSearchEligibilityPolicy`，與 retrieval revalidation 同一 eligibility 契約）產生，永不參與 citation identity、dedupe、ranking 或 authority；`source.ChunkCurrentness`（`CURRENT`/`NOT_CURRENT` + 重用 `rag.AuthorityRejectionReason` reason code）表達檢視當下的 currentness。`source.SourceLocator` 為 forward-compatible contract（未來 layout-aware parser 可加 structural block id / bounding region；Tika 無 bounding box 時保持空值，不偽造 precision）。Citation identity（`SOURCE_CHUNK:<id>`）不變。

Public 投影：`GET /api/v1/source-chunks/{chunkId}/locator`（既有 `SourceChunkController` 的 adapter-only 新增）與 `web.SourceLocatorResponse` 只含 safe 導航欄位與 bounded authoritative preview（≤1,600 code points + truncated flag）；**absolute path、`file://`、archive/SQLite/Graph internals、ArcadeDB RID、raw parser metadata、exception detail 一律不出現**。`NOT_CURRENT` 時不暴露任何內容（fail-closed），只回 chunk row 的誠實導航 metadata + typed reason；`unknown`/`other-workspace`/`DELETED document`/重新抽取後消失的 chunkId 皆為同一 safe `404 SOURCE_CHUNK_NOT_FOUND`（不洩漏存在性）。Inspector 完全 read-only（row counts 驗證），不 re-extract/re-chunk/rebuild。

`source.SourceChunkLocatorServiceTest`（unit tier）持有 currentness 判定、preview bound、not-current 的 no-content 語意與 404/active-workspace typed failures。`web.SourceLocatorApiTest`（integration tier）持有 REST 投影契約與負向 leak 斷言。`source.SourceChunkLocatorIntegrationTest`（integration tier，真 SQLite）持有 current/ineligible/deleted/cross-workspace/unknown/re-extraction drift 與 read-only row counts。Browser：`ask-ui.js` 的 SOURCE citation 提供 safe locate button（`data-chunk-id`），`source-chunk-inspector-ui.js` 事件委託開啟 inspector；`src/test/js/source-chunk-inspector-ui.test.mjs`（Node 內建 runner，PR Fast job）持有 safe text rendering（無 innerHTML）、not-current/404 語意、repeated open 清除 stale previous locator（含 error/network）、靜態禁令（無 POST/mutation/extract、無 file://、無 raw internals 字樣）；`ask-ui.test.mjs` 同步回歸 citation button 契約。

受影響測試與完整 gate：

```bash
node --test src/test/js/source-chunk-inspector-ui.test.mjs
node --test src/test/js/ask-ui.test.mjs
mvn -Dtest='SourceChunkLocatorServiceTest' test -Pfast
mvn -Dtest='SourceChunkLocatorIntegrationTest,SourceLocatorApiTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Retrieval Inspector 測試責任（#292）

Read-only Retrieval Inspector 是**觀察器，不是第二套 retrieval engine**：`rag.RetrievalInspectorService` 重用 production retrieval boundary（`RetrievalService.retrieve(request, collector)` 的 optional collector overload），Ask path 傳 null collector、行為零改變；Inspector 永不呼叫 Answer provider、不 rebuild/repair、不寫 canonical state。觀察到的 final evidence order 與 production Ask handoff **by construction 一致**（同一 execution）。

Authority rejection 的 typed taxonomy：lexical/vector 的 `CandidateAuthorityRevalidator` 改為 typed outcome（`rag.RevalidationOutcome` / `rag.PublicationOutcome` + `rag.AuthorityRejectionReason`：`WORKSPACE_MISMATCH`/`IDENTITY_MISMATCH`/`AUTHORITY_MISSING`/`STALE_REVISION`/`INELIGIBLE`），由明確的 canonical 比較點產生、不從 exception message 推論；graph rejections 重用既有 `GraphEvidenceRejectionReason`，graph drift 重用 `GraphProjectionFailureType.publicCode()`。

Public 投影安全：`web.RetrievalInspectorController`（`GET /api/v1/retrieval/inspect?question&mode`，adapter-only）與 `web.RetrievalInspectionResponse` 只含 canonical identity、modality-local ordinal、typed outcome、disposition/reason code 與 budget counts；**raw score、RRF score、exception detail、graph/vector detail 文字、RID、snapshot token、fingerprint、path 一律不出現**（`RetrievalInspectorApiTest` 以負向斷言鎖定，含 ArcadeDB RID 格式 regex）。無 ranking slider、無 mutation endpoint、不呼叫 ask。

`rag.RetrievalInspectorServiceTest`（unit tier）持有 trace/collector 組裝、policy version（僅 FUSED）、typed degradation mapping（degradedFallback→DEGRADED、unavailable→UNAVAILABLE、disabled、candidates presence）、report invariant 的正向與拒絕路徑（final evidence 與倖存 selection 數不一致即 fail-fast），以及 terminal/handoff drift-drop（SELECTED 後被 REJECTED）的 report 可觀察性。`web.RetrievalInspectorApiTest`（integration tier）持有 REST 投影契約（mode 驗證、safe DTO、error mapping）。`rag.RetrievalInspectorIntegrationTest`（integration tier，真 FTS + 真 embedding readiness fixture + 真 ArcadeDB lifecycle）持有七種 public mode 的 representative cases：WIKI_ONLY/SOURCE_ONLY/HYBRID_FTS（lexical candidates、vault-drift INELIGIBLE rejection、final evidence）、SEMANTIC_WIKI/SEMANTIC_SOURCE/HYBRID_VECTOR（embedding-backed candidates、disabled graph）、HYBRID_GRAPH（graph channel、fusedOrder、policy version）、graph disabled（typed DISABLED/UNAVAILABLE + lexical baseline 保留）、**production 一致性**（inspect final == production retrieve 順序）、repeated determinism 與 inspect 前後 canonical row counts 不變。`src/test/js/retrieval-inspector-ui.test.mjs`（Node 內建 runner，PR Fast job）持有 Browser 契約：safe text rendering、typed degradation notice（非 failure）、repeated inspection 清除 stale previous trace、error/network 後不保留舊結果、靜態禁令（無 ask endpoint、無 POST/mutation、無 slider、無 raw score/similarity/fingerprint 字樣、無 innerHTML/localStorage/eval）。

受影響測試與完整 gate：

```bash
node --test src/test/js/retrieval-inspector-ui.test.mjs
mvn -Dtest='RetrievalInspectorServiceTest' test -Pfast
mvn -Dtest='RetrievalInspectorApiTest,RetrievalInspectorIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Retrieval Inspector final evidence 來源投影測試責任（#484）

`RetrievalInspectionReport.FinalEvidence` 在既有 `ordinal + identity`（authority 不變）之外，攜帶 privacy-safe inspection-time 來源投影：`kind`（`WIKI`／`SOURCE_CHUNK`）、導覽識別字（`sourceChunkId`／`knowledgeId`）、safe `displayLabel`（來源文件名稱／Wiki 標題，永不含 path／content／hash／ranking input）、`currentness`（僅 `CURRENT`；final evidence 只收 terminal guards 倖存者，屬檢視當下狀態，導覽時 freshness 一律由 canonical locator／read flow 重驗）。未知 `kind`／非 `CURRENT` 即 fail-fast；2-arg 相容建構子保留給歷史 report。`RetrievalInspectorService` 只從已 authority-validated 的 `EvidenceItem` 投影（documentName＋chunkNo／title），不新增 retrieval／fusion／authority／currentness 規則；`web.RetrievalInspectionResponse.FinalEvidence`（`NON_NULL`）經共用 `RetrievalInspectionMapper` 同步投影，REST／MCP 同 mapper、無第二套 authority。

Browser（`retrieval-inspector-ui.js`）：final evidence 不再是純文字 `li`，而是 kind 標示＋safe 來源標示＋currentness＋導覽控制——SOURCE 經共用 `inspectSourceChunk` renderer 開啟既有 `#/inspect` 來源片段檢視（同 endpoint、同 fail-closed typed states；新檢視先清 locator panel），WIKI 以原生 anchor 前往既有唯讀 `#/wiki`；無可用導覽識別字時維持純文字、不偽造目標；全 `textContent`、零 `innerHTML`；`workspace-changed` 照舊清空（含富化後投影）。

`rag.RetrievalInspectorServiceTest`（unit tier）持有富化投影組裝（雙語料 kind／ids／label／CURRENT）、相容建構子與 kind／currentness fail-fast。`web.RetrievalInspectorApiTest`（integration tier）持有 REST 投影契約（含 `sourceChunkId` 缺席語意）與新欄位 privacy 負向斷言（無 content／hash／revision／score／path key、無絕對路徑／endpoint／secret 字樣）。`web.SourceLocatorApiTest`（integration tier）持有 malformed／out-of-range chunkId fail-closed（`NOT_FOUND`／`SOURCE_CHUNK_NOT_FOUND`，不 dispatch）。`rag.RetrievalInspectorIntegrationTest`（integration tier，真 FTS）持有 current revision（SOURCE_ONLY 富化投影）、wiki stale sibling 排除＋倖存者投影、SUPERSEDED 排除＋locator `404` fail-closed、settled drift 永不投影為 CURRENT、cross-workspace（locator `404`＋inspection 不洩漏 foreign identity）。`src/test/js/retrieval-inspector-ui.test.mjs`（Node 內建 runner，PR Fast job）持有富化 render、導覽控制、click-through 開啟 canonical locator panel、新檢視清除 locator panel、workspace 切換清除、fail-closed 純文字；`src/test/js/source-chunk-inspector-ui.test.mjs` 持有 `clearSourceChunkInspector` 語意。

受影響測試與完整 gate：

```bash
node --test src/test/js/retrieval-inspector-ui.test.mjs src/test/js/source-chunk-inspector-ui.test.mjs
mvn -Dtest='RetrievalInspectorServiceTest' test -Pfast
mvn -Dtest='RetrievalInspectorApiTest,SourceLocatorApiTest,RetrievalInspectorIntegrationTest,SourceChunkLocatorIntegrationTest,SourceChunkLocatorServiceTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Answer Context Compaction evaluation 測試責任（#308）

`ai.answer.AnswerContextCompactionEvaluationTest`（unit tier）持有 Answer Context
Compaction 的 provider-free evaluation gate：以 versioned corpus
（`ai.answer.AnswerContextCompactionCorpusV1`，`answer-context-compaction-corpus-v1`，14
cases：single-fact、multi-evidence、cross-document、long-prose、tail-fact、large-table、
source-code、cjk、mixed-language、conflicting-evidence、single-supporting-sentence、
graph-added-evidence、stale-not-current-negative、already-short）驅動 production baseline
（`AnswerContextAssembler` + `AnswerContextBudget.DEFAULT` 的 deterministic truncation）與
deterministic/內容感知壓縮候選（`ai.answer.AnswerContextCompactionCandidates`：
head-tail-window、sentence-skeleton），寫出
`target/quality-reports/answer-context-compaction-evaluation-v1.{json,md}`（Jackson 真實
JSON 序列化 + Markdown 表；含 per-case reduction/retention/overhead 與 per-query regression
list，git-ignored runtime evidence）。量測語意：reduction 與 retention 以 post-assembly 的
baseline context 為分母（欄位 `baseline cp`），baseline 行的 overhead 為 `n/a`（不量測）；
`maxTotalCodePoints` 的總預算互動未由 corpus 施壓，屬如實記錄的未測互動；
stale-not-current-negative 的「拒絕者不得復活」由骨架繼承結構性強制（corpus 不持有
not-current 標記），其量測事實僅覆蓋 current item 內容保留。

候選契約：block 骨架（citationId、authorityIdentity、order、provenance、canonical
contentHash）自 baseline 繼承，content 往返原始 evidence items 重新投影（僅壓縮 baseline 無法
恢復 baseline 已截斷的 tail 事實）；structured（table/code）與 short content 的安全動作是
policy NO-OP，可能超過 per-item budget 並以負 reduction 如實記錄（不隱藏、不補位）。
Supporting-fact retention 以 corpus 宣告的精確子字串量測。

Hard gates：invariants（citationId／authorityIdentity／contentHash／provenance/kind 恆等、
無空白 blocks、projected identities ⊆ baseline、insufficient-evidence 語意）對全部 case 恆
為空；mandatory cases（tail-fact、large-table、source-code、cjk、conflicting-evidence、
stale-not-current-negative、already-short）的 retention floor 1.0 對每個 candidate 硬性成立；
regression 逐 case 顯示（不得只以 aggregate average 呈現）。非 mandatory 的品質 regression
（long-prose、single-supporting-sentence 的 middle-of-prose 事實遺失）是**記錄的證據**而非
gate 失敗——NO-OP-if-unsafe 是合法候選結果，中段事實遺失證明無差別套用不安全。

量測（#308 初版）：baseline 截斷在 tail-fact、large-table、source-code、cjk 四個 mandatory
cases 丟失 tail 區 correctness-critical 內容（retention 0）；兩個 candidate 在全部 mandatory
cases retention 1.0；sentence-skeleton 在 tail-fact（reduction 0.954）與 cjk（0.983）同時達成
correctness 與高 reduction；structured NO-OP 在 large-table 的 provider input 擴張
（reduction -1.172）與 source-code（-0.022）如實記錄；middle-of-prose cases（long-prose、
single-supporting-sentence）上 candidates 低於 baseline（真實 regression，逐 case 顯示）；
compaction overhead ≤ 2.5 ms（baseline 行為 n/a）。Provider token 與 end-to-end latency
**不由本 gate 量測**
（provider-free 為前提，code points 與 token 是不同單位）。

決策（#308）：**CONDITIONAL GO（範圍窄）**——tail-loaded/structured 情境的 deterministic
candidates 證明 correctness-safe 且 skeleton 具顯著 reduction；middle-loaded prose 證明不
安全；安全的 applicability 判定器尚未存在，不得以「量測起來省 token」代替。後續 architecture
issue 必須先建立可判定的 applicability 邊界（或由上層明確 opt-in 的 per-request policy）並
完成 provider-dependent token/latency benchmark，才可考慮
`EvidenceContextProjector`/`AnswerContextCompactionPolicy`；production default
（`AnswerContextAssembler`）不變，本 Issue 無 production 變更。重跑命令：
`mvn test -Dtest=AnswerContextCompactionEvaluationTest -Pfast`。

受影響測試與完整 gate：

```bash
mvn -Dtest='AnswerContextCompactionEvaluationTest' test -Pfast
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Evidence Context Projection 測試責任（#309）

`ai.answer.EvidenceContextProjector` / `ai.answer.EvidenceContextProjectorService` 是唯一的
production context packing path（ADR 0013）：`AnswerContextAssembler` 先組 bounded baseline
（canonical identity/citation/provenance/hash 權威，不改），再由 active versioned
`AnswerContextCompactionPolicy` 對 baseline 做 deterministic 投影。Ask path
（`ai.ask.AskService`）注入 `EvidenceContextProjector`（單一 call site），REST/Ask DTO 零變更。

`ai.answer.AnswerContextCompactionPolicyRegistryTest`（unit tier）持有 policy registry
契約：unknown version fail-fast、duplicate version 拒絕、blank version 拒絕、active
resolution。`ai.answer.ContextPolicyV1CurrentTest`（unit tier）以 #308 corpus 全 14 cases
鎖定 production default `context-policy-v1-current` 為 baseline 的 identity projection
（逐 block byte-equivalent）且 kinds 只能是 `VERBATIM`/`TRUNCATED`（永不 `EXTRACTIVE`/
`NO_OP`）。`ai.answer.EvidenceContextProjectorServiceTest`（unit tier）持有 projector
邊界：identity projection 恆等 + 完整 typed metadata（policyVersion/counts/code points/
reduction）、同輸入同輸出的 determinism、hostile policy 的 fail-closed（identity drift、
多餘 block、budget 擴張 `PROJECTION_LIMIT_EXCEEDED`、謊報 truncation flag、null
projection、blank version、policy runtime fault 全部 typed fallback）、fallback 一律回到
bounded baseline（`fallbackUsed` + typed `ContextProjectionFailureType`，不得 silently
unbounded），以及 explicit-policy overload 的 `EXTRACTIVE` 投影（壓縮不擴張、hash 恆等、
reduction 誠實）。`ai.ask.AskServiceTest` 以 production projector 建構並維持 16 條 Ask
orchestration 回歸（citation validation、typed retrieval/provider failure、budget、
determinism）；`AskApiContractTest`/`AskApiIntegrationTest` 維持 REST 契約零變更回歸。

受影響測試與完整 gate：

```bash
mvn -Dtest='AnswerContextCompactionPolicyRegistryTest,ContextPolicyV1CurrentTest,EvidenceContextProjectorServiceTest,AskServiceTest' test -Pfast
mvn -Dtest='AnswerContextCompactionEvaluationTest' test -Pfast
mvn -Dtest='AskApiContractTest' test -Pfast
mvn -Dtest='AskApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Ask Context Observability 測試責任（#310）

`ai.answer.AnswerContextDiagnostics` 是單次 Ask request-scoped 的 application-owned safe
aggregate；`ai.ask.AskService` 在 retrieval、bounded baseline、versioned projection 與
answer-provider outcome 邊界建立它，`AskApiResponse` 只投影允許公開的欄位。Diagnostics
不得持久化完整 `AnswerContext`、prompt、provider payload 或 exception，也不得改變
retrieval ranking、citation authority、context budget 或 compaction policy。

固定的 lifecycle 語意如下：`retrievedEvidenceCount` 取 authoritative
`EvidenceBundle.searchedCandidateCount()`；`admittedEvidenceCount` 取 final evidence
items；`answerContextBlockCount` 取 projected `AnswerContext` blocks。`originalCodePoints`、
`packedCodePoints` 與 `projectedCodePoints` 都是 application context 的 Unicode code-point
measurement，與 provider 回報的 input/output/total tokens 完全分離。`packedCodePoints` 是
projection 前的 bounded baseline；`truncated` 是 baseline truncation，`compacted` 只表示
projection 後 code points 低於 baseline；`reductionRatio` 使用 original 作為分母，空 context
固定為有限的 `0.0`。

Provider usage 使用 typed status：未進行 provider call 為 `NOT_ATTEMPTED`，有至少一個
verified counter 為 `AVAILABLE`，provider call 沒有可用 usage 為 `UNAVAILABLE`；缺失的
counter 維持 `null`，不可轉成 `0`。Projection policy version、kind distribution、fallback
failure 與 latency 只保留 bounded typed metadata。REST 與 Browser 必須沿用 allowlist、
enum 與 text-node redaction；不能輸出 raw evidence、prompt、absolute path、hash、token、
provider payload、exception 或 ArcadeDB RID。Retrieval Inspector 仍是 read-only observer，
不得為取得 diagnostics 呼叫 Answer provider。

`ai.ask.AskServiceTest` 覆蓋 normal Ask、CJK code-point、truncation、compaction metadata、
available/unavailable/not-attempted usage、provider/null-result failure、retrieval failure、
repeated-request state isolation、REST projection 與 no-provider-call。`AskApiContractTest`
與 `AskApiIntegrationTest` 覆蓋 public DTO/JSON 的 lifecycle fields、nullable counters、
hostile policy/RID/path/hash redaction；`src/test/js/ask-ui.test.mjs` 覆蓋 safe text rendering、
enum/number validation、stale payload isolation 與 provider diagnostics display。Context
projection 的 baseline truncation metadata 必須與 `AnswerContext.usage().truncated()` 一致，
不接受 caller 謊報。

受影響測試與完整 gate：

```bash
node --test src/test/js/ask-ui.test.mjs
node --test src/test/js/retrieval-inspector-ui.test.mjs
mvn -Dtest='AskServiceTest,AskApiContractTest' test -Pfast
mvn -Dtest='AskApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Spring integration context 邊界

純 Java 邏輯不得為取得 dependency injection 而預設使用 `@SpringBootTest`；包括 projector、
policy、validator、mapper、comparator、budget、fingerprint、snippet helper 與 value-object
rules——這些屬 `unit` tier，plain JUnit + 直接建構即可。僅在需要 Spring wiring、SQLite/FTS5、
Flyway、jOOQ、REST、transaction 或 filesystem integration 時使用 integration context。

新 integration test 優先使用既有 shared integration-test annotation/base infrastructure
（如 `testsupport.IsolatedIntegrationTest` 及其 composed annotations），不自行創造不同的
context signature；確有隔離需求（不同 property set、external backend 等）時，PR body 必須
說明理由與對 context cache／test isolation 的影響。Shared context、SQLite cleanup 與 reset
strategy 必須維持測試隔離：新增 persistent table 時同步檢查 reset hook 與
`DatabaseCleanupPolicy` completeness guard。

## 量測與 Java 版本規範

* 專案 runtime/build 的 canonical Java 是 21；正式 performance/timing before/after 比較應
  盡量使用 Java 21、相近 test inventory 與相同 command。
* 不同 Java 版本、runner、dependency-cache 狀態或 command 的結果只能作方向性 evidence，
  不得宣稱單一優化造成差異；量測結果不是固定 SLA，報告應記錄環境、command、inventory 與
  變異限制（evaluation report convention 見上節）。
* Wall-clock benchmark 只能作 supplemental observation；timing threshold 不得作為唯一
  acceptance criterion（見 Bounded vector scalability evidence 節的對應語意）。

## Second-stage reranking evaluation 測試責任（#316）

`rag.RerankEvaluationIntegrationTest`（integration tier）持有 second-stage reranking 的
provider-free evaluation gate（corpus `rag.RerankEvaluationCorpusV1`，
`rerank-evaluation-corpus-v1`，15 queries：zh-natural、zh-mixed-tech、exact error code
（ORA-12899 類）、class token（NoSuchMethodError）、package token（jakarta.persistence）、
property token（busy_timeout）、semantic paraphrase、exact-vs-semantic 競爭、
multi-relevant、noise-high-similarity、graph-added、cross-modality（Wiki + SourceChunk）、
stale/foreign negative、already-good、mixed content；late-relevant ranking
由 exact-token 與 cross-modality queries 的 baseline rank > 1 情境涵蓋）。Baseline 是
current production deterministic ranking（`GraphRetrievalQualityFixture` 的
production-equivalent pipeline：真實 FTS cjk-bigram-v1、deterministic concept embeddings、
真實 ArcadeDB projection traversal/admission、`fusion-rrf-v2-graph-damped` 融合，k=8）；
candidates 是 evaluation-only deterministic 策略（`rag.SecondStageRerankPolicies`：
`rerank-v1-exact-anchor` 技術 token 與 title/heading 錨點加權、
`rerank-v1-coverage-blend` 覆蓋率與 baseline rank 混合；純 Java 字串/集合運算，tie-break
回 baseline 順序，只 reorder 已 qualification 的 bundle items）。報告寫出
`target/quality-reports/rerank-evaluation-v1.{json,md}`（Jackson JSON + Markdown，含
branch/HEAD、git-ignored）。

Blocking correctness gates（逐 rerank policy 套用，violation 標明 policy）：identity set
完全保留（rerank 只 reorder 已 qualification 的 bundle items，不得復活、丟棄或重識別
evidence）、forbidden identities（stale hash、deleted legacy chunk、外部 workspace）不得
出現、EXACT_TOKEN query 的 reranked MRR 不得低於 baseline（exact technical-token
protection；強於 aggregate gate）、graph-added 的 rank-retention gate（baseline 窗口含
graph-only relevant 時 rerank 不得使其劣化）、already-good baseline 不得退化、determinism
由二次執行的 reranked order 相等推導（不是 hardcoded flag）、per-query regression 逐條
記錄（不得只以 aggregate 呈現）。Relevant identity 落在 baseline fused window 外是
candidate-generation 訊號，記錄為 corpus window observation（不是 rerank correctness
gate）：本 corpus 量測 second-stage reordering，candidate-generation 與 graph-added
discovery 的 reachability 由 #272/#280 corpora 持有。Safety-negative query 以 1.0 計入
mean（與 #272/#280 benchmark contract 相同，observation 記錄此 convention）。
CONDITIONAL-GO 門檻 +0.05 mean MRR 是 corpus-scale heuristic（14+ query 規模下約三次
one-rank 改善的等效值），deterministic 且僅對本 corpus 有效，不得解讀為 universal claim。

量測（#316）：NO_RERANK mean MRR 0.6451、`rerank-v1-exact-anchor` 0.8833（per-query 零
regression；exact-token class 0.1667～0.3333 → 0.25～1.0；property-token 由窗口外
observation 如實記錄）、`rerank-v1-coverage-blend` 0.7444；rerank overhead scoped 到
rerank call 本身（exact-anchor 6.7ms／coverage-blend 3.2ms per 全 corpus run；retrieval
time 分開記錄）；無 model artifact、offline；correctness violations 為零。Local
cross-encoder candidate 為 **feasibility NO-GO**（本 evaluation 不引入 local model
runtime dependency；CI 保持 deterministic/provider-free；重評價需 dedicated adoption issue
先證明 dependency、license、memory 與 reproducibility 約束）。決策：**CONDITIONAL GO
（範圍窄）**——deterministic second-stage ordering 有 reproducible 增益且零 correctness
regression，但 production adoption 必須另開 issue 定義 typed policy boundary（作用點在
EvidenceBundle qualification 後、context packing 前）、exact-token protection gate、typed
routing/no-op 語意、代表性 query 分佈確認與 versioned policy；adoption 改變 final Evidence
order 後，#308 的 compaction benchmark 需以新 baseline 重新確認。本 Issue 無 production
變更、不新增 public retrieval mode、不新增 evidence/retrieval_generation persistence。重跑
命令：`mvn test -Dtest=RerankEvaluationIntegrationTest -Pintegration`。

## Historical installed-state upgrade matrix 測試責任（#322）

`persistence.HistoricalUpgradeMatrixIntegrationTest`（integration tier）持有 historical
SQLite installed-state upgrade gate：以 **repository-owned synthetic populated fixtures**
（`persistence.HistoricalUpgradeFixtures`——reviewable raw SQL setup，絕非 binary snapshot、
絕非真實使用者資料；Flyway migrations 仍是唯一 executable schema authority）在 baseline
版本真實執行 Flyway migration chain 至 populated baseline，插入代表性 canonical/domain
資料後以真實 migration chain 升到 latest schema。Representative semantic boundaries（依
migration 語意轉折點，非 O(N²) 全排列）：**V18**（pre-CJK projection era，V19 recreate
FTS + V20～V29 全鏈）、**V24**（pre-embedding generation ledger，V25～V27）、**V27**
（pre-Graph lifecycle，V28）、**V28**（pre-versioned ChunkingPolicy backfill，V29）。
V34（normalization policy version columns）無獨立 baseline——所有既有 boundaries 升級後皆須滿足
V34 backfill 語意（全部歷史 rows 為 `normalization-policy-v1-current`，不得假裝 V2 current）。
不宣稱 oldest-supported support window（目前無正式 released baseline 政策）。

Gates（每個 boundary）：canonical data preservation 以 application-owned stable identity
+ canonical field manifest 驗證（workspace/setting/document/extracted content/source chunk/
processing job/log/analysis/candidate/proposal/wiki draft/publish operation/knowledge page；
derived row order、vendor ids、RID、transient timestamps 一律不是 equality authority）；
workspace isolation（外部 workspace 文件不洩漏）、soft-delete/status/provenance 語意不因
backfill drift；derived projections 不 fake-current——FTS 由 V19 recreate 後 identity 清空
（deterministic rebuild 訊號）且 sync/rebuild state 的 projection_version backfill 為
`cjk-bigram-v1`、embedding readiness 的歷史 READY row 保留為 legacy baseline 但無 invented
operation history/snapshot token（target/applied generation = 0）、graph lifecycle 不得因
migration 發明 READY row、V29 把全部歷史 chunks backfill 為 `chunk-policy-v1-current`（無
silent 混用，stale-policy hook 回空）、V34 把全部歷史 `source_chunk`/`document_extracted_content`
rows backfill 為 `normalization-policy-v1-current`（production V2 default 下 honest stale，
stale-normalization hook 非空；不得 fake-current）；repeated migrate idempotent（第二次 migrate
`migrationsExecuted = 0` 且 manifest byte-identical，destructive backfill 不得重跑）。Application-level readers 對非空 historical states 也有 gate：V24 的 legacy READY
readiness row 經 production `EmbeddingProjectionReadinessRepository` 讀出後 target/applied
generation 為 0 且無 snapshot token（invented history 禁令的 application-level 證明）。V28
的 READY lifecycle row 是 SQLite 歷史 state（schema gate 保留其語意）；「provider projection
不存在時不得 fake READY」的 application-level 防護由 smoke 的 `readiness()` NOT_READY gate
（空 lifecycle）與 ADR 0010 的 canonical fingerprint revalidation contract 持有；fixture
的 vault Markdown 與 canonical hashes 自洽（canonical content read 不 fail closed），
health 的 corpus 語意為 corpus-pinned 斷言。
`persistence.HistoricalUpgradeSmokeIntegrationTest`（integration tier、
`@DynamicPropertySource` 綁定 fixture DB）以 latest application boundary 對最高風險的 V18
boundary 做 open/read smoke：workspace 可安全 open、document/source chunk/published wiki
canonical reads 可用、chunk-policy hook 回空、normalization rows 為 v1 baseline 且在 V2 default 下
honest stale（stale-normalization hook 非空直到 re-extraction）、FTS 空 projection 查詢不炸且
`GET /api/v1/search/index/health` 回 `REBUILD_REQUIRED`（不 fake healthy）、embedding
readiness 不得被發明、graph readiness 不得宣稱 READY（直到 explicit rebuild）、startup
Flyway no-op + 二次 migrate no-op。

Challenge cases 已內建為 gates：populated rows 通過全部 intermediate migrations（migration
chain 真跑，不載入 latest schema 跳過）；新 constraint 對 populated data 的相容性由
population+migration 成功證明；backfill 語意由 manifest+projection 斷言鎖定；無 binary
fixture（不會 fixture/migration 漂移）；timestamps/RID 不進 equality（假失敗防護）；idempotent
二次斷言防 destructive backfill 重跑。

受影響測試與完整 gate：

```bash
mvn -Dtest='HistoricalUpgradeMatrixIntegrationTest,HistoricalUpgradeSmokeIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Provider egress transparency 測試責任（#323）

`ai.provider.ProviderEndpointSecurityPolicy.classify`（#281 transport policy 的延伸，不另造
第二套 endpoint-security 邏輯）持有 destination classification 語意（unit tier）：loopback
http/https 一律 `LOCAL_LOOPBACK`（host 為準，hostname 前綴 localhost 不是 loopback）、remote
https 為 `REMOTE_SECURE`、remote http 僅在 explicit opt-in 時為
`REMOTE_INSECURE_OPT_IN`、無 opt-in 的 remote http 與 malformed/userinfo/query/fragment
endpoint 一律 `UNAVAILABLE_OR_INVALID`（disclosure 不得與 transport policy 不一致）。
`ai.provider.ProviderEgressServiceTest`（unit tier）持有 descriptor 邊界：disabled provider
為 `DISABLED` 且無任何 egress category、Answer 與 Embedding 的 data-category disclosure
各自準確（answer：question text／admitted evidence-derived context representation／
instruction context／generation settings／provider response metadata；embedding：僅 selected
input representation）、policy-invalid config 不宣稱任何 data category、descriptor 絕不含
API key／raw endpoint／secret-bearing URL／path；URL-like/path-like/multi-line 的
display 欄位值視為 operator 誤配置並丟棄；mixed Answer/Embedding destination（case 6）
各 descriptor 分別表述，UI headline 以最嚴重 destination 呈現。

`system.SystemStatusControllerTest`（integration tier，adapter slice）持有
`GET /api/v1/system/ai-provider-egress` 的 REST 契約：allowlisted 欄位（purpose/
destinationClass/providerType/modelDisplayName/egressCategories）、disabled 時 nullable
metadata、negative leak 斷言（無 http/key/token/path/baseUrl）與 service failure 的 typed
error 不含 exception/raw detail。`system.ProviderEgressIntegrationTest`（full context，
integration tier）以 real `ProviderEgressService` + real configuration 驗證 wiring（default
config 兩個 boundary 皆 `DISABLED` 且無任何 provider 細節）。Execution-bound 的「本次是否
實際呼叫 provider」由 #310 的 `ProviderUsageStatus`（`NOT_ATTEMPTED`／`AVAILABLE`／
`UNAVAILABLE`）持有，configuration-level descriptor（本 contract）與 execution-level 事實
分開呈現；configuration-level disclosure 不得偽裝成 execution 事實，provider tokens
unavailable 維持 null/typed semantics。Browser：`ask-ui.test.mjs`（Node 內建 runner，PR
Fast job）持有 egress indicator 契約——local／remote secure／remote insecure opt-in／
disabled 的 label 與 class（不只顏色；insecure 以雙倍邊框+警示記號醒目）、detail 只渲染
safe text（無 endpoint/credential）、disclosure 不可得時顯示可見警告且永不擋 Ask（#766）、每次 submit 後
refresh（provider 切換後不保留 stale destination）、UI 模組的唯一非 ask endpoint 僅限
read-only `system/ai-provider-egress`。

受影響測試與完整 gate：

```bash
node --test src/test/js/ask-ui.test.mjs
mvn -Dtest='ProviderEndpointSecurityPolicyTest,ProviderEgressServiceTest' test -Pfast
mvn -Dtest='SystemStatusControllerTest,ProviderEgressIntegrationTest,AskApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Second-stage rerank production adoption 測試責任（#326）

`rag.SecondStageRerankPolicy`（versioned、deterministic、provider-neutral）為 production
second-stage rerank boundary：policy 只 reorder 已完成 authority/currentness qualification 的
canonical evidence（`RerankResult` 為 ordered view；identity set/citation/content hash/
provenance 不可變），不得執行 retrieval/traversal/authority read/provider call，不得接收
vendor id/RID/raw score；`RerankStatus`（`APPLIED`／`NO_OP_INSUFFICIENT_CANDIDATES`／
`NO_OP_UNSUPPORTED_SHAPE`）與 `RerankNoOpReason` 是 typed applicability/no-op 語意。production
policies：`rerank-policy-v1-noop`（rollback target）與 `rerank-policy-v1-exact-anchor`
（#316 winner 的 production 化；exact technical-token/title 錨點主導、CJK bigram 次之、
plain coverage 最後、tie-break 回 application-owned baseline 順序；policy 自身的 identity-set
honesty gate + executor 的 invariant revalidation 雙層防護——policy 輸出改變 identity set 或
runtime fault 時 deterministic fallback 回 baseline order 並 typed no-op）。
`rag.SecondStageRerankService`（execution boundary）對每次 policy 輸出重新驗證 blocking
invariants（identity set 完全相同、無復活/丟棄/重識別），`rag.SecondStageRerankPolicyRegistry`
（`km.rag.rerank.policy-version`，env `KM_RAG_RERANK_POLICY_VERSION`）unknown/duplicate/blank
fail fast；rollback 即切回 noop version，不需重建任何 projection。

`rag.SecondStageRerankServiceTest`（unit tier）持有 executor 邊界：noop rollback target、
typed no-op、exact-anchor reorder 與 identity invariants、hostile policy/runtime fault 的
typed fallback、registry fail-fast。`rag.RerankPolicyWiringIntegrationTest`（full context）
驗證 production default wiring（adopted `rerank-policy-v1-exact-anchor` + noop rollback target
保持註冊）。`rag.RerankEvaluationIntegrationTest` 擴充 production-policy adoption regression：
production boundary（registry + executor）以 #316 corpus 重跑 production retrieval output，
blocking gates（identity/forbidden/graph rank retention/exact-token protection/determinism）對
production policy 成立（production run 的 graph-added gate 與 parity gate 皆為 enforced
violation；本 corpus 的 graph-added identity 在 baseline window 外由 corpus window
observation 如實記錄，discovery reachability 由 #280 持有），且 production ordering 與 #316
evaluation winner **逐 query 完全一致**（parity gate）。`ai.answer.AnswerContextCompactionRebaselineTest`（unit tier）為 #308
re-baseline gate：reranked packing order 對每個 corpus case 的 supporting-fact retention 不得
低於 no-rerank baseline（per-case no-regression；#308 mandatory floors 由 compaction-candidate
gate 本身持有，assembler 截斷語意不因 adoption 改變），且 rerank 只改 order 不改 per-block
identity/hash/provenance/content 語意。

Execution metadata：`AskExecutionMetadata`/`AskApiResponse.ExecutionMetadata` 的 additive
typed 欄位（`rerankPolicyVersion`／`rerankStatus`／`rerankNoOpReason`；APPLIED 無 no-op
reason、no-op 必帶 reason、version 為 safe identifier、provider outcome immutable copy 保留
rerank metadata）；`ai.ask.AskService` 的 Ask path 在 authority/currentness qualification 後
、context packing 前套用 active policy（retrieval 側 terminal/handoff currentness guard 仍是
該 consumption window 的權威——rerank 是純 in-memory reorder，不新增 window gap、無 silent
backfill 可能）。無 new public retrieval mode、無 raw-score blending、無 cross-encoder/
remote reranker、無 Browser slider；`context-policy-v1-current` baseline 語意不變，
`EXTRACTIVE` compaction 未被啟用。量測（#326 adoption）：#316 production parity 0.8833 mean
MRR（與 evaluation winner 逐 query 一致）、#308 re-baseline per-case 零 regression、
exact-anchor overhead 為純 Java 運算（量測 ~4–7ms/corpus run）、zero model artifact。

受影響測試與完整 gate：

```bash
mvn -Dtest='SecondStageRerankServiceTest' test -Pfast
mvn -Dtest='RerankPolicyWiringIntegrationTest,RerankEvaluationIntegrationTest' test -Pintegration
mvn -Dtest='AnswerContextCompactionRebaselineTest,AskServiceTest' test -Pfast
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Read-only local MCP adapter 測試責任（#327／#330）

`mcp.McpServerController`（`POST /api/mcp`）是 read-only-first、loopback-only 的 MCP
Streamable HTTP adapter。Current `2026-07-28` 使用 stateless `server/discover`/ping/tools/list/
tools/call；bounded legacy `2025-06-18` 才使用 initialize/initialized flow。兩個 era 由
`McpProtocolVersions` 單一 authority明列，不共用 hidden session state；custom codec adoption
decision為 `KEEP_CUSTOM_CODEC`，完整 evidence與重評門檻見
`docs/development/issue-330-mcp-transport-compatibility.md`。本版無 SSE streaming；server直接回
JSON response。**MCP 是另一個 adapter，不是新的
authority**：tools 委派既有 application 契約的 shared application boundaries（SystemStatus/
Search/RetrievalInspector/SourceLocator/Ask——Ask 經 `ai.ask.AskApplicationService`，
Inspector 經 `web.RetrievalInspectionMapper`＋`rag.RetrievalInspectorService`；見 #331 節），
不建第二套 retrieval/ask pipeline；MCP 不直接
操作 SQLite/FS/ArcadeDB/sqlite-vec/provider endpoint/key。

安全／validation ordering固定：exact Host/Origin loopback guard → enabled/token → media semantics →
decoded body hard bound → JSON parse → protocol-era/header-body agreement → dispatch。整個 HTTP server
已綁 127.0.0.1（application.yml）——無 remote-bind 路徑；Origin缺少時允許 CLI/desktop，存在時只
接受結構合法的 localhost/127.0.0.1 origin；Host只接受 exact localhost/127.0.0.1（可帶合法 port）；
auth token 為 backend-only configuration（`app.mcp.enabled`/`app.mcp.auth-token`，
env `MCP_ADAPTER_*`），**fail-closed**——unconfigured adapter 對任何 body deterministic 回
503 `MCP_DISABLED`（never parse body），token 以 constant-time 比較（`MessageDigest.isEqual`）、
wrong token 401 且不 echo token；request body hard bound（`app.mcp.max-body-bytes`，default
256 KiB）由 request stream只讀 bound + 1 bytes enforcement；malformed JSON 為 typed
`INVALID_REQUEST`。POST要求 JSON Content-Type，Accept明列 JSON與SSE；GET/DELETE回 `405 Allow: POST`；
modern notification fail closed，legacy `notifications/initialized`回 202/no body。
transport-error envelope（#345／#350）：401／403／503／415／406／413 各 gate 的決策順序不變，
error envelope 於 body 可解析時以 bounded best-effort 讀取回填 request id（不 dispatch、
不增加 read 上限）；回填與 normal request validation 共用單一 JSON-RPC id classifier
（`McpJsonRpc.classifyRequestId`）——String 與任何 JSON number id 可回填（echo 原值；
#358：兩個 supported era schema 均 `RequestId = string | number`，fractional／exponent
id 為合法且以 exact BigDecimal 值原樣回填，無 truncate／double round），
boolean／object／array／explicit-null id 一律 collapse 為 `id: null` 且
structured 內容不反射進 response；over-bound 截斷、parse error、root non-object 亦維持
`id: null`。

Tool surface（`mcp.McpCapabilityManifest`）：`km_status`/`km_search`/`km_retrieval_inspect`/
`km_source_locator`/`km_ask`——全部 read-only（無 canonical mutation、無 rebuild/repair、無
config mutation；unknown tool name 自 #335 起為 protocol-level `InvalidParams` `-32602`，
不再有 write tool fallback）；annotations 是 client hint
而 server 強制真正 boundary。Search/Inspector/Locator/Ask 完全重用既有 DTO projection
（SearchResult/RetrievalInspectionResponse/SourceLocator/AskApiResponse——REST 與 MCP 零
drift，無第二條 path）。Ask 的 egress disclosure 重用 #323 `ProviderEgressService` 的
configuration-level descriptors（labelled `CONFIGURATION`）＋ #310 execution-level
`ProviderUsageStatus`（labelled `EXECUTION`；`NOT_ATTEMPTED` 不誤報為已外送）。

`mcp.McpServerContractTest`（disabled mode，integration tier）：valid transport上的任何 body均
fail-closed `MCP_DISABLED` 無 token洩漏；invalid Origin先於 disabled/body parse回 403。
`mcp.McpEnabledModeContractTest`（enabled mode + `@DynamicPropertySource` token）：持有 versioned
modern/legacy wire contract、stateless repeat、version/method/name/meta agreement、Base64 name、discovery、
notification/media/GET/DELETE、exact Host/Origin與suffix attack、auth/body-bound ordering、六個唯讀 tool、
unknown write-like tool、safe error/egress無跨 request bleed等 deterministic/offline regression。

受影響測試與完整 gate：

```bash
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## MCP shared application boundary 與 adapter dependency guard 測試責任（#331）

`ai.ask.AskApplicationService` 是 REST 與 MCP 共用的 Ask application boundary：strict request
parsing（`AskApiRequest.fromJson` 規則）、`AskService` orchestration 委派、`AskResult`→
`AskApiResponse` safe projection、`FAILED`→`AskApiException` typed mapping 四者各只有一份
實作。`AskController` 與 `mcp.McpToolExecutor` 都只呼叫此 boundary 再各自套用 transport
envelope（REST `ApiResponse`／MCP JSON-RPC result），不互相呼叫 adapter；`AskService` 仍是
唯一 orchestration authority。`web.RetrievalInspectionMapper`（pure static：strict query
validation＋safe report projection，逐字搬移自 controller）同理被兩 adapter 共用；
`RetrievalInspectorService` 仍是唯一 execution path。MCP ask payload 為 `AskApiResponse`
本體（不再含 `ApiResponse` HTTP wrapper）；egress EXECUTION 行改從 `AskResult`
application 物件讀取（`executionMetadata().contextDiagnostics().providerUsageStatus()`），
不再經 REST response object。

`mcp.McpAdapterDependencyGuardTest`（unit tier）為 executable architecture guard：掃描
compiled production classes 的 constant pool（含 descriptor-embedded 型別），斷言 mcp
package 不引用任何 `@RestController` 類別、且 `@RestController` 不引用 mcp package——
annotation-based（改名 controller 名稱無法繞過），掃描失敗即測試失敗。Guard 已以臨時違規
import falsify 驗證會 fire。

`mcp.McpAdapterParityTest`（unit tier）以受控 doubles 驗證 REST↔MCP application-field
parity（非 JSON byte-equivalent）：answered ask 全欄位相等＋citations/order＋execution
metadata（含 rerank 欄位）＋`NOT_ATTEMPTED`/`UNAVAILABLE` egress 行；no-evidence 兩側同為
`INSUFFICIENT_EVIDENCE`；provider failure 同一 `AskFailureType` 且兩側 envelope 各自正確、
secret 不洩漏；invalid mode 同訊息拒絕；inspector insufficient/degraded 報告全等；
unknown chunk 同為 typed `NOT_FOUND` 無存在性洩漏；envelope 分離（MCP payload 無 `data`、
REST payload 無 MCP envelope 欄位）。
`mcp.McpAdapterParityIntegrationTest`（integration tier，真實 stack＋最小 fixture）驗證
production wiring 下的 parity：evidence-bearing inspector 報告全等＋finalEvidence 內容、
graph-disabled degradation diagnostics 全等且非 healthy、disabled-provider ask 同一 failure
type、status tool 委派一致。

受影響測試與完整 gate：

```bash
mvn -Dtest='McpAdapterDependencyGuardTest,McpAdapterParityTest' test -Pfast
mvn -Dtest='McpAdapterParityIntegrationTest,AskApiIntegrationTest,RetrievalInspectorApiTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## MCP legacy negotiation、per-era registry 與 Tier-1 SDK conformance 測試責任（#334）

Legacy `initialize` 採 counter-offer negotiation（MCP 2025-11-25 lifecycle）：requested 在
`LEGACY_SUPPORTED` 內即 echo，否則回 server 最新支援 legacy revision（現為 `2025-06-18`）
由 client 決定接受或斷線；缺失／空白 version 才 typed `-32022`。Version authority 已拆分：
`MODERN_SUPPORTED` 只供 `server/discover` 廣告（不含 legacy revision），
`LEGACY_SUPPORTED` 只供 `initialize` negotiation，`ALL_SUPPORTED` 只出現在 error
diagnostics；`server/discover` 回 `["2026-07-28"]`。Method availability 由 per-era registry
明示（modern：`server/discover`、`tools/list`、`tools/call`；legacy：`initialize`、
`notifications/initialized`、`ping`、`tools/list`、`tools/call`）——modern `ping`／`initialize`
與 legacy `server/discover` deterministic 拒絕，不再經共用 switch 意外成功。Host/Origin／
auth／body bounds／header agreement／read-only boundary 語意不變。

`mcp.McpProtocolVersionsTest`（unit tier）鎖定 era partition（disjoint、exact 值、新增
revision 必須明確指定 era）、negotiation echo／counter-offer／fail-closed 與 per-era
method registry。`McpEnabledModeContractTest` 持有 wire 層 regression：legacy echo、
`2025-11-25`／`2024-01-01` counter-offer、缺失 version typed reject、discover 無 legacy
revision、modern ping reject 且 legacy ping 不回歸。

Pinned Tier-1 SDK live interop（`@modelcontextprotocol/sdk@1.30.0`，最新已發布 legacy-era
client）：`src/test/js/mcp-sdk-interop.test.mjs` 以 `MCP_SMOKE_URL`／`MCP_SMOKE_TOKEN`／
`MCP_SDK_PATH` env 驅動，無 env 時 self-skip（不進 required CI gate）。重現步驟：
`npm install --prefix <scratch> @modelcontextprotocol/sdk@1.30.0`、
`MCP_ADAPTER_ENABLED=true MCP_ADAPTER_AUTH_TOKEN=<token> java -jar target/*.jar`、
設 env 後 `node --test src/test/js/mcp-sdk-interop.test.mjs`。已驗證 7/7：
counter-offer on wire、SDK connect 接受、tools/list 六工具、`inputSchema` object、
`tools/call`、legacy ping、unknown tool 以 JSON-RPC `-32602` 錯誤 envelope 回絕（SDK client
呈現為 rejected promise，`error.code === -32602`；#335 起 unknown tool 屬 protocol-level
`InvalidParams`，不再以 tool-level `isError` 呈現）。Modern 面由 #340 的 v2 harness
持有（`src/test/js/mcp-modern-interop.test.mjs`，pinned `@modelcontextprotocol/client@
2.0.0`）；`CUSTOM_CODEC_CONFORMANCE = FULL GO`（見 issue-330 decision record）。

受影響測試與完整 gate：

```bash
node --test src/test/js/mcp-sdk-interop.test.mjs
mvn -Dtest='McpProtocolVersionsTest' test -Pfast
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## MCP tool input contract 與 schema/validator 單一 authority 測試責任（#335）

`tools/list` 的 `inputSchema` 與 `tools/call` 的 runtime validation 由同一個
`mcp.McpToolInputContract`（per-tool field list：`McpFieldContract`）產生，兩者不得分歧：
schema projection（`type`／`maxLength`／`minimum`／`maximum`／`enum`／`required`／
`additionalProperties: false`）與 strict validator 都從同一份 field list 派生。Validation
fail-closed 且無 coercion：STRING 只接受 JSON string（code points 量測），INTEGER 只接受
JSON 整數且必須能轉換為目標型別（`int`/`long` overflow、小數、數字字串、boolean 一律
拒絕）；未知欄位（`additionalProperties: false` enforced，含 km_status 的任意參數與
km_ask 的未刊登欄位）、缺漏 required、blank required、enum 拼寫錯誤、bounds 違規全部在
MCP boundary 拒絕，不會觸發 Search／Inspector／Locator／Ask 執行。訊息 operator-safe：
僅 bounded field name + rule 文案（與被重用的 application 契約對齊：`retrievalMode is
invalid`、`size must be between 1 and 200`、`documentId must be positive`、`page must be
>= 0`、`must not exceed N Unicode code points`），不攜帶 raw JSON／path／exception。
`km_search` 的 `corpus`/`pageType` 自 #341 起為 canonical exact enum（`wiki` 等 alias
不再接受；REST／Search application 層的 case-insensitive normalization 維持既有
behavior，不屬 MCP advertised schema 的一部分）；`mode`/`retrievalMode` 為 exact-case
enum；default 只用於 field absent（present blank 視為值而驗證，enum 空白即 invalid）；
required string 的 non-blank 規則由 schema `pattern`（ECMA whitespace 集合）與 runtime
同一字元集共同表達。Unknown tool name 屬 protocol-level
`InvalidParams` `-32602`（modern era HTTP 400、legacy era HTTP 200 JSON-RPC error
envelope；Tier-1 SDK server 行為一致），不再回 `UNSUPPORTED_TOOL` result envelope；
自 #341 起 known tool 的 structural／inputSchema validation failure 亦走同一 protocol
error plane（modern HTTP 400、legacy 200 envelope，在 handler／application service 執行
前；controller 先驗證再呼叫 `executeValidated`，executor 保留 defensive re-validation）；
genuine execution／business failure（retrieval unavailable、provider failure、source
not-found、執行期 domain validation）維持 tool-level `isError` 語意。
`McpToolError.UNSUPPORTED_TOOL` 已移除（遺留 `IllegalStateException` fail-closed
內部不變式）。

`mcp.McpToolInputContractTest`（unit tier）持有 schema↔validator 同一性（descriptor
schema ≡ contract schema）、無 coercion、bounds/enum/required、defaults/normalization、
safe-name redaction，以及 executor「invalid input 不觸發任何 application service」
（Mockito verifyNoInteractions）。`McpEnabledModeContractTest` 持有 wire 層：modern
tools/list schema 形狀（typed properties、required、maxLength、enum、default、
additionalProperties:false）、modern unknown tool 400+`-32602`、legacy unknown tool 200
JSON-RPC `-32602` envelope。

已知的宣稱面偏差（fail-closed 方向，重評 Tier-1 modern client 發布後再議）：
（1）`maxLength` 以 Unicode code points 計量——pinned parity validator
（networknt `MaxLengthValidator`）同為 code points，兩邊一致；此註記僅針對
generic client-side 檢查（JSON Schema 標準單位是 UTF-16 code units）；（2）`corpus`/`pageType` 的大小寫 alias 路徑已於
#341 移除（MCP 面改為 canonical exact enum；REST 層 normalization 不變，不屬 MCP
schema 的一部分）；（3）`question` 的 4000 cp 上限在 strip 前量測（REST 契約 strip 後量測），
MCP 面較嚴；（4）known tool 的結構性無效參數（型別錯誤、未知欄位）依本 adapter 既有
custom taxonomy 回 tool-level `INVALID_REQUEST`，official SDK server 對此類也回
protocol-level InvalidParams——missing/blank `params.name` 維持既有 `-32600`；
（5）modern era unknown tool 自 #340 起以 HTTP 400 呈現（v2 transport 只解析 400
envelope；spec 只對 unknown method 強制 404；decision 更新於 issue-330 doc）。

受影響測試與完整 gate：

```bash
mvn -Dtest='McpToolInputContractTest,McpAdapterParityTest,McpProtocolVersionsTest' test -Pfast
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest,McpAdapterParityIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Completion Code Review evidence（#336）

規範 authority 是 `AGENTS.md` §3「Completion Code Review Gate」；本節只定義 audit
evidence 的格式與存放，不另立相異規則。

Audit 在 merge 後、close Issue 前（或進入下一 Sprint／Story 前）執行，對象是 latest
`main` 的 actual code，不是 PR body 或 test count。結論以下列格式記錄於原 Issue
comment，且該 comment 必須存在於 close 之前（close 由 audit decision 驅動，不由 merge
的 keyword 驅動；PR body 已禁 closing keyword，見 AGENTS.md §3）；有
corrective/stabilization follow-up 時，結論同時連結至新 Issue：

```text
Completion Audit
- Latest main SHA:
- Reviewed merged PR(s):
- Production files reviewed:
- Test files reviewed:
- AC ↔ Code ↔ Test gaps:
- Architecture/security residuals:
- External conformance evidence (if applicable):
- Required CI:
- Decision: FULL GO / CONDITIONAL GO / NO-GO
- Follow-up Issues:
```

撰寫要求：`AC ↔ Code ↔ Test gaps` 須逐條 blocking AC 給出
AC → implementation location → executable test/evidence 三元組，缺一即不可判
FULL GO；`Architecture/security residuals` 須明確寫「無」或列出 residual 與處置
（另開 Issue 編號或接受理由），不得以「已 review」一語帶過。`Decision` 為
CONDITIONAL GO 時必須同時記載限制範圍；security／correctness／external-conformance
類 residual 不得判 FULL GO。

逐 AC evidence row（L3＋／correctness-sensitive 建議；L1／L2 不強制）：`AC ↔ Code ↔ Test gaps`
可以下列表格表達，每列為 `AC-ID | PASS／FAIL／UNVERIFIED | observation | evidence source`
（詳細契約見 `criterion-evidence-traceability.md` §2～§6）。`observation` 須寫實際觀察內容；
`evidence source` 優先為 source diff／exact lines、executable test、CI job／run、API re-fetch／
post-condition、screenshot／browser observation、release artifact checksum／manifest、fresh repository audit。
`agent 說已完成`、`tool call 回 success`、`PR merged` 本身不得計為 evidence；mutation／UI／external
side effect 須另有 post-condition observation；L4／L5 須揭露 verifier 是否為 fresh／model-independent。
`UNVERIFIED` 不得判 `FULL GO`。

Retrospective 依據：#327（PR #329）completion report＋full tests 全綠後，actual-code
audit 發現 MCP current-spec／security gap 而產出 #330（protocol／transport 修正）與
#331（adapter layering 共用 boundary）；#330（PR #332）全綠後，再次由 actual-code
audit 發現 legacy negotiation／per-era conformance 問題（→ #334）與 tools/list
schema／runtime validation drift（→ #335，後由 #341 收斂為 exact acceptance 與
protocol error plane）。
兩次的共同模式是 tests 鎖住了過粗或錯誤的 contract（存在性而非語意），只有打開 actual
diff＋core code＋test implementation 才能看見——這正是本 gate 要求 reconciliation
三元組與「tests 是否鎖錯 contract」檢查的原因。

## MCP exact contract acceptance 與 invalid-arguments protocol plane（#341）

#335 留下兩個 executable drift，#341 關閉：

1. Enum acceptance 不等價（advertised ⊂ runtime）：`corpus`／`pageType` 的
   `caseInsensitive` alias 路徑已移除——`McpFieldContract` 不再有
   `caseInsensitive` 欄位（結構上無法再引入 schema 表達不了的 alias）；MCP external
   contract 只接受 canonical exact values，REST／Search application 層的既有
   normalization 不動（`SearchCorpus.from`、`validatePageType` 照常正規化，收到的已是
   canonical 值）。
2. Blank／default 語意：default 只用於 field absent；present 值（含 blank）一律驗證。
   Optional enum 的 blank（`""`、`"   "`）因不在 enum 內而 invalid，不再默默套 default；
   required string 的 non-blank 規則由 schema `pattern` 與 runtime 同一 ECMA
   whitespace 字元集（`McpToolInputContract.NON_BLANK_PATTERN`，WhiteSpace＋
   LineTerminator；astral 字元在兩邊皆為 content）共同表達；explicit JSON null 視為
   present 值（型別不合即 invalid），只有 absent 才套 default。
3. Long／int 型別上限屬 advertised contract 的一部分：無 explicit max 的 long 欄位補
   `maximum: 9223372036854775807`，intRange 無 max 者補 `maximum: 2147483647`
  （runtime 以 `canConvertToLong`／`canConvertToInt` 執行；`McpFieldContract`
   constructor 對 misdeclared default fail-fast：enum/range/code-point 違規與
   required+default 一律 `IllegalArgumentException`）。
4. Error plane：structural／inputSchema validation failure 在 controller routing plane
   即轉為 JSON-RPC `-32602`（modern HTTP 400——tool 存在而參數不合法；legacy HTTP 200
   envelope 供已發布 Tier-1 client 解析為 rejected call），handler／application
   service 不執行（`executeValidated` 只收已驗證參數；`execute` 保留 defensive
   re-validation 供直接呼叫者）。`isError=true` 只保留給通過 structural validation 後
   的 execution／business failure；missing／blank `params.name` 維持既有 `-32600`。

`mcp.McpToolSchemaParityTest`（unit tier）以 pinned real validator
（`com.networknt:json-schema-validator:1.5.9` test scope，2020-12 dialect）對每個
representative fixture 同時執行 generated `inputSchema` validation 與
`McpToolInputContract.validate()`，assert acceptance／rejection 一致：大小寫／混合
enum、blank enum、缺失 optional＋default、required 空白字串（含 NBSP／BOM／FS／NEL
等 ECMA 邊界字元）、Unicode maxLength 邊界（含 surrogate pair 在 256／4000 上下）、
integer min／max／overflow（含 2^63）、extra property、null／fraction／wrong type、
non-object arguments。`McpEnabledModeContractTest` 新增 wire 層：known tool wrong
type／missing required／enum typo 在 modern 回 400+`-32602`、legacy 回 200 envelope
且無 `isError`；structurally valid 但執行期失敗（不存在 chunk）兩 era 皆維持
tool-level `isError`。`mcp-sdk-interop.test.mjs` 新增 invalid-arguments case
（legacy client 收到 rejected promise，`error.code === -32602`）。

Parity 的精確邊界（`McpToolSchemaParityTest` 以 equality 斷言，無已知
acceptance-set exception）：（a）integer 欄位採 JSON Schema 2020-12
mathematical-integer 語意（#348）：wire 以 exact BigDecimal 解析浮點（
`McpJsonRpc` `USE_BIG_DECIMAL_FOR_FLOATS`），integral-float representation（`2.0`、
`1e2`、`-0.0`）與 bare integer 同集、兩平面同判；true fraction（含
`1.0000000000000001` 這類會被 double round 掉的值）與超過 int/long 的 integral
representation（`9223372036854775808.0`）兩平面同判 reject——exact 轉換、無
truncate、無 overflow。pinned networknt 1.5.9 的 `maximum` 比較在極大 exponent
DecimalNode（約 1e100 以上）有 upstream defect（會 over-accept），該範圍不在
parity fixtures 內，runtime 的 fail-closed 行為（`size:1e300` → `-32602`）由
unit／wire tests 鎖定——runtime 從不接受 schema 判 invalid 者的不變量仍成立；
（b）root `arguments: null`：視為 present mistyped 值，
兩邊同判 invalid（Java-null／missing 仍視為 absent）；（c）FS-only（U+001C）等 ECMA
非空白控制字元：structural 兩邊同判 valid，application 層（`isBlank`）拒絕時走
tool-level `isError`（taxonomy 允許的執行期 domain validation）；（d）wire plane 用
validate→`-32602`，`McpToolExecutor.execute()` 的 defensive re-validation 維持
tool-level `isError`（僅直接呼叫者可見，wire 不經過）。外部 sender 注意：`wiki`／
`Wiki`／`concept`／padded enum 自 #341 起為 `-32602`，不再靜默正規化。

受影響測試與完整 gate：

```bash
mvn -Dtest='McpToolInputContractTest,McpToolSchemaParityTest,McpAdapterParityTest' test -Pfast
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest,McpAdapterParityIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Tier-1 SDK v2 modern live interop 與 codec FULL GO（#340）

`src/test/js/mcp-modern-interop.test.mjs`（pinned `@modelcontextprotocol/client@
2.0.0`，env 驅動、無 env self-skip，不進 required CI gate；重現步驟見檔頭）以 official
v2 client 對 live server 執行 modern wire：`auto` 選 `modern`（`getProtocolEra()`
證明）、`pin: '2026-07-28'` 連線、`listTools` 六工具、`km_status`／`km_search`／
`km_retrieval_inspect` 成功（with-args 成功需先經 REST 建 scratch workspace，檔頭有
reproducible 命令）、unknown tool 與 invalid arguments 皆為 typed `-32602`
rejection、`ping` 非法（client 端拒絕）、repeat stateless、pin 不存在 revision loud
reject，以及同一 client 對 legacy-only stub fixture 的 legacy fallback（era 證明＋
stub tool 可列）。Legacy 面沿用 `mcp-sdk-interop.test.mjs`（v1.30.0）既有證據，
#340 已重跑確認無回歸。

Official conformance runner 評估：stable `@modelcontextprotocol/conformance@0.1.16`
無任何 `2026-07-28` scenario；`0.2.0-alpha.11` 雖有 modern scenarios 但為
prerelease 且無 auth passthrough（mandatory bearer 下全數 `AUTHENTICATION_FAILED`，
已實測）、tool-call scenarios 綁定 fixture tools、capability scenarios 針對未宣告
能力——故不採為 gate，modern external evidence 由 v2-client harness 持有；stable
runner 出 modern scenarios＋auth 支援後重評。附帶觀察：transport-error envelope 的
`"id": null` 被 runner wire-schema check 標記（pre-existing，非 verdict blocker）。

受影響測試與完整 gate：

```bash
MCP_SMOKE_URL=http://127.0.0.1:8765/api/mcp MCP_SMOKE_TOKEN=<token> MCP_V2_SDK_PATH=<pinned v2 install>/node_modules node --test src/test/js/mcp-modern-interop.test.mjs
node --test src/test/js/mcp-sdk-interop.test.mjs
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Governed repair ingress 測試責任（#384）

Repair 是 finding 經人類明確動作進入既有治理主幹的唯一合法路徑（finding 本身不是
authorization token）。Contract 要點：

- Eligibility 唯一 authority 為 backend（`VaultRepairService`）：v1 僅
  `CANONICAL_CONTENT_INVALID`＋resolvable governed lineage（origin proposal
  reviewable、action CREATE|MERGE、evidence 非空、origin data 經真實 converter
  dry-run 可渲染、target 對 `hashActiveVaultFile` 可讀——missing/symlink/非一般檔
  typed 拒絕 `TARGET_NOT_READABLE`，不產生死提案）可修；其餘 code typed 拒絕
 （ambiguous／semantic／unreadable／duplicate／no-lineage）；Unicode normalization
  不在 eligible 之列（#380 另開 Issue，不偷渡）。
- Command 只收 canonical `knowledgeId`：mutation 當下重驗 workspace、page row、
  re-lint finding（同一 identity 存在當前 `CANONICAL_CONTENT_INVALID` finding）、
  lineage；plan 與 dedup hash 由當下 finding detail 重建（failure class 改變時以新
  detail 產生新 plan 供完整 diff 審視，不重播舊狀態）；無任何 finding→409
  `REPAIR_FINDING_STALE`、ineligible→422 `REPAIR_NOT_ELIGIBLE`、foreign／unknown→
  404 `WIKI_PAGE_NOT_FOUND`（不洩漏存在性）；client detail／path／text 不作 authority。
- Restore 語意：normalized data 為 origin 拷貝（render 與 origin 同 deterministic
  保證），human 在 Preview／Diff 看到 current-file vs regenerated 完整差異；
  draft baseline pin 實際 drifted bytes（`planWriteRepair` 專屬 file-hash snapshot，
  strict MERGE 路徑不動——`rejectsMergeHashMismatch` 回歸鎖定）；publish 樂觀鎖、
  idempotency、no-auto-publish 維持既有語意。
- Idempotency：`(workspace, dedup_hash)` partial unique index（V31 建立採 V30
  rebuild 模式；jOOQ 無新 column 故 codegen 不變）＋lost-race 回 winner；
  REJECTED proposal 不佔用 index（V32：index predicate 加 `status != 'REJECTED'`），
  被拒修復可重新提案為新 REVIEW proposal；Browser double-submit guard。
- V31/V32 migration test 鎖定 rebuild preserve（proposal／evidence／draft／
  publish_operation／publish_attempt rows、兩套 partial index 共存且 disjoint、
  CHECK 拒絕未知 kind、REJECTED 後同 hash 可重插）。
- Browser（`quality-ui.js`）：repair 按鈕只讀 backend `repairEligible`（靜態斷言無
  code matrix、POST 唯一且 body 僅 knowledgeId）；double-submit guard；201／200
  duplicate／409／422 typed 提示＋重讀 authoritative findings；無 innerHTML。

受影響測試與完整 gate：

```bash
mvn -Dtest='RepairProposalIngressIntegrationTest,RepairProposalMigrationTest,VaultLintApiIntegrationTest,WikiDraftApiIntegrationTest,AskProposalIngressIntegrationTest' test -Pintegration
node --test src/test/js/quality-ui.test.mjs
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Query transformation recall evaluation 測試責任（#390）

Query-side semantic transformation（rewriting／multi-query／HyDE）先採 benchmark-first
evaluation；#390 本身不修改 production、不新增 public retrieval mode，決策門檻為
GO TO ADOPTION ISSUE / CONDITIONAL GO / NO-GO / DEFER（完整方法論、結果與 adoption contract
見 `docs/development/issue-390-query-transformation-evaluation.md`）。Contract 要點：

- **Scope proof（source-level 鎖定）**：#401 adoption 後，
  `rag.QueryTransformationScopeBoundaryTest`（unit）斷言 `AskService` 的 stage 順序固定為
  retrieve(question 原樣) → bounded query transformation → rerank → context projection；
  transformation 必須透過 application-owned shared service，且不得新增 public retrieval mode、
  persistence 或 canonical mutation。#129 `cjk-bigram-v1` 仍是 provider-free deterministic lexical
  projection，不能與 semantic rewrite 混稱。
- **Corpus／fixtures**：`rag.QueryTransformationEvaluationCorpusV1`
  （`query-transformation-evaluation-corpus-v1`）逐字重用 #316 corpus 的 16 pages 與 15
  queries，另加 `multi-intent`／`no-evidence` query shapes；rewrite fixtures
  （`query-rewrite-fixtures-v1`）為 evaluation-only 擬真模擬（protected 候選／alt 措辭／
  unprotected probe），方法論與 per-rewrite token-overlap audit 在報告發布以供 bias 審查。
- **量測分離**：`rag.QueryTransformationEvaluationIntegrationTest`（integration）在
  production-equivalent retrieval stack（真 FTS＋deterministic embeddings＋真 ArcadeDB
  lifecycle＋production fusion/budget/authority）上量測 ORIGINAL_QUERY vs SINGLE_REWRITE vs
  unprotected probe（unlock 後含 bounded multi-query）：candidate-generation pool recall（經
  production `RetrievalInspectionCollector`，per-channel）與 fused-window recall@8/MRR
  分開呈現；rerank 為 reorder-only 且 candidate 中立，刻意不重套。
- **Typed miss taxonomy**：`AUTHORITY_CURRENTNESS_REJECTION`／`FUSION_BUDGET_CROWDOUT`／
  `GRAPH_ONLY_REACHABILITY`／`CANDIDATE_GENERATION_LEXICAL_WORDING_MISMATCH`／
  `..._SEMANTIC_PARAPHRASE_MISMATCH`／`BACKEND_UNAVAILABLE_CONTRIBUTION`（diagnostics 顯示
  modality unavailable 時強制附加）；authority rejection 與 no-evidence 不得歸因 query
  mismatch。
- **Blocking gates**：forbidden（stale/foreign/deleted）identity 不得進入任何 variant 的
  post-qualification evidence；所有 surfaced identity 屬 canonical universe（foreign 連 pool
  都不得出現）；protected candidate 的 EXACT_TOKEN／graph-added retention；original query
  永遠是第一個 retrieval input；fan-out ≤ 3 hard cap；四個 fallback scenario
  （provider unavailable／malformed／duplicate／over-limit）typed fallback 且與
  original-query 行為逐 identity 一致（不得誤譯 `INSUFFICIENT_EVIDENCE`）；兩次完整 pass
  逐 identity 可重現。Backend-degradation scenario（移除 embedding projection）驗證 miss
  歸因不把 backend 問題誤歸因 wording。
- **Unlock ladder**：`MULTI_QUERY_BOUNDED` 僅在 SINGLE_REWRITE 有可重現 recall 增益
  （pool 或 window）且零 violation 時量測；HyDE 於 deterministic core 鎖定（fixture
  pseudo-document 必然 corpus-crafted，需 live-provider controlled measurement）。
- **判定語意**：pool 無增益但存在可重現 fused-window recall recovery（本輪：`property-token`
  0→1.0 recall@8，wording-mismatch 觸發的 crowd-out 經 protected rewrite 的 lexical 命中
  恢復）→ **CONDITIONAL GO**；unprotected probe 同步證實 exact-token protection 為
  adoption 硬性要件。adoption 須另開 Issue：versioned policy、typed applicability/no-op、
  exact-token protection、hard fan-out、#323/#310 egress disclosure、Retrieval Inspector
  可觀察但非 control plane、original query 可追溯、default 切換前重跑品質 gate＋live
  measurement＋provider-free fusion-side levers 的 cost 比較。
- **報告**：`target/quality-reports/query-transformation-evaluation-v1.{json,md}`
  （git-ignored runtime evidence）；決策與理由記錄於報告與 issue 文件。

## Query transformation production adoption 測試責任（#401）

#401 只建立 disabled-by-default 的 production seam；enabled candidate 是
`query-transform-single-rewrite-v1`，rollback target 是 `query-transform-disabled-v1`，完整 contract 與
default 切換 gate 見 `docs/development/issue-401-query-transformation-production-adoption.md`。

- `ai.query.QueryTransformationPolicyRegistryTest`：version selection、unknown／blank／duplicate fail-fast，
  rollback 不依賴 projection rebuild。
- `ai.query.QueryTransformationServiceTest`：strict lexical miss／crowd-out applicability、original-first、
  fan-out ≤2、protected exact token、NFC／code-point／projected-term bounds、typed fallback、workspace／
  stable identity／budget authority及 provider usage。
- `ai.query.provider.openai.OpenAiCompatibleQueryRewriteClientTest`：configuration／transport timeout、
  request payload、bounded structured response、usage、interrupt 與 safe failure mapping；CI 不使用 live provider。
- `rag.RetrievalInspectorServiceTest`、`mcp.McpAdapterParityTest`：Inspector 重用 production service，
  original／rewrite per-input observation 與 REST/MCP additive parity；Inspector 不是 control plane。
- `system.ProviderEgressIntegrationTest`、`ai.provider.ProviderEgressServiceTest`、Ask／Inspector JS tests：
  #323 configuration disclosure、#310 execution metadata與 safe DOM rendering。

任何 default 切換前必須重跑 #390、#272／#280／#316、完成 live-provider controlled measurement，
Ask context shape 改變時另重跑 #308；這些是 release decision evidence，不納入無 credential 的 CI。

受影響測試與完整 gate：

```bash
mvn -Dtest='QueryTransformationScopeBoundaryTest,QueryTransformationEvaluationIntegrationTest' test
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Query transformation release decision 測試責任（#408）

#408 只做 release decision（`CONDITIONAL GO / KEEP DISABLED`），不切換 production
default、不新增 public retrieval mode。完整 procedure、re-gate evidence、三臂比較與
decision 見 `docs/development/issue-408-query-transformation-release-decision.md`（本節只定義
executable ownership，不另立相異規則）。

- `ai.query.QueryRewriteLiveMeasurementProcedureTest`（unit tier）：`query-rewrite-live-
  measurement-v1` 的 executable contract——procedure version 形狀、`UNAVAILABLE` 不得零填充、
  `AVAILABLE` 至少一 counter、disabled provider fail-closed 無 egress、exact-token blocking
  （無第二次 retrieval）、`DiagnosticRedaction`＋`ProviderEndpointSecurityPolicy` 一致性。
  CI 永不使用 live provider／network／key。
- `rag.QueryTransformationReleaseComparisonIntegrationTest`（integration tier）：同一
  corpus（`query-transformation-evaluation-corpus-v1`）三臂比較——`BASELINE_ORIGINAL_K8`
 （k=8 零 egress）、`SINGLE_REWRITE_K8`（protected fixture、original-first、fan-out ≤2、
  k=8）、`PROVIDER_FREE_WINDOW_12`（evaluation-only bounded k=12、零 egress、單 input、
  不改 production budget）。Blocking gates：forbidden／canonical／foreign、original-first、
  fan-out、exact-token／graph-added retention、window-12 零 egress 形狀、兩次 pass 可重現；
  per-query deltas 與 noise／code-point 成本並呈，不以 aggregate 掩蓋 query-class regression。
  Report 寫出 `target/quality-reports/query-transformation-release-comparison-v1.{json,md}`
 （git-ignored runtime evidence）。

Live provider 欄位（token usage、rewrite latency、end-to-end delta、timeout／rate-limit
分布、真實 rewrite 品質）在無 configured provider 時一律 typed `UNAVAILABLE`，不得偽造；
`GO TO DEFAULT ENABLEMENT` 必須有 live evidence，否則只能 `KEEP DISABLED`。

受影響測試與完整 gate：

```bash
mvn -Dtest='QueryRewriteLiveMeasurementProcedureTest' test -Pfast
mvn -Dtest='QueryTransformationReleaseComparisonIntegrationTest,QueryTransformationEvaluationIntegrationTest' test -Pintegration
mvn -Dtest='GraphRetrievalQualityGateTest,GraphRetrievalGeneralizationEvaluationTest,RerankEvaluationIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Remote Personal Deployment baseline guard 測試責任（#393）

#393 為 architecture／threat-model／decision-gate evaluation（CONDITIONAL GO），不修改
production、不新增 public mode、不改 bind default。完整盤點、threat model、四模式決策與
Security＋Operations adoption contracts 見
`docs/development/issue-393-remote-personal-deployment-evaluation.md`（本節只定義
executable ownership，不另立相異規則）。

- `web.RemotePersonalDeploymentBaselineGuardTest`（unit tier，source-level tripwire；
  #417 已按本節預告改寫為 adoption contract）：`application.yml` 維持
  `address: 127.0.0.1` 且無 `0.0.0.0`；`src/main/java` 無
  `SecurityFilterChain`／`EnableWebSecurity`／`ForwardedHeaderFilter`／
  `CorsConfiguration`／`PreAuthorize`（owner boundary 維持 application-owned，
  不引入 framework security chain）；`web/security/` 無 tenant／organization／
  role 概念（single-user，無 multi-user schema）；owner auth 預設關閉
  （`OWNER_AUTH_ENABLED:false`，local-only 不變）；`"Origin"` 檢查只存在 mcp
  package 與 `web/security/` owner boundary（`/api/v1` 的 Origin/CSRF 缺口由
  #417 對 owner surface 關閉）。任何改變 bind、放寬 boundary 或在別處新增
  Origin 檢查的 PR 必須同步更新本 guard 與 #393 evaluation，不得靜默刪除。

受影響測試與完整 gate：

```bash
mvn -Dtest='RemotePersonalDeploymentBaselineGuardTest' test -Pfast
mvn test -Pfast
git diff --check
```

## Remote deployment operations 測試責任（#418）

#418 為 Operations adoption（Mode 1 private-ingress → host-local forwarder →
loopback 的 SUPPORTED 升格；Mode 2 維持 CANDIDATE；Mode 3 維持 REJECT），不新增
domain authority、storage authority、backup package/endpoint、migration 或
multi-user/HA 範圍。完整 topology、packaging decision、persistence map、
backup/restore 與 operability contract 見
`docs/development/issue-418-remote-deployment-operations.md`（本節只定義
executable ownership，不另立相異規則）。

- `system.DeploymentPropertiesTest`、`system.DeploymentProfileValidatorTest`
 （unit）：`app.deployment` default 維持 local-only baseline；backend bind 非
  loopback、wildcard forwarder、非 loopback target、多實例、local-only 帶
  forwarder scope、私有 ingress 無 scope 或無 owner auth 全 fail-fast；驗證可
  重複執行（restart 語意）。
- `system.BrowserOriginPolicyTest`（unit，#422）：canonical browser origin 語法
  authority——`http`/`https`＋explicit effective port＋lowercase canonical；
  userinfo／path／query／fragment／不支援 scheme／wildcard／空白全 fail-fast；
  loopback 與 IP-literal 判定供 validator 的 remote／DNS 分流。
- `system.DeploymentProfileValidatorTest`（unit，#422 擴充，#423 hardened）：
  PRIVATE_INGRESS 需 canonical browser origin（缺即 fail）＋非 loopback＋
  `host:port` forwarder scope＋owner auth＋**versioned password verifier**
  （legacy hash 只許 LOCAL_ONLY，remote 即 fail）＋proxy trust 需 peer
  allowlist＋allowlists 接受 ingress＋
  forwarder 暴露 ingress port（IP-literal 另需位址一致）＋cookie transport 與
  scheme 相容（https 需 Secure／http 需 explicit private-tunnel non-Secure）；
  LOCAL_ONLY 帶 browser origin 即 fail；REVERSE_PROXY 宣告的 origin 同驗；
  十字覆蓋 wrong／malformed 全 fail-closed 且訊息不回顯值。
- `system.PersistentStateClassifierTest`、`system.BackupConsistencyPolicyTest`
 （unit）：authoritative（vault／archive／knowledge.db／workspace-state／
  deployment-config）vs rebuildable（FTS5／vector／graph／cache／logs／temp）；
  未知 kind fail-closed；DB-only、檔案-only、derived-only、含 secret、未做 WAL
  checkpoint 全判 incomplete；partial／corrupt restore 全 fail-closed；理由維持
  operator-safe。
- `system.DeploymentReadinessServiceTest`（unit）：LOCAL_ONLY 與 validated
  PRIVATE_INGRESS 回 SUPPORTED、REVERSE_PROXY_CANDIDATE 永遠 CANDIDATE、缺
  browser origin／cookie mismatch／localhost-only allowlist／**legacy hash
  remote** 的 PRIVATE_INGRESS 回 NOT_READY 而不拋出（#422 fail-safe＋#423）；
  projection 無 secret／path／RID／provider material。
- `system.DeploymentOperationsGuardTest`（unit，source-level）：`deploy/` 無
  wildcard bind、forwarder 範例皆指 loopback backend、container 鎖 Java 21 +
  non-root + 單一實例、無 backup package/endpoint、無 PostgreSQL／Kubernetes／
  HA 語彙。
- `system.DeploymentApiContractTest`（contract，`@WebMvcTest`）：
  `GET /api/v1/system/deployment` 走 `{"data": ...}` envelope，SUPPORTED 與
  CANDIDATE 同形，body 無 secret／path／backend identity。
- `system.DeploymentReadinessIntegrationTest`（integration）：default 配置回
  LOCAL_ONLY + SUPPORTED + loopback bind。
- `system.DeploymentPrivateIngressIntegrationTest`（integration）：Mode 1 配置 +
  owner boundary 下 deployment surface 回 SUPPORTED，未登入讀取 401 fail-closed；
  線上值一律用真正 remote Host／Origin（#422，不再以 localhost 冒充），另含
  wrong Host／wrong Origin fail-closed。
- `system.DeploymentBrowserTransportIntegrationTest`（integration，#422 §E）：
  真實 TCP forwarder socket＋raw-socket HTTP client 走 production filter chain，
  用真正 remote Host／Origin 完成 login → session cookie（http profile 斷言
  HttpOnly＋SameSite=Lax＋無 Secure）→ authenticated deployment GET
  （SUPPORTED）＋重建後仍成立；wrong Host／Origin／password／無 session／
  cookie-mutation 無 Origin 全 fail-closed；backend 綁定位址維持 loopback。
  MockMvc-only 不得作為 SUPPORTED 的唯一 transport evidence。
- `system.DeploymentNegativeExposureIntegrationTest`（integration）：
  loopback-bound listener 即 loopback-only 的 socket 語意，wildcard backend 與
  wildcard forwarder 被拒且拒絕可重複（restart 仍成立）。
- `system.BackupRestoreSmokeIntegrationTest`（integration）：真實 WAL SQLite 檔
  + canonical 檔案走完 backup → restore → reopen（canonical row 仍在）+
  Flyway history 存在；partial／corrupt／derived-only 全 fail-closed。

## Owner credential hardening 測試責任（#423）

#423 將 owner password verifier 從 unsalted SHA-256 升級為 versioned salted
adaptive KDF（PBKDF2-HMAC-SHA256 dependency-free baseline），不建 multi-user
schema。完整 algorithm decision、calibration、migration contract 見
`docs/development/issue-423-owner-credential-kdf.md`（本節只定義 executable
ownership，不另立相異規則）。

- `web/security.OwnerPasswordVerifierTest`（unit）：production KDF 對共享向量
  可驗（跨實作校對）；同 password 兩次產生不同 verifier 且皆可驗；salt／cost／
  key 竄改、截斷、unknown scheme／version、範圍外 cost、legacy 64-hex 全
  fail-closed 且訊息不回顯值；cost 下限拒近 fast-hash；超長輸入 fail-closed；
  format 無 plaintext。
- `web/security.OwnerPasswordVerifierToolTest`（unit）：stdin 產生可驗
  verifier（stdout 僅 verifier）；空 password／非法 iterations／`--password`
  全 fail-closed 且 stdout 無殘留。
- `web/security.OwnerSecurityPropertiesTest`（unit）：versioned verifier 通過、
  legacy hash 為 bounded migration aid、雙配置 fail-fast、無 credential
  fail-fast、malformed verifier fail-fast。
- `web/security.OwnerSessionServiceTest`（unit）：hardened 驗證語意、legacy
  migration aid 可驗、超長 fail-closed；session lifecycle 不因 KDF 退化。
- `system.DeploymentProfileValidatorTest`、`system.DeploymentReadinessServiceTest`
  （unit）：PRIVATE_INGRESS＋legacy 即 fail／NOT_READY；LOCAL_ONLY＋legacy 可
  通過（migration aid）。
- `web/security.OwnerSecurityIntegrationTest`、
  `web/security.OwnerSecurityThrottleIntegrationTest`、
  `system.DeploymentPrivateIngressIntegrationTest`、
  `system.DeploymentBrowserTransportIntegrationTest`（integration）：一律改用
  hardened verifier（含 KDF 在 limiter 之後的 abuse 順序證據）。
- `system.DeploymentOperationsGuardTest`（unit，source-level）：範例教
  `OWNER_PASSWORD_VERIFIER=` 且不提供 legacy 啟用行。

受影響測試與完整 gate：

```bash
mvn -Dtest='OwnerPasswordVerifierTest,OwnerPasswordVerifierToolTest,OwnerSecurityPropertiesTest,OwnerSessionServiceTest,DeploymentProfileValidatorTest,DeploymentReadinessServiceTest,DeploymentOperationsGuardTest' test -Pfast
mvn -Dtest='OwnerSecurityIntegrationTest,OwnerSecurityThrottleIntegrationTest,DeploymentPrivateIngressIntegrationTest,DeploymentBrowserTransportIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Architecture VoT anti-drift 測試責任（#424）

#424 將 Architecture VoT 對齊 latest `main`（V34 normalization lineage、
selected-Cf default、owner security、remote deployment current truth），並以
executable guard 降低下一次 migration／controller／capability 新增後的 silent
drift 機率。Current docs 繼續只是導航／解釋，不升格為 schema／API authority
（mismatch 仍以 Flyway／Controllers／tests 為準）。Legacy 正文保持
`HISTORICAL` 凍結。

- `docs.ArchitectureVoTAntiDriftTest`（unit）：current 文件不得重建固定
  migration 區間 truth、use-cases 不得把已完成的 Remote Deployment 留給 #393、
  api／capability 導航須到達 owner session 與 deployment readiness、
  normalization current 語意不得退回舊 baseline、Mode 2／direct bind 不得誤升格、
  Issue lineage（#417／#422／#423）有效、legacy 快照保持 `HISTORICAL` 凍結。
  本 guard 只讀文字不斷言 runtime；舊文件經反向驗證 6／7 紅（legacy 凍結項綠），
  證明 drift 類別可被捕捉。

受影響測試與完整 gate：

```bash
mvn -Dtest='ArchitectureVoTAntiDriftTest' test -Pfast
mvn test -Pfast
git diff --check
```

受影響測試與完整 gate：

```bash
mvn -Dtest='DeploymentPropertiesTest,BrowserOriginPolicyTest,DeploymentProfileValidatorTest,PersistentStateClassifierTest,BackupConsistencyPolicyTest,DeploymentReadinessServiceTest,DeploymentOperationsGuardTest,DeploymentApiContractTest' test -Pfast
mvn -Dtest='DeploymentReadinessIntegrationTest,DeploymentPrivateIngressIntegrationTest,DeploymentBrowserTransportIntegrationTest,DeploymentNegativeExposureIntegrationTest,BackupRestoreSmokeIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Versioned golden-workspace product-journey acceptance 測試責任（#429）

`acceptance.ProductAcceptanceCorpusV1`（`product-acceptance-corpus-v1`）是版本級
release-journey 的 fixture authority：UTF-8 Markdown／Tika-structured HTML／繁中／
exact-token anchors，無私人資料與 secret；`ProductAcceptanceHarness` 經 public
`/api/v1` 完成 workspace→ingest→extract→FTS/inspect/locator→grounded Ask→explicit
Ask→Proposal→Draft→Review→Publish→Wiki read→Vault Lint→restart/currentness，
user action 不得經 direct DB insert／vault write shortcut（由
`ProductAcceptanceCorpusContractTest` 靜態邊界鎖定），async 等待一律 bounded
polling（禁止 sleep-luck）。

- `ProductAcceptanceCorpusContractTest`（contract）：corpus 版本／shapes／privacy／
  stub 向量 determinism／report redaction／harness 無 persistence 依賴。
- `ProductAcceptanceBaselineJourneyIntegrationTest`（integration）：DEFINED_PORT
  真實 loopback HTTP（RANDOM_PORT 違反 deployment fail-fast，故每類固定空閒埠＋
  對齊 forwarder-target）、temp SQLite、production defaults；optional provider
  disabled 保持 typed 503，不拖垮 baseline。
- `ProductAcceptanceFullCapabilityJourneyIntegrationTest`（integration）：
  deterministic loopback stub 經真正 production OpenAI-compatible transport seam
 （`JdkOpenAiCompatible*Transport` 實際執行，service 下方無 stub）完成 embedding
  READY、graph rebuild READY、`HYBRID_GRAPH` ANSWERED 與完整治理鏈；sqlite-vec
  缺席時 semantic KNN 為 typed SKIP 並阻止 release FULL-GO（絕不 fake-green）。
- `ProductAcceptanceJarProcessIntegrationTest`（integration）：clean built JAR 子行程
  ＋controlled restart（canonical／Flyway／readiness／citation currentness 不漂移）；
  JAR 缺席時 prerequisite abort（SKIP 明示），release workflow 先 `mvn package`
  再執行（`scripts/run-product-acceptance.sh`）。
- `WikiDraftApiIntegrationTest` 新增 #429 acceptance finding 迴歸：pristine
  workspace 首個 CONCEPT draft 會建立缺失的 `vault/concepts`（production 修正於
  `WikiDraftPersistenceService.createReadyDraft`，僅 CREATE_NEW、containment＋
  symlink-safe），escaping symlink 仍 fail-closed 且不向外寫入。

Report（`target/release-evidence/`，git-ignored）是 evidence 不是 authority，不含
secret／raw provider payload／canonical 全文。

受影響測試與完整 gate：

```bash
mvn -Dtest='ProductAcceptanceCorpusContractTest' test -Pfast
mvn -Dtest='ProductAcceptanceBaselineJourneyIntegrationTest,ProductAcceptanceFullCapabilityJourneyIntegrationTest,ProductAcceptanceJarProcessIntegrationTest,WikiDraftApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Release-candidate artifact / install / recovery 測試責任（#430)

`release.ReleaseCandidateContractTest`（unit／contract）是 release executable boundary 的
靜態 guard：`pom.xml` 的 `project.build.outputTimestamp` pin、Maven-version 唯一 truth
（無第二份 version 常數；`--expected-version` 僅 fail-closed 比對）、clean lifecycle
（不重用 developer `target/`）、manifest 欄位（sourceCommit／artifactSha256／Java／
procedure／Flyway highest／dependency fingerprint／corpus／createdAt／runIdentity，
無 secret／path／workspace data）、deterministic dependency TSV（`dependency:list
-Dsort=true`，較弱選項，非 console log 貼上）、bundle hygiene（無 DB／vault／archive／
Graph／env／key）、clean-install 只用 candidate JAR（不用 `spring-boot:run`）、
backup→fresh-root restore 重用 #418 contract 並針對 candidate 重驗、native pinned
v0.1.9＋雙平台 checksum（無 `latest` 浮動；缺失為 typed unavailable）、release notes
SUPPORTED／CANDIDATE／NOT SUPPORTED（不把 Mode 2／OCR／MCP write 升格）、workflow
`workflow_dispatch` only＋`contents: read`（無 tag／Release／publish 副作用；failure／
skip 不產 READY）。

Executable procedure authority 是 `scripts/build-release-candidate.sh`
（`release-candidate-procedure-v1`）、`scripts/verify-reproducible-build.sh`
（兩次 clean build bit-identical）、`scripts/generate-dependency-inventory.sh`、
`scripts/check-release-bundle-hygiene.sh`、`scripts/clean-install-smoke.sh`
（只用 candidate JAR＋temp root；shutdown 無 orphan／locked DB）、
`scripts/candidate-backup-restore-smoke.sh`（candidate clean install→bounded
fixture→backup→fresh root restore→same candidate restart→Flyway／currentness／
readiness→chunks／retrieval 可讀；workspace 絕對路徑經 operator rewiring 遷移，
非 user-flow shortcut）、`scripts/browser-first-mile-smoke.sh`（#454 §C：驗證 exact candidate JAR
內含 #450 `[hidden]` authority＋#451 lifecycle／parseStatus 雙投影；manual 層見
`docs/release/v0.1.1-browser-smoke-checklist.md`，不導入 headless framework）、
`scripts/check-release-readiness.sh`（消費 #429＋#454 §B
`target/release-evidence/*-product-acceptance.json`（version-agnostic glob；FAIL→NO-GO、
SKIP／missing→CONDITIONAL 阻止 READY；#456 R4：強制單一 manifest/bundle、manifest
version == Maven、現行 artifact SHA == manifest、逐份 report `sourceCommit` ==
manifest `sourceCommit`，任一缺失／格式錯誤／不一致即 NO-GO；READY 後仍需 A2 human
auth 才可 publish），
 文件見 `docs/release/release-candidate-procedure-v1.md`、
 `docs/release/native-capability-matrix.md`、
 `docs/release/v0.3.2-release-notes.md`（最新已發布版本；`v0.1.0-release-notes.md`／`v0.1.1-release-notes.md`／`v0.2.0-release-notes.md`／`v0.2.1-release-notes.md`／`v0.3.0-release-notes.md`／`v0.3.1-release-notes.md` 為歷史已發布 source）、
 `docs/release/v0.1.1-browser-smoke-checklist.md`（v0.1.1 historical source），workflow 為
`.github/workflows/release-candidate.yml`（retention 14 天，無 secrets）。

## Release identity 單一真相測試責任（#456)

R1–R4 把版本、artifact、report 與 manifest 收斂為 fail-closed 單一真相：

- `system.ApplicationVersionTest`（unit）：runtime 版本等於 `pom.xml` project
  version（direct child，非 parent starter 版號）；`target/classes/version.properties`
  過濾值一致；source 模板為 `@project.version@` 佔位符；拒絕未過濾／空白版本。
  `system.SystemStatusService` 不得再含版本常數（由
  `ReleaseCandidateContractTest.runtimeVersionMatchesMavenIdentity` 靜態鎖定）。
- `release.ReleaseIdentityShellContractTest`（contract）：執行 hermetic 的
  `scripts/tests/test-release-identity.sh`（無 Maven／無網路／temp fixture），覆蓋
  mtime 無關的 exact 解析、相對／絕對路徑一致且不依賴 `$OLDPWD`、stale 內部版本、
  sidecar 過期交換、report/manifest commit 交叉比對、單一 manifest/bundle
  歧義 fail-closed（challenge cases 2–7），以及 #458 的 exact resolver
 （stale mtime 下仍選 Maven candidate、explicit 重驗、sidecar 缺席 warn-only／
  存在必驗、SHA 交換 fail-closed）。
- `release.ReleaseCandidateContractTest`（單元測試）：從版本化 release notes 的「發布狀態：PUBLISHED」標記推導最新已發布版本，並要求 `pom.xml` 專案根元素的 `version` 高於該版本，拒絕目前 `main` 同版或版本倒退；此標記只記錄發布狀態，不是建置／執行期版本來源。另檢查發布腳本與 GitHub Actions 設定不會把目前開發版另行硬編為版本來源。
- `scripts/tests/test-release-identity.sh` 加入 `0.2.2` 精確候選 JAR 解析測試資料：版本由呼叫端 Maven 版本指定；較舊或錯誤檔名仍 fail closed，且不依賴 mtime。
- `scripts/clean-install-smoke.sh` 在 booted candidate 上證明 runtime ==
  manifest `Implementation-Version` == `app.version` == Maven（R1 packaged
  證明；challenge case 1 的執行期側）。
- `scripts/run-product-acceptance.sh`（R2）、`scripts/browser-first-mile-smoke.sh`
  （R3）、`scripts/check-release-readiness.sh`（R4）的結構契約（無 `ls -t` 挑選、
  canonicalize 呼叫點、sourceCommit 比對點、單一 manifest 要求）由
  `ReleaseCandidateContractTest` 靜態鎖定；#458 起 Browser packaged smoke、
  clean-install smoke、backup/restore smoke 皆重用
  `release_identity_resolve_candidate_jar`＋
  `release_identity_verify_candidate_sidecar_if_present` 的同一 exact artifact
  identity contract（無 `ls -t`／`head -1`、Maven 推導檔名、啟動前驗內部雙版本
  與 sidecar；無 sidecar 為明確較弱模式，readiness 仍拒絕 READY），由
  `candidateSmokeGatesShareTheExactResolverWithoutMtime` 鎖定；共用實作唯一來源是
  `scripts/release-identity.sh`（五個 consumer 皆 source 它，由
  `releaseIdentityHelpersAreSingleSourcedAndTested` 鎖定）。
- 本 Issue 不重發／重建 `v0.1.1`，不觸碰任何既有 tag／Release／assets。

受影響測試與 release dry run（`target/` 為 git-ignored evidence）：

```bash
mvn -Dtest='ApplicationVersionTest,ReleaseCandidateContractTest,ReleaseIdentityShellContractTest' test -Pfast
sh scripts/tests/test-release-identity.sh
sh scripts/build-release-candidate.sh --allow-dirty
sh scripts/clean-install-smoke.sh
sh scripts/browser-first-mile-smoke.sh
sh scripts/browser-first-mile-smoke.sh --jar target/release-candidate/llm-wiki-km-*.jar
sh scripts/run-product-acceptance.sh --skip-build
sh scripts/check-release-readiness.sh
mvn test -Pfast
mvn clean verify -Pfull
git diff --check
```

## v0.1.1 patch acceptance 測試責任（#454)

`acceptance.ProductAcceptanceHarness.documentAnalysisJourney` 是 #429 ownership 上的 additive hardening，
不另造第二套 acceptance framework：fresh-workspace blocking journey 經 production
workspace／inbox／extraction／analysis public／application boundary
（`GET /api/v1/analysis/readiness` → `POST /api/v1/analysis/jobs` → bounded poll
`GET /api/v1/analysis/jobs/{jobId}`），驗證 prompt 由 bootstrap 自動存在（`promptStatus=READY`）、
readiness `analysisReady=true`（`provider=stub`／`model=offline` production offline fallback）、
extract `parseStatus=PROCESSED`、job `successCount>0`／`failedCount=0`。Harness 禁止直接
`Files.write` prompt、禁止直接 INSERT `setting`／`document_analysis`／`processing_job`；
missing／invalid prompt typed regression 仍由 #448 suites 持有。

Browser first-mile 為三層 evidence（single source of truth 見
`docs/release/v0.1.1-browser-smoke-checklist.md`）：Node contracts
（`hidden-visibility.test.mjs`＋`inbox-ui.test.mjs`，PR Fast 持有 mutually-exclusive empty state
與 dual-state projection）＋ packaged-artifact content gate
（`browser-first-mile-smoke.sh`，exact candidate JAR 的 `BOOT-INF/classes/static/` 必須含修正 bits）
＋ bounded manual checklist（exact artifact＋clean root＋fresh workspace，無 DOM／DB 偽造）。
無 headless real-browser 即無法可靠防回歸的具體 evidence 出現前，不導入 Playwright／Selenium。

受影響測試與 release dry run：

```bash
mvn -Dtest='ReleaseCandidateContractTest' test -Pfast
sh scripts/build-release-candidate.sh --allow-dirty
sh scripts/verify-reproducible-build.sh --allow-dirty
sh scripts/clean-install-smoke.sh
sh scripts/candidate-backup-restore-smoke.sh
sh scripts/browser-first-mile-smoke.sh
sh scripts/run-product-acceptance.sh --skip-build
sh scripts/check-release-readiness.sh
mvn test -Pfast
mvn clean verify -Pfull
git diff --check
```

### Retrieval miss 五分類評測（#568／#575）

`rag.RetrievalMissAttributionEvaluationIntegrationTest`（integration tier）以
`retrieval-miss-attribution-corpus-v1` 驅動真實 FTS、Source readiness gate、Direct Search 與
Ask-facing Retrieval Inspector，將 miss 唯一歸因為 `INDEX_READINESS`、`QUERY_PROJECTION`、
`RANKING_WINDOW`、`AUTHORITY_REJECT` 或 `CORPUS_MISMATCH`。它量測 candidate/final evidence
presence、recall@8、budget disposition 與 stable rejection reason，並以兩個 evaluation-only
bounded lever（exact anchor、保留產品脈絡的 protected rewrite）重現 deterministic human-like
miss 的 before/after；production query transform、rerank、fusion、context defaults 都由 executable
assertions 鎖定。報告寫入
`target/quality-reports/retrieval-miss-attribution-v1.{json,md}`。完整 contract、gate matrix 與重跑
方式見 `docs/development/issue-575-retrieval-miss-attribution-evaluation.md`。

### Scoped Ask query projection corrective（#605）

`search.ScopedDocumentQueryFallbackPolicyTest`（contract tier）鎖定
`scoped-document-query-fallback-v2` 的 exact technical-anchor preservation、document-local
term retention（無 hard-coded prefix/suffix allowlist）、多種真人 paraphrase／filler／語序與
拒絕任意 broadening／single-bigram 擴張。`rag.ScopedDocumentLexicalFallbackIntegrationTest`（integration tier）走真實
upload／extraction／chunk／FTS，持有 selected-document candidate/Evidence、CJK、#568
`QUERY_PROJECTION` shapes、filename-only non-evidence、original-query traceability，以及
foreign/stale/superseded/deleted fail-closed。Browser 的 zero-hit/provider-insufficient copy 由
`src/test/js/ask-ui.test.mjs` 持有；backend safe counts/status 由 `ai.ask.AskServiceTest` 持有。
完整決策、候選比較與 criterion evidence 見
`docs/development/issue-605-scoped-ask-query-projection.md`。

## Git 公開內容安全關卡（#578）

PR Metadata 除既有 PR metadata／語言治理外，還必須執行 repository public-content hygiene gate。CI 同時跑 tracked tree 與 PR changed-file 模式；任一 finding 或 scanner 執行失敗都不得視為通過。

本機 commit 前可用 staged 模式先檢查。掃描類別、placeholder allowlist、privacy-safe log 與 release-bundle hygiene 分工，統一記錄於 `docs/development/repository-public-hygiene.md`。
