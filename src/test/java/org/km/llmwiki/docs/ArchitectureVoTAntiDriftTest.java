package org.km.llmwiki.docs;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Architecture Version-of-Truth anti-drift guard (#424 §C).
 *
 * <p>Locks the known drift classes that reappeared right after #410: stale
 * fixed migration ranges presented as latest truth, finished Remote Deployment
 * work still described as unfinished, missing security/deployment navigation,
 * regressed normalization semantics, and wrongly promoted public bindings.
 * The guard only reads current-doc wording and legacy frozen markers — it
 * never asserts runtime behavior and never promotes the VoT into a
 * schema/API authority. Any actual mismatch is still decided by Flyway,
 * Controllers, and tests.
 */
@Tag("unit")
class ArchitectureVoTAntiDriftTest {

    private static final Path ARCHITECTURE = Path.of("docs/architecture");
    private static final Path LEGACY = ARCHITECTURE.resolve("legacy");
    private static final Path GUIDE = Path.of("docs/guides/architecture-learning-guide.md");

    private static String read(Path file) throws Exception {
        assertThat(file).as("current doc %s must exist", file).exists();
        return Files.readString(file);
    }

    @Test
    void currentDocsClaimNoFixedMigrationRangeAsLatestTruth() throws Exception {
        // The executable truth is the Flyway directory; a fixed range string
        // would silently drift again on the next migration.
        assertThat(read(ARCHITECTURE.resolve("system-overview.md")))
                .as("system-overview must not present a fixed V-range as latest truth")
                .doesNotContain("V1～V33");
        assertThat(read(ARCHITECTURE.resolve("schema.md")))
                .as("schema must not present a fixed V-range as latest truth")
                .doesNotContain("即 V1～V33");
        assertThat(read(GUIDE))
                .as("learning guide must not present a fixed V-range as latest truth")
                .doesNotContain("V1～V33 chain");
    }

    @Test
    void remoteDeploymentIsNotDescribedAsUnfinishedWork() throws Exception {
        assertThat(read(ARCHITECTURE.resolve("use-cases.md")))
                .as("use-cases must not leave Remote Deployment with the finished #393 owner")
                .doesNotContain("由 #393 持有");
    }

    @Test
    void securityAndDeploymentHoldersStayNavigable() throws Exception {
        assertThat(read(ARCHITECTURE.resolve("api.md")))
                .as("api navigation must reach the owner session holder")
                .contains("owner/session");
        assertThat(read(ARCHITECTURE.resolve("api.md")))
                .as("api navigation must reach the deployment readiness holder")
                .contains("/api/v1/system/deployment");
        assertThat(read(ARCHITECTURE.resolve("capability-map.md")))
                .as("capability map must own the security boundary")
                .contains("web/security");
        assertThat(read(ARCHITECTURE.resolve("capability-map.md")))
                .as("capability map must own the deployment readiness")
                .contains("DeploymentReadinessController");
    }

    @Test
    void normalizationCurrentSemanticsDoNotRegress() throws Exception {
        assertThat(read(ARCHITECTURE.resolve("schema.md")))
                .as("schema must keep the selected-Cf production default")
                .contains("normalization-policy-v2-selected-cf-strip");
        assertThat(read(GUIDE))
                .as("learning guide must keep the normalization rollback target")
                .contains("normalization-policy-v1-current");
    }

    @Test
    void publicBindingsAreNeverPromotedToSupported() throws Exception {
        String useCases = read(ARCHITECTURE.resolve("use-cases.md"));
        assertThat(useCases)
                .as("use-cases must keep public HTTPS a candidate")
                .contains("CANDIDATE");
        assertThat(useCases)
                .as("use-cases must keep direct raw bind rejected")
                .contains("REJECT");
    }

    @Test
    void issueLineageStaysLinked() throws Exception {
        assertThat(read(ARCHITECTURE.resolve("use-cases.md")))
                .as("use-cases must link the deployment adoption lineage")
                .contains("#417");
        assertThat(read(ARCHITECTURE.resolve("use-cases.md")))
                .as("use-cases must link the ingress correctness gate")
                .contains("#422");
        assertThat(read(ARCHITECTURE.resolve("system-overview.md")))
                .as("system-overview must link the credential hardening")
                .contains("#423");
    }

    @Test
    void legacySnapshotsStayFrozenHistorical() throws Exception {
        List<Path> frozen;
        try (Stream<Path> paths = Files.walk(LEGACY)) {
            frozen = paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".md"))
                    .toList();
        }
        assertThat(frozen).as("legacy snapshots must exist").isNotEmpty();
        for (Path snapshot : frozen) {
            String text = Files.readString(snapshot);
            assertThat(text)
                    .as("%s must stay a frozen HISTORICAL snapshot", snapshot)
                    .contains("HISTORICAL");
        }
    }

    // --- #733: documentation endpoint truthfulness -------------------------
    // CURRENT docs must not teach endpoints that do not exist, and the
    // explicitly non-current lists must not mislabel real routes. Routes are
    // enumerated from controller source annotations (including fully
    // qualified mapping annotations); this guard reads source text only and
    // never becomes a second API authority.

    private record Route(String method, String template) {
    }

    private static final Pattern BASE_MAPPING =
            Pattern.compile("@(?:[\\w.]+\\.)?RequestMapping\\(\\s*\"([^\"]*)\"");
    private static final Pattern METHOD_MAPPING = Pattern.compile(
            "@(?:[\\w.]+\\.)?(Get|Post|Put|Delete|Patch)Mapping(?:\\(\\s*\"([^\"]*)\"\\s*\\))?");
    private static final Pattern CURL_API_PATH =
            Pattern.compile("127\\.0\\.0\\.1:8765(/api/v1[^\\s\"'\\\\?]*)");
    private static final Pattern CURL_METHOD = Pattern.compile("-X\\s+(GET|POST|PUT|DELETE|PATCH)");
    private static final Pattern LISTED_ROUTE =
            Pattern.compile("\\b(GET|POST|PUT|DELETE|PATCH)\\s+(/api/v1[^\\s`、，）]*)");

    private static List<Route> controllerRoutes() throws Exception {
        List<Route> routes = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(Path.of("src/main/java"))) {
            for (Path file : paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                if (!Pattern.compile("@RestController(?!Advice)\\b").matcher(source).find()) {
                    continue;
                }
                Matcher base = BASE_MAPPING.matcher(source);
                assertThat(base.find()).as("%s must declare a base mapping", file).isTrue();
                String basePath = base.group(1);
                Matcher methods = METHOD_MAPPING.matcher(source);
                while (methods.find()) {
                    String sub = methods.group(2) == null ? "" : methods.group(2);
                    routes.add(new Route(methods.group(1).toUpperCase(), basePath + sub));
                }
            }
        }
        assertThat(routes).as("controller routes must be enumerable").isNotEmpty();
        return routes;
    }

    private static boolean matches(List<Route> routes, String method, String path) {
        String[] actual = path.split("/");
        for (Route route : routes) {
            if (!route.method().equals(method)) {
                continue;
            }
            String[] template = route.template().split("/");
            if (template.length != actual.length) {
                continue;
            }
            boolean same = true;
            for (int i = 0; i < template.length; i++) {
                boolean variable = template[i].startsWith("{") && template[i].endsWith("}");
                boolean listedVariable = actual[i].startsWith("{") && actual[i].endsWith("}");
                if (!variable && !listedVariable && !template[i].equals(actual[i])) {
                    same = false;
                    break;
                }
            }
            if (same) {
                return true;
            }
        }
        return false;
    }

    private static List<Path> currentDocs() throws Exception {
        List<Path> docs = new ArrayList<>();
        docs.add(Path.of("README.md"));
        for (Path dir : List.of(Path.of("docs/guides"), ARCHITECTURE)) {
            try (Stream<Path> paths = Files.list(dir)) {
                paths.filter(path -> path.toString().endsWith(".md")).forEach(docs::add);
            }
        }
        return docs;
    }

    @Test
    void currentDocCurlPathsMapToRealControllerRoutes() throws Exception {
        List<Route> routes = controllerRoutes();
        int checked = 0;
        for (Path doc : currentDocs()) {
            for (String line : read(doc).split("\\n")) {
                if (!line.contains("curl")) {
                    continue;
                }
                Matcher path = CURL_API_PATH.matcher(line);
                if (!path.find()) {
                    continue;
                }
                Matcher method = CURL_METHOD.matcher(line);
                String httpMethod = method.find() ? method.group(1) : "GET";
                checked++;
                assertThat(matches(routes, httpMethod, path.group(1)))
                        .as("%s teaches %s %s, which must be a real controller route",
                                doc, httpMethod, path.group(1))
                        .isTrue();
            }
        }
        assertThat(checked).as("guard must actually check documented curl paths").isGreaterThan(10);
    }

    @Test
    void nonCurrentListsContainNoRealControllerRoute() throws Exception {
        List<Route> routes = controllerRoutes();
        String api = read(ARCHITECTURE.resolve("api.md"));
        String apiSection = api.substring(api.indexOf("## 明確非 current"));
        String capability = read(ARCHITECTURE.resolve("capability-map.md"));
        String capabilitySection = capability.substring(capability.indexOf("## 明確非 owner"));
        for (String section : List.of(apiSection, capabilitySection)) {
            Matcher listed = LISTED_ROUTE.matcher(section);
            while (listed.find()) {
                assertThat(matches(routes, listed.group(1), listed.group(2)))
                        .as("non-current list entry %s %s must not be a real controller route",
                                listed.group(1), listed.group(2))
                        .isFalse();
            }
        }
    }

    @Test
    void endpointGuardRejectsKnownFakePaths() throws Exception {
        // Fail-closed proof: the exact fake endpoints #733 removed, and a
        // planted fake, must not match any real route.
        List<Route> routes = controllerRoutes();
        assertThat(matches(routes, "GET", "/api/v1/semantic/health")).isFalse();
        assertThat(matches(routes, "GET", "/api/v1/graph/health")).isFalse();
        assertThat(matches(routes, "GET", "/api/v1/planted-fake/health")).isFalse();
        assertThat(matches(routes, "GET", "/api/v1/search/index/embedding/readiness")).isTrue();
        assertThat(matches(routes, "GET", "/api/v1/graph/projection/readiness")).isTrue();
        assertThat(matches(routes, "PUT", "/api/v1/workspaces/current")).isTrue();
        assertThat(matches(routes, "DELETE", "/api/v1/inbox/files/{id}")).isTrue();
    }
}
