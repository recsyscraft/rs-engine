package org.recsyscraft.recommender.experiments.framework;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.recsyscraft.recommender.contracts.ExperimentAssignment;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.traffic.TrafficSplitter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

class ExperimentFrameworkTest {

    @TempDir Path directory;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String LAYER =
            "{\"schema_version\":1,\"name\":\"algo\",\"hash_base\":100,\"hash_seed\":\"seed\",\"conditions\":{\"lan\":\"zh\"},\"experiments\":["
                + "{\"name\":\"a\",\"bucket_start\":0,\"bucket_end\":50,\"params\":{\"algorithm\":\"a\"}},"
                + "{\"name\":\"b\",\"bucket_start\":50,\"bucket_end\":100,\"params\":{\"algorithm\":\"b\"}}]}";

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            result.put((String) pairs[i], pairs[i + 1]);
        }

        return result;
    }

    private void write(Path path, String file, Object value) throws Exception {
        Files.writeString(path.resolve(file), JSON.writeValueAsString(value));
    }

    private Path config(boolean launch) throws Exception {
        Path path = Files.createTempDirectory(directory, "exp");
        write(path, "default.parameters.json", map("chain", "default", "algorithm", "default"));
        write(
                path,
                "root.entry.json",
                map(
                        "schema_version",
                        1,
                        "domain_hash_base",
                        100,
                        "domain_hash_seed",
                        "root",
                        "launch_layers",
                        launch ? List.of("launch") : List.of(),
                        "domains",
                        List.of(
                                map(
                                        "name",
                                        "main",
                                        "bucket_start",
                                        0,
                                        "bucket_end",
                                        100,
                                        "layers",
                                        List.of("algo")))));
        write(
                path,
                "launch.json",
                map(
                        "schema_version",
                        1,
                        "name",
                        "launch",
                        "hash_base",
                        100,
                        "hash_seed",
                        "launch-seed",
                        "conditions",
                        map("lan", "zh"),
                        "experiments",
                        List.of(
                                map(
                                        "name",
                                        "baseline",
                                        "bucket_start",
                                        0,
                                        "bucket_end",
                                        100,
                                        "params",
                                        map("algorithm", "launch")))));
        Files.writeString(path.resolve("algo.json"), LAYER);

        return path;
    }

    private ObjectNode read(Path path, String file) throws Exception {
        return (ObjectNode) JSON.readTree(Files.readString(path.resolve(file)));
    }

    private MultiLayerExpFramework loaded(Path path) {
        MultiLayerExpFramework framework = new MultiLayerExpFramework();
        assertEquals(0, framework.loadConfig(path.toString()), framework.getLastLoadError());

        return framework;
    }

    private RequestContext request(String uid, String language, String forced) {
        return new RequestContext() {

            public String get(String key, String fallback) {
                if (key.equals("lan")) {
                    return language == null ? fallback : language;
                }

                if (key.equals("exp")) {
                    return forced == null ? fallback : forced;
                }

                return fallback;
            }

            public String getUid() {
                return uid;
            }
        };
    }

    private String userAt(int bucket) {
        for (int i = 0; i < 10000; i++) {
            String uid = "user" + i;
            if (RequestContext.getUidHash(uid + "seed", 100) == bucket) {
                return uid;
            }
        }

        throw new AssertionError("No sample UID found for bucket " + bucket);
    }

    @Test
    void launchIsAConditionalBaselineForAnonymousUsersAndNeverAnAssignment() throws Exception {
        MultiLayerExpFramework framework = loaded(config(true));
        SplitResult result = framework.split(request("", "zh", null));
        assertEquals(SplitResult.Status.ANONYMOUS, result.getStatus());
        assertEquals("launch", result.getParameters().getValue("algorithm"));
        assertEquals("launch:launch", result.getParameters().getSource("algorithm").toString());
        assertTrue(result.getExperiments().isEmpty());
        assertTrue(result.getAssignments().isEmpty());
        assertNull(result.getDomainName());
        assertEquals(
                "default",
                framework.split(request("", "en", null)).getParameters().getValue("algorithm"));
        assertEquals(
                SplitResult.Status.UNKNOWN_EXPERIMENT,
                framework.split(request("u", "zh", "baseline")).getStatus());
    }

    @Test
    void launchOverridesUseDeclarationOrderAndPreserveScalarTypes() throws Exception {
        Path path = config(true);
        ObjectNode root = read(path, "root.entry.json");
        root.putArray("launch_layers").add("launch").add("newuser");
        write(path, "root.entry.json", root);
        write(
                path,
                "newuser.json",
                map(
                        "schema_version",
                        1,
                        "name",
                        "newuser",
                        "hash_base",
                        1,
                        "hash_seed",
                        "unused",
                        "experiments",
                        List.of(
                                map(
                                        "name",
                                        "newuser-baseline",
                                        "bucket_start",
                                        0,
                                        "bucket_end",
                                        1,
                                        "params",
                                        map("algorithm", true)))));
        SplitResult result = loaded(path).split(request("", "zh", null));
        assertEquals(true, result.getParameters().getValue("algorithm"));
        assertEquals("launch:newuser", result.getParameters().getSource("algorithm").toString());
        assertTrue(result.getExperiments().isEmpty());
    }

    @Test
    void ordinaryEligibilityIsSharedAndForcedTrafficBypassesIt() throws Exception {
        MultiLayerExpFramework framework = loaded(config(true));
        Set<String> names = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            SplitResult result = framework.split(request("u" + i, "zh", null));
            assertEquals(1, result.getAssignments().size());
            names.add(result.getExperiments().get(0).getName());
            assertTrue(framework.split(request("u" + i, "en", null)).getExperiments().isEmpty());
        }

        assertEquals(Set.of("a", "b"), names);
        SplitResult forced = framework.split(request("", "en", "a"));
        assertEquals("a", forced.getParameters().getValue("algorithm"));
        assertTrue(forced.isForced());
        assertTrue(forced.isForcedExperimentMatched());
        assertNull(forced.getAssignments().get(0).getBucket());
        assertEquals("main", forced.getDomainName());
        assertNull(forced.getDomainBucket());
    }

    @Test
    void explicitHalfOpenBoundariesAndEmptyControlParametersPreserveMembership() throws Exception {
        Path path = config(true);
        ObjectNode layer = read(path, "algo.json");
        ((ObjectNode) layer.withArray("experiments").get(0)).put("bucket_end", 5);
        ObjectNode control = (ObjectNode) layer.withArray("experiments").get(1);
        control.put("bucket_start", 95);
        control.putObject("params");
        write(path, "algo.json", layer);
        MultiLayerExpFramework framework = loaded(path);
        for (int bucket : new int[] {0, 4, 5, 94, 95, 99}) {
            SplitResult result = framework.split(request(userAt(bucket), "zh", null));
            if (bucket < 5) {
                assertEquals("a", result.getExperiments().get(0).getName());
            } else if (bucket >= 95) {
                assertEquals("b", result.getExperiments().get(0).getName());
                assertEquals("launch", result.getParameters().getValue("algorithm"));
            } else {
                assertTrue(result.getExperiments().isEmpty());
                assertEquals("launch", result.getParameters().getValue("algorithm"));
            }

            if (!result.getAssignments().isEmpty()) {
                assertEquals(bucket, result.getAssignments().get(0).getBucket());
                assertFalse(result.getAssignments().get(0).isForced());
            }
        }
    }

    @Test
    void growingAndRemovingRangesDoNotMoveExistingOtherGroups() throws Exception {
        Path path = config(false);
        ObjectNode layer = read(path, "algo.json");
        ((ObjectNode) layer.withArray("experiments").get(0)).put("bucket_end", 1);
        ((ObjectNode) layer.withArray("experiments").get(1)).put("bucket_start", 99);
        write(path, "algo.json", layer);
        MultiLayerExpFramework framework = loaded(path);
        String a = userAt(0), b = userAt(99);
        assertEquals(
                "a", framework.split(request(a, "zh", null)).getExperiments().get(0).getName());
        assertEquals(
                "b", framework.split(request(b, "zh", null)).getExperiments().get(0).getName());
        ((ObjectNode) layer.withArray("experiments").get(0)).put("bucket_end", 5);
        ((ObjectNode) layer.withArray("experiments").get(1)).put("bucket_start", 95);
        write(path, "algo.json", layer);
        assertEquals(0, framework.reloadConfig(path.toString()));
        assertEquals(
                "a", framework.split(request(a, "zh", null)).getExperiments().get(0).getName());
        assertEquals(
                "b", framework.split(request(b, "zh", null)).getExperiments().get(0).getName());
        layer.withArray("experiments").remove(0);
        write(path, "algo.json", layer);
        assertEquals(0, framework.reloadConfig(path.toString()));
        assertTrue(framework.split(request(a, "zh", null)).getExperiments().isEmpty());
        assertEquals(
                "b", framework.split(request(b, "zh", null)).getExperiments().get(0).getName());
    }

    private void secondLayer(Path path) throws Exception {
        ObjectNode root = read(path, "root.entry.json");
        ((ObjectNode) root.withArray("domains").get(0)).putArray("layers").add("algo").add("ui");
        write(path, "root.entry.json", root);
        Files.writeString(
                path.resolve("ui.json"),
                LAYER.replace("\"algo\"", "\"ui\"")
                        .replace("\"seed\"", "\"ui-seed\"")
                        .replace("\"a\"", "\"ui-a\"")
                        .replace("\"b\"", "\"ui-b\""));
    }

    @Test
    void multiLayerOverridesRetainAllAssignmentsIncludingOverwrittenParameters() throws Exception {
        Path path = config(false);
        secondLayer(path);
        MultiLayerExpFramework framework = loaded(path);
        SplitResult result = framework.split(request("u", "en", "a,ui-b"));
        assertEquals(
                List.of("a", "ui-b"),
                result.getExperiments().stream()
                        .map(Experiment::getName)
                        .collect(java.util.stream.Collectors.toList()));
        assertEquals(2, result.getAssignments().size());
        assertEquals("ui-b", result.getParameters().getValue("algorithm"));
        assertEquals("exp:ui/ui-b", result.getParameters().getSource("algorithm").toString());
        assertTrue(result.getAssignments().stream().allMatch(ExperimentAssignment::isForced));
        assertThrows(UnsupportedOperationException.class, () -> result.getAssignments().clear());
    }

    @Test
    void malformedForcedListsFailAtomicallyAndNeverRewriteTheRequest() throws Exception {
        Path path = config(false);
        secondLayer(path);
        MultiLayerExpFramework framework = loaded(path);
        for (String forced : new String[] {"", "a,", "a,a", "a,b", ",a"}) {
            SplitResult result = framework.split(request("u", "zh", forced));
            assertEquals(SplitResult.Status.INVALID_FORCED_EXPERIMENTS, result.getStatus());
            assertTrue(result.getParameters().getParams().isEmpty());
            assertTrue(result.getAssignments().isEmpty());
        }

        Request req = new Request();
        req.set("uid", "u");
        req.set("exp", "a,missing");
        req.set("algorithm", "client");
        assertEquals(
                SplitResult.Status.UNKNOWN_EXPERIMENT,
                new TrafficSplitter(framework).split(req).getStatus());
        assertEquals("client", req.get("algorithm"));
        assertEquals(
                SplitResult.Status.NOT_INITIALIZED,
                new MultiLayerExpFramework().split(request("u", "zh", null)).getStatus());
    }

    @Test
    void forcedTargetsAcrossMutuallyExclusiveDomainsAreRejected() throws Exception {
        Path path = config(false);
        secondLayer(path);
        ObjectNode root = read(path, "root.entry.json");
        ObjectNode first = (ObjectNode) root.withArray("domains").get(0);
        first.put("bucket_end", 50);
        first.putArray("layers").add("algo");
        root.withArray("domains")
                .add(
                        JSON.valueToTree(
                                map(
                                        "name",
                                        "other",
                                        "bucket_start",
                                        50,
                                        "bucket_end",
                                        100,
                                        "layers",
                                        List.of("ui"))));
        write(path, "root.entry.json", root);
        MultiLayerExpFramework framework = loaded(path);
        assertEquals(
                SplitResult.Status.INVALID_FORCED_EXPERIMENTS,
                framework.split(request("u", "zh", "a,ui-a")).getStatus());
        assertEquals("other", framework.split(request("", "en", "ui-a")).getDomainName());
    }

    static Stream<String> invalidLayers() {
        return Stream.of(
                LAYER.replace("\"hash_base\":100", "\"hash_base\":0"),
                LAYER.replace("\"hash_base\":100", "\"hash_base\":100.5"),
                LAYER.replace("\"hash_base\":100", "\"hash_base\":2147483648"),
                LAYER.replace("\"bucket_start\":0", "\"bucket_start\":-1"),
                LAYER.replace("\"bucket_end\":50", "\"bucket_end\":0"),
                LAYER.replace("\"bucket_end\":100", "\"bucket_end\":101"),
                LAYER.replace("\"bucket_start\":50", "\"bucket_start\":49"),
                LAYER.replace("\"name\":\"b\"", "\"name\":\"a\""),
                LAYER.replace("\"name\":\"b\"", "\"name\":\"../b\""),
                LAYER.replace("\"schema_version\":1", "\"schema_version\":2"),
                LAYER.replace("\"schema_version\":1", "\"schema_version\":1,\"enable\":false"),
                LAYER.replace(
                        "\"schema_version\":1",
                        "\"schema_version\":1,\"diversion_type\":\"RANDOM\""),
                LAYER.replace("\"lan\":\"zh\"", "\"lan\":\"[\""),
                LAYER.replace("\"lan\":\"zh\"", "\"age\":{\"op\":\"approx\",\"value\":3}"),
                LAYER.replace(
                        "\"params\":{\"algorithm\":\"a\"}", "\"params\":{\"algorithm\":null}"),
                LAYER.replace("\"params\":{\"algorithm\":\"a\"}", "\"params\":{\"uid\":\"fake\"}"),
                LAYER.replace("\"params\":{\"algorithm\":\"a\"}", "\"params\":{\"algorithm\":[1]}"),
                LAYER.replace(
                        "\"params\":{\"algorithm\":\"a\"}", "\"params\":{\"algorithm\":1e999}"),
                LAYER.replace("\"name\":\"a\"", "\"name\":\"a\",\"conditions\":{}"),
                LAYER.replace("\"name\":\"a\"", "\"name\":\"a\",\"bucket_flow\":50"),
                LAYER.replace("\"hash_seed\":\"seed\"", "\"hash_seed\":\"\""));
    }

    @ParameterizedTest
    @MethodSource("invalidLayers")
    void invalidConfigurationCannotReplaceTheActiveSnapshot(String layer) throws Exception {
        Path path = config(false);
        MultiLayerExpFramework framework = loaded(path);
        String version = framework.split(request("u", "zh", "a")).getConfigVersion();
        Files.writeString(path.resolve("algo.json"), layer);
        assertEquals(-1, framework.reloadConfig(path.toString()));
        assertFalse(framework.getLastLoadError().isEmpty());
        assertEquals(version, framework.split(request("u", "zh", "a")).getConfigVersion());
    }

    @Test
    void domainCoverageLaunchShapeAndReferencesAreValidated() throws Exception {
        for (String invalid :
                new String[] {
                    "gap",
                    "overlap",
                    "missing",
                    "partial-launch",
                    "two-launch",
                    "empty-launch",
                    "reference",
                    "duplicate-layer",
                    "missing-default",
                    "nested",
                    "duplicate-json",
                    "trailing-json"
                }) {
            Path path = config(true);
            ObjectNode root = read(path, "root.entry.json");
            ObjectNode launch = read(path, "launch.json");
            if (invalid.equals("gap")) {
                ((ObjectNode) root.withArray("domains").get(0)).put("bucket_start", 1);
            }

            if (invalid.equals("overlap")) {
                root.withArray("domains").add(root.withArray("domains").get(0).deepCopy());
            }

            if (invalid.equals("missing")) {
                root.putArray("domains");
            }

            if (invalid.equals("reference")) {
                ((ObjectNode) root.withArray("domains").get(0)).putArray("layers").add("missing");
            }

            if (invalid.equals("duplicate-layer")) {
                ((ObjectNode) root.withArray("domains").get(0))
                        .putArray("layers")
                        .add("algo")
                        .add("algo");
            }

            if (invalid.equals("partial-launch")) {
                ((ObjectNode) launch.withArray("experiments").get(0)).put("bucket_end", 99);
            }

            if (invalid.equals("two-launch")) {
                launch.withArray("experiments")
                        .add(launch.withArray("experiments").get(0).deepCopy());
            }

            if (invalid.equals("empty-launch")) {
                launch.putArray("experiments");
            }

            if (invalid.equals("nested")) {
                ((ObjectNode) launch.withArray("experiments").get(0)).put("type", "domain");
            }

            write(path, "root.entry.json", root);
            write(path, "launch.json", launch);
            if (invalid.equals("missing-default")) {
                Files.delete(path.resolve("default.parameters.json"));
            }

            if (invalid.equals("duplicate-json")) {
                Files.writeString(
                        path.resolve("algo.json"),
                        LAYER.replace(
                                "\"schema_version\":1",
                                "\"schema_version\":1,\"schema_version\":1"));
            }

            if (invalid.equals("trailing-json")) {
                Files.writeString(path.resolve("algo.json"), LAYER + " {}");
            }

            MultiLayerExpFramework framework = new MultiLayerExpFramework();
            assertEquals(-1, framework.loadConfig(path.toString()), invalid);
        }
    }

    @Test
    void emptyOrdinaryLayerIsValidAndFrozenValuesCannotMutateSnapshots() throws Exception {
        Path path = config(true);
        ObjectNode layer = read(path, "algo.json");
        layer.putArray("experiments");
        write(path, "algo.json", layer);
        SplitResult result = loaded(path).split(request("u", "zh", null));
        assertTrue(result.getExperiments().isEmpty());
        assertEquals("launch", result.getParameters().getValue("algorithm"));
        assertThrows(
                IllegalStateException.class,
                () -> result.getParameters().setValue("algorithm", "changed"));
        SplitResult assigned = loaded(config(false)).split(request("u", "zh", "a"));
        assertThrows(
                IllegalStateException.class,
                () -> assigned.getExperiments().get(0).setParameter("algorithm", "changed"));
        Parameters values = new Parameters();
        for (Object value :
                new Object[] {
                    new ArrayList<>(),
                    new HashMap<>(),
                    Double.NaN,
                    Double.POSITIVE_INFINITY,
                    new java.util.concurrent.atomic.AtomicInteger(1)
                }) {
            assertThrows(IllegalArgumentException.class, () -> values.setValue("value", value));
        }

        assertThrows(IllegalArgumentException.class, () -> values.setValue("value", null));
    }

    @Test
    void numericAndRegexConditionsUseTheSameEntryGate() throws Exception {
        Path path = config(true);
        ObjectNode root = read(path, "root.entry.json");
        root.remove("schema_version");
        root.put("domain_hash_seed", 239);
        write(path, "root.entry.json", root);
        write(path, "launch.json", JSON.valueToTree(map(
                "conditions", map("days", map("op", "<", "value", 3)),
                "params", map("onboarding", true))));
        ObjectNode layer = read(path, "algo.json");
        layer.remove("schema_version");
        layer.put("hash_seed", 19);
        layer.set(
                "conditions",
                JSON.valueToTree(map("lan", "zh", "days", map("op", "<", "value", 3))));
        write(path, "algo.json", layer);
        MultiLayerExpFramework framework = loaded(path);
        for (String value : new String[] {"2.9", "3", "NaN", "Infinity", "not-a-number"}) {
            RequestContext context =
                    new RequestContext() {

                        public String get(String key, String fallback) {
                            return key.equals("days") ? value : key.equals("lan") ? "zh" : fallback;
                        }

                        public String getUid() {
                            return "u";
                        }
                    };
            SplitResult result = framework.split(context);
            boolean eligible = value.equals("2.9");
            assertEquals(eligible ? 1 : 0, result.getExperiments().size());
            assertEquals(eligible ? Boolean.TRUE : null,
                    result.getParameters().getValue("onboarding"));
            if (eligible) {
                assertEquals(RequestContext.getUidHash("u19", 100),
                        result.getAssignments().get(0).getBucket());
            }
        }

        assertTrue(framework.split(request("u", "zh", null)).getExperiments().isEmpty());
        for (String op : new String[] {"<", "<=", ">", ">=", "==", "!="}) {
            Condition condition = new Condition(map("days", map("op", op, "value", 3)));
            RequestContext equal =
                    new RequestContext() {

                        public String get(String k, String fallback) {
                            return "3.0";
                        }

                        public String getUid() {
                            return "u";
                        }
                    };
            assertEquals(Set.of("<=", ">=", "==").contains(op), condition.matchReq(equal), op);
        }

        Condition wildcard = new Condition(Map.of("missing", "*"));
        assertFalse(wildcard.matchReq(request("u", "zh", null)));
        Condition valid = new Condition(Map.of("lan", "*"));
        assertThrows(IllegalArgumentException.class, () -> valid.setConditions(Map.of("lan", "[")));
        assertTrue(valid.matchReq(request("u", "en", null)));
    }

    @Test
    void fixedPopulationHasReasonablePerLayerAndJointDistribution() throws Exception {
        Path path = config(false);
        secondLayer(path);
        MultiLayerExpFramework framework = loaded(path);
        int first = 0, second = 0, joint = 0;
        for (int i = 0; i < 10000; i++) {
            SplitResult result = framework.split(request("distribution-" + i, "zh", null));
            boolean a = result.getAssignments().get(0).getExpName().equals("a"),
                    b = result.getAssignments().get(1).getExpName().equals("ui-a");
            if (a) {
                first++;
            }

            if (b) {
                second++;
            }

            if (a && b) {
                joint++;
            }

            assertEquals(
                    result.getAssignments().get(0).getExpName(),
                    framework
                            .split(request("distribution-" + i, "zh", null))
                            .getAssignments()
                            .get(0)
                            .getExpName());
        }

        assertTrue(first > 4000 && first < 6000);
        assertTrue(second > 4000 && second < 6000);
        assertTrue(joint > 2000 && joint < 3000);
    }

    @Test
    void p0ExperimentExamplesAreAcceptedByTheRealV1Loader() {
        MultiLayerExpFramework framework = loaded(Path.of("docs/contracts/v1/examples/exp"));
        SplitResult result = framework.split(request("", null, null));
        assertTrue(result.isSuccessful());
        assertEquals(1.0, result.getParameters().getValue("ranking_multiplier"));
        assertEquals(
                "launch:launch.general",
                result.getParameters().getSource("ranking_multiplier").toString());
        assertTrue(result.getAssignments().isEmpty());
    }

    @Test
    void publishedNumericConditionsAndScalarsCannotRetainMutableInput() {
        Map<String, Object> rule = map("op", "<", "value", 3);
        Condition condition = new Condition(map("age", rule));
        rule.put("value", -1);
        RequestContext request =
                new RequestContext() {

                    public String get(String k, String fallback) {
                        return "2";
                    }

                    public String getUid() {
                        return "u";
                    }
                };
        assertTrue(condition.matchReq(request));
        assertThrows(
                UnsupportedOperationException.class,
                () -> ((Map<?, ?>) condition.getCondition("age")).clear());
        condition.freeze();
        assertThrows(IllegalStateException.class, () -> condition.setCondition("new", ".*"));
        Experiment exp = new Experiment();
        assertThrows(IllegalArgumentException.class, () -> exp.setParameter("value", List.of(1)));
    }

    @Test
    void domainHalfOpenBoundarySelectsExactlyOneDomain() throws Exception {
        Path path = config(false);
        secondLayer(path);
        ObjectNode root = read(path, "root.entry.json");
        ObjectNode first = (ObjectNode) root.withArray("domains").get(0);
        first.put("bucket_end", 50);
        first.putArray("layers").add("algo");
        root.withArray("domains")
                .add(
                        JSON.valueToTree(
                                map(
                                        "name",
                                        "other",
                                        "bucket_start",
                                        50,
                                        "bucket_end",
                                        100,
                                        "layers",
                                        List.of("ui"))));
        write(path, "root.entry.json", root);
        MultiLayerExpFramework framework = loaded(path);
        for (int boundary : new int[] {0, 49, 50, 99}) {
            String uid = null;
            for (int i = 0; i < 10000; i++) {
                if (RequestContext.getUidHash("domain-" + i + "root", 100) == boundary) {
                    uid = "domain-" + i;
                    break;
                }
            }

            assertNotNull(uid);
            SplitResult result = framework.split(request(uid, "zh", null));
            assertEquals(boundary < 50 ? "main" : "other", result.getDomainName());
            assertEquals(boundary, result.getDomainBucket());
            assertEquals(1, result.getAssignments().size());
        }
    }

    @Test
    void inFlightRequestFinishesAgainstOldSnapshotAfterReload() throws Exception {
        Path path = config(false);
        MultiLayerExpFramework framework = loaded(path);
        String oldVersion = framework.split(request("u", "zh", "a")).getConfigVersion();
        Path replacement = config(false);
        Files.writeString(
                replacement.resolve("algo.json"),
                LAYER.replace("\"algorithm\":\"a\"", "\"algorithm\":\"new\""));
        CountDownLatch captured = new CountDownLatch(1), resume = new CountDownLatch(1);
        RequestContext blocked =
                new RequestContext() {

                    public String get(String key, String fallback) {
                        if (key.equals("exp")) {
                            captured.countDown();
                            try {
                                assertTrue(resume.await(5, TimeUnit.SECONDS));
                            } catch (InterruptedException error) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError(error);
                            }

                            return "a";
                        }

                        return fallback;
                    }

                    public String getUid() {
                        return "u";
                    }
                };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<SplitResult> result = executor.submit(() -> framework.split(blocked));
            assertTrue(captured.await(5, TimeUnit.SECONDS));
            assertEquals(0, framework.reloadConfig(replacement.toString()));
            resume.countDown();
            SplitResult old = result.get(5, TimeUnit.SECONDS);
            assertEquals(oldVersion, old.getConfigVersion());
            assertEquals("a", old.getParameters().getValue("algorithm"));
            assertEquals(
                    "new",
                    framework.split(request("u", "zh", "a")).getParameters().getValue("algorithm"));
        } finally {
            resume.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentReadersKeepParametersSourcesAndVersionInOneSnapshot() throws Exception {
        Path path = config(false);
        MultiLayerExpFramework framework = loaded(path);
        String oldVersion = framework.split(request("u", "zh", "a")).getConfigVersion();
        Path replacement = config(false);
        Files.writeString(
                replacement.resolve("algo.json"),
                LAYER.replace("\"algorithm\":\"a\"", "\"algorithm\":\"new\""));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> reader =
                    executor.submit(
                            () -> {
                                for (int i = 0; i < 1000; i++) {
                                    SplitResult result = framework.split(request("u", "zh", "a"));
                                    assertEquals(
                                            "exp:algo/a",
                                            result.getParameters()
                                                    .getSource("algorithm")
                                                    .toString());
                                    assertEquals(
                                            result.getConfigVersion().equals(oldVersion)
                                                    ? "a"
                                                    : "new",
                                            result.getParameters().getValue("algorithm"));
                                }
                            });
            assertEquals(0, framework.reloadConfig(replacement.toString()));
            reader.get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }
}
