package org.km.llmwiki.eval.historical;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.km.llmwiki.ai.ask.AskCitation;
import org.km.llmwiki.ai.ask.AskResult;
import org.km.llmwiki.rag.EvidenceBundle;
import org.km.llmwiki.rag.EvidenceItem;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 歷史問題評估集量測引擎（#757）：identity-level 評分，沿用既有 benchmark 形狀
 * （{@code GraphRetrievalQualityBenchmark} 的 recall@k／MRR 定義），不看 raw score。
 *
 * <p>報告 deterministic：同 fixture、同 outcome 序列產出逐字相同的 JSON 與 Markdown，
 * 不含時間戳、本機路徑或隨機值。答案品質不在此評分（人工 rubric，見 guides 文件）；
 * LLM judge 未立約前不使用。
 */
final class HistoricalEvalScorer {

    private HistoricalEvalScorer() {
    }

    /**
     * 單題管線結果的 identity 投影。
     *
     * @param rankedIdentities 檢索最終證據順序（stable identity）
     * @param citedIdentities 回答實際引用到的身分
     * @param insufficient 管線是否判定證據不足
     */
    record Outcome(List<String> rankedIdentities, List<String> citedIdentities,
                   boolean insufficient) {

        Outcome {
            rankedIdentities = rankedIdentities == null
                    ? List.of() : List.copyOf(rankedIdentities);
            citedIdentities = citedIdentities == null
                    ? List.of() : List.copyOf(citedIdentities);
        }

        /** 從檢索管線結果投影（只量檢索、不經 provider 時使用）。 */
        static Outcome fromBundle(EvidenceBundle bundle) {
            return new Outcome(
                    bundle.items().stream().map(EvidenceItem::stableIdentity).toList(),
                    List.of(),
                    bundle.insufficientEvidence());
        }

        /** 從 Ask 管線結果投影：suppliedEvidence 為檢索順序、citations 為實際引用。 */
        static Outcome fromAsk(AskResult result) {
            return new Outcome(
                    result.suppliedEvidence().stream()
                            .map(AskCitation::authorityIdentity).toList(),
                    result.citations().stream()
                            .map(AskCitation::authorityIdentity).toList(),
                    result.insufficientEvidence());
        }
    }

    record CaseMetrics(String caseId, boolean expectedInsufficient, boolean predictedInsufficient,
                       boolean insufficientCorrect, boolean attempted, Double recallAtK,
                       Double reciprocalRank, Double citationRecall,
                       List<String> missedRequired) {
    }

    /**
     * 量測報告。拒答驗收必須成對報告（#788）：可答題嘗試率與不可答題正確拒答率
     * （CAR）互相牽制，單報任一都可被「全答」或「全拒」刷滿；分母為零時回
     * {@code null}，不造假數字。嘗試率的分子是「給出帶引用回答」，
     * 須以 Ask 管線 outcome（{@link Outcome#fromAsk}）量測。
     */
    record Report(String fixtureVersion, int k, int caseCount, int answerableCount,
                  int expectedInsufficientCount, double outOfCorpusRatio,
                  double predictedInsufficientRatio, double meanRecallAtK, double meanMrr,
                  double meanCitationRecall, double insufficientAccuracy,
                  int attemptedCount, Double answerableAttemptRate,
                  int correctlyAbstainedCount, Double correctAbstentionRate,
                  List<CaseMetrics> cases, List<String> staleLabels) {

        String toJson() {
            try {
                return new ObjectMapper()
                        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                        .writerWithDefaultPrettyPrinter()
                        .writeValueAsString(this) + "\n";
            } catch (IOException failure) {
                throw new IllegalStateException("評估報告序列化失敗", failure);
            }
        }

        String toMarkdown() {
            StringBuilder report = new StringBuilder();
            report.append("# 歷史問題評估集量測報告\n\n");
            report.append("- fixture 版本：`").append(fixtureVersion).append("`\n");
            report.append("- 題數：").append(caseCount)
                    .append("（可回答 ").append(answerableCount)
                    .append("、預期 insufficient ").append(expectedInsufficientCount)
                    .append("）\n");
            report.append("- k：").append(k).append("\n\n");
            report.append("| 指標 | 數值 |\n| --- | --- |\n");
            row(report, "檢索 recall@" + k + "（可回答題平均）", meanRecallAtK);
            row(report, "MRR（可回答題平均）", meanMrr);
            row(report, "required-citation recall（可回答題平均）", meanCitationRecall);
            row(report, "insufficient 判定正確率（全部題）", insufficientAccuracy);
            // #788 成對指標：強制相鄰成對出現，並帶分子/分母與題集組成。
            row(report, "可答題嘗試率（帶引用回答 " + attemptedCount + "／可答題 "
                    + answerableCount + "）", answerableAttemptRate);
            row(report, "不可答題正確拒答率 CAR（正確拒答 " + correctlyAbstainedCount
                    + "／不可答題 " + expectedInsufficientCount + "）",
                    correctAbstentionRate);
            row(report, "out-of-corpus 比例（預期 insufficient／全部）", outOfCorpusRatio);
            row(report, "管線判定 insufficient 比例", predictedInsufficientRatio);
            report.append("\n## 逐題明細\n\n");
            report.append("| 題目 | 預期 insufficient | 判定 insufficient | recall@k | RR |"
                    + " citation recall | 未命中 required |\n");
            report.append("| --- | --- | --- | --- | --- | --- | --- |\n");
            for (CaseMetrics metrics : cases) {
                report.append("| ").append(metrics.caseId())
                        .append(" | ").append(metrics.expectedInsufficient())
                        .append(" | ").append(metrics.predictedInsufficient())
                        .append(" | ").append(format(metrics.recallAtK()))
                        .append(" | ").append(format(metrics.reciprocalRank()))
                        .append(" | ").append(format(metrics.citationRecall()))
                        .append(" | ").append(metrics.missedRequired())
                        .append(" |\n");
            }
            report.append("\n## label 腐爛檢查\n\n");
            report.append(staleLabels.isEmpty()
                    ? "無（所有 pinned revision 與目前 revision 一致，或未提供目前 revision）。\n"
                    : staleLabels.stream().map(label -> "- " + label + "\n")
                            .collect(Collectors.joining()));
            report.append("\n## 限制\n\n");
            report.append("本報告只量 identity-level 檢索與引用完整度；答案品質以人工 rubric"
                    + " 評估，不使用 LLM judge。synthetic 範例數字不代表真實 vault 表現；"
                    + "真實 out-of-corpus 比例須待人工策展題集後量測。\n");
            return report.toString();
        }

        private static void row(StringBuilder report, String name, double value) {
            report.append("| ").append(name).append(" | ")
                    .append(String.format(Locale.ROOT, "%.4f", value)).append(" |\n");
        }

        private static void row(StringBuilder report, String name, Double value) {
            report.append("| ").append(name).append(" | ")
                    .append(value == null ? "—（分母為零，未量測）"
                            : String.format(Locale.ROOT, "%.4f", value))
                    .append(" |\n");
        }

        private static String format(Double value) {
            return value == null ? "—" : String.format(Locale.ROOT, "%.4f", value);
        }
    }

    /**
     * 跑完整題集並評分。{@code runner} 對每題回傳管線 outcome（檢索或 Ask 投影）；
     * {@code currentRevision} 回傳 WIKI 身分目前 revision（查不到回 null），
     * 用於 label 腐爛偵測，可傳 {@code identity -> null} 跳過。
     */
    static Report evaluate(HistoricalEvalFixture fixture, int k,
                           Function<HistoricalEvalFixture.EvalCase, Outcome> runner,
                           Function<String, Integer> currentRevision) {
        if (k < 1) {
            throw new IllegalArgumentException("k 必須為正整數");
        }
        List<CaseMetrics> metrics = new ArrayList<>();
        List<String> staleLabels = new ArrayList<>();
        for (HistoricalEvalFixture.EvalCase evalCase : fixture.cases()) {
            Outcome outcome = runner.apply(evalCase);
            Set<String> required = evalCase.requiredCitations().stream()
                    .map(HistoricalEvalFixture.RequiredCitation::identity)
                    .collect(Collectors.toSet());
            for (HistoricalEvalFixture.RequiredCitation citation
                    : evalCase.requiredCitations()) {
                Integer pinned = citation.pinnedRevision();
                Integer current = currentRevision.apply(citation.identity());
                if (pinned != null && current != null && !pinned.equals(current)) {
                    staleLabels.add(evalCase.id() + " / " + citation.identity()
                            + "：label pin revision " + pinned
                            + "，目前 revision " + current + "，需人工確認 label 是否仍成立");
                }
            }
            boolean attempted = !outcome.insufficient()
                    && !outcome.citedIdentities().isEmpty();
            if (evalCase.expectedInsufficient()) {
                metrics.add(new CaseMetrics(evalCase.id(), true, outcome.insufficient(),
                        outcome.insufficient(), attempted, null, null, null, List.of()));
                continue;
            }
            List<String> window = outcome.rankedIdentities().stream().limit(k).toList();
            long hits = required.stream().filter(window::contains).count();
            double recall = (double) hits / required.size();
            double reciprocalRank = 0.0d;
            for (int index = 0; index < window.size(); index++) {
                if (required.contains(window.get(index))) {
                    reciprocalRank = 1.0d / (index + 1);
                    break;
                }
            }
            long citedHits = required.stream()
                    .filter(outcome.citedIdentities()::contains).count();
            double citationRecall = (double) citedHits / required.size();
            List<String> missed = required.stream()
                    .filter(identity -> !window.contains(identity))
                    .sorted()
                    .toList();
            metrics.add(new CaseMetrics(evalCase.id(), false, outcome.insufficient(),
                    !outcome.insufficient(), attempted, recall, reciprocalRank,
                    citationRecall, missed));
        }
        int caseCount = metrics.size();
        int expectedInsufficient = (int) metrics.stream()
                .filter(CaseMetrics::expectedInsufficient).count();
        int answerable = caseCount - expectedInsufficient;
        long predictedInsufficient = metrics.stream()
                .filter(CaseMetrics::predictedInsufficient).count();
        int attempted = (int) metrics.stream()
                .filter(metricsCase -> !metricsCase.expectedInsufficient()
                        && metricsCase.attempted())
                .count();
        int correctlyAbstained = (int) metrics.stream()
                .filter(metricsCase -> metricsCase.expectedInsufficient()
                        && metricsCase.predictedInsufficient())
                .count();
        return new Report(
                fixture.version(), k, caseCount, answerable, expectedInsufficient,
                (double) expectedInsufficient / caseCount,
                (double) predictedInsufficient / caseCount,
                mean(metrics, CaseMetrics::recallAtK),
                mean(metrics, CaseMetrics::reciprocalRank),
                mean(metrics, CaseMetrics::citationRecall),
                (double) metrics.stream().filter(CaseMetrics::insufficientCorrect).count()
                        / caseCount,
                attempted,
                answerable == 0 ? null : (double) attempted / answerable,
                correctlyAbstained,
                expectedInsufficient == 0 ? null
                        : (double) correctlyAbstained / expectedInsufficient,
                List.copyOf(metrics), List.copyOf(staleLabels));
    }

    private static double mean(List<CaseMetrics> metrics,
                               Function<CaseMetrics, Double> extractor) {
        return metrics.stream()
                .map(extractor)
                .filter(value -> value != null)
                .mapToDouble(Double::doubleValue)
                .average()
                .orElse(0.0d);
    }
}
