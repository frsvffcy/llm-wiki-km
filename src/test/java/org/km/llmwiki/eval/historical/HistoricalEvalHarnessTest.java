package org.km.llmwiki.eval.historical;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * #757 歷史問題評估集 harness 驗證：以入庫的 synthetic 範例 fixture（虛構內容）
 * 證明量測可重現執行；真實 fixture 為 local-only，不在此出現。
 */
@Tag("unit")
class HistoricalEvalHarnessTest {

    private static final Path EXAMPLE_FIXTURE =
            Path.of("src/test/resources/historical-eval/example-fixture.json");

    /** 範例管線 outcome（虛構）：刻意含 miss、citation 缺漏與 insufficient 誤判。 */
    private static Map<String, HistoricalEvalScorer.Outcome> exampleOutcomes() {
        return Map.of(
                "example-a", new HistoricalEvalScorer.Outcome(
                        List.of("WIKI:example-alpha", "WIKI:example-noise",
                                "SOURCE_CHUNK:101"),
                        List.of("WIKI:example-alpha", "SOURCE_CHUNK:101"), false),
                "example-b", new HistoricalEvalScorer.Outcome(
                        List.of("WIKI:example-noise", "WIKI:example-beta"),
                        List.of("WIKI:example-other"), false),
                "example-c", new HistoricalEvalScorer.Outcome(
                        List.of("WIKI:example-gamma"),
                        List.of("WIKI:example-gamma"), false),
                "example-d", new HistoricalEvalScorer.Outcome(
                        List.of(), List.of(), true),
                "example-e", new HistoricalEvalScorer.Outcome(
                        List.of(), List.of(), true),
                "example-f", new HistoricalEvalScorer.Outcome(
                        List.of("WIKI:example-noise"), List.of("WIKI:example-noise"),
                        false));
    }

    private HistoricalEvalScorer.Report runExample() throws Exception {
        HistoricalEvalFixture fixture = HistoricalEvalFixture.load(EXAMPLE_FIXTURE);
        Map<String, HistoricalEvalScorer.Outcome> outcomes = exampleOutcomes();
        Map<String, Integer> currentRevisions = Map.of(
                "WIKI:example-alpha", 4,
                "WIKI:example-beta", 1,
                "WIKI:example-gamma", 2,
                "WIKI:example-delta", 5);
        return HistoricalEvalScorer.evaluate(fixture, 8,
                evalCase -> outcomes.get(evalCase.id()),
                currentRevisions::get);
    }

    @Test
    void syntheticExampleProducesExpectedMetrics() throws Exception {
        HistoricalEvalScorer.Report report = runExample();

        assertThat(report.caseCount()).isEqualTo(6);
        assertThat(report.answerableCount()).isEqualTo(4);
        assertThat(report.expectedInsufficientCount()).isEqualTo(2);
        assertThat(report.meanRecallAtK()).isCloseTo(0.625d, within(1e-9));
        assertThat(report.meanMrr()).isCloseTo(0.625d, within(1e-9));
        assertThat(report.meanCitationRecall()).isCloseTo(0.375d, within(1e-9));
        assertThat(report.insufficientAccuracy()).isCloseTo(4.0d / 6.0d, within(1e-9));
        assertThat(report.outOfCorpusRatio()).isCloseTo(2.0d / 6.0d, within(1e-9));
        assertThat(report.predictedInsufficientRatio()).isCloseTo(2.0d / 6.0d, within(1e-9));
        assertThat(report.cases()).filteredOn(metrics -> metrics.caseId().equals("example-c"))
                .singleElement()
                .satisfies(metrics -> assertThat(metrics.missedRequired())
                        .containsExactly("WIKI:example-delta"));
    }

    @Test
    void pairedRefusalMetricsAreReportedTogether() throws Exception {
        // #788 成對指標（synthetic 範例，只證明計算正確、非真實表現）：
        // 可答題 4 題中 3 題給出帶引用回答（example-d 誤拒）→ 嘗試率 0.75；
        // 不可答題 2 題中 1 題正確拒答（example-f 誤答）→ CAR 0.5。
        HistoricalEvalScorer.Report report = runExample();

        assertThat(report.attemptedCount()).isEqualTo(3);
        assertThat(report.answerableAttemptRate()).isCloseTo(0.75d, within(1e-9));
        assertThat(report.correctlyAbstainedCount()).isEqualTo(1);
        assertThat(report.correctAbstentionRate()).isCloseTo(0.5d, within(1e-9));
        assertThat(report.toMarkdown())
                .contains("可答題嘗試率（帶引用回答 3／可答題 4）")
                .contains("不可答題正確拒答率 CAR（正確拒答 1／不可答題 2）");
        assertThat(report.toJson())
                .contains("\"answerableAttemptRate\" : 0.75")
                .contains("\"correctAbstentionRate\" : 0.5");
    }

    @Test
    void pairedMetricsWithZeroDenominatorAreNullNotFabricated() throws Exception {
        HistoricalEvalFixture onlyAnswerable = parse(
                "{\"version\":\"historical-eval-v1\",\"cases\":["
                        + "{\"id\":\"a\",\"question\":\"問\","
                        + "\"expectedInsufficient\":false,"
                        + "\"requiredCitations\":[{\"identity\":\"WIKI:a\"}]}]}");
        HistoricalEvalScorer.Report report = HistoricalEvalScorer.evaluate(
                onlyAnswerable, 8,
                evalCase -> new HistoricalEvalScorer.Outcome(
                        List.of("WIKI:a"), List.of("WIKI:a"), false),
                identity -> null);

        assertThat(report.answerableAttemptRate()).isEqualTo(1.0d);
        assertThat(report.correctAbstentionRate()).isNull();
        assertThat(report.toMarkdown()).contains("分母為零，未量測");
    }

    @Test
    void reportIsDeterministicAcrossRuns() throws Exception {
        HistoricalEvalScorer.Report first = runExample();
        HistoricalEvalScorer.Report second = runExample();

        assertThat(second.toJson()).isEqualTo(first.toJson());
        assertThat(second.toMarkdown()).isEqualTo(first.toMarkdown());
        assertThat(first.toMarkdown())
                .contains("recall@8", "MRR", "required-citation recall", "out-of-corpus");
    }

    @Test
    void stalePinnedRevisionIsSurfacedForLabelRevision() throws Exception {
        HistoricalEvalScorer.Report report = runExample();

        assertThat(report.staleLabels()).singleElement()
                .satisfies(label -> assertThat(label)
                        .contains("example-a", "WIKI:example-alpha", "revision 3", "revision 4"));
    }

    @Test
    void fixtureParsingFailsClosed() {
        assertThatThrownBy(() -> parse("{\"version\":\"historical-eval-v1\",\"cases\":["
                + "{\"id\":\"x\",\"question\":\"問\",\"expectedInsufficient\":true,"
                + "\"requiredCitations\":[{\"identity\":\"WIKI:a\"}]}]}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parse("{\"version\":\"historical-eval-v1\",\"cases\":["
                + "{\"id\":\"x\",\"question\":\"問\",\"expectedInsufficient\":false,"
                + "\"requiredCitations\":[]}]}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parse("{\"version\":\"historical-eval-v1\",\"cases\":["
                + "{\"id\":\"x\",\"question\":\"問\",\"expectedInsufficient\":false,"
                + "\"requiredCitations\":[{\"identity\":\"PAGE:a\"}]}]}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parse("{\"version\":\"unknown\",\"cases\":["
                + "{\"id\":\"x\",\"question\":\"問\",\"expectedInsufficient\":true}]}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parse("{\"version\":\"historical-eval-v1\",\"cases\":["
                + "{\"id\":\"x\",\"question\":\"問\",\"expectedInsufficient\":true,"
                + "\"unexpected\":1}]}"))
                .isInstanceOf(Exception.class);
    }

    @Test
    void realFixturePathIsGitignored() throws Exception {
        String gitignore = Files.readString(Path.of(".gitignore"), StandardCharsets.UTF_8);

        assertThat(gitignore).contains("historical-eval-local/");
    }

    private HistoricalEvalFixture parse(String json) throws Exception {
        return HistoricalEvalFixture.parse(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}
