package bumpproof.analyzer;

import bumpproof.analyzer.model.ApiChange;
import bumpproof.analyzer.model.Use;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransitiveDiffTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void t1_1_manifestWithSecondArtifactPairDiffsTransitiveArtifact(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Fixture f = removedClassFixture(dir);
        Path report = analyze(dir, f, "multi");
        JsonNode changes = JSON.readTree(report.toFile()).get("apiChanges");

        JsonNode beta = findChange(changes, "class_removed", "demo.b.Beta");
        assertNotNull(beta, "transitive artifact change demo.b.Beta must be diffed");
        assertEquals("lib-b", beta.path("artifact").asText());
    }

    @Test
    void t1_2_changesAreArtifactTaggedWithUniqueDeterministicIds(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Fixture f = removedClassFixture(dir);
        Path report = analyze(dir, f, "multi");
        JsonNode changes = JSON.readTree(report.toFile()).get("apiChanges");

        assertTrue(changes.size() >= 2, "both artifacts must contribute changes");
        List<String> ids = new ArrayList<>();
        boolean sawPrimary = false;
        boolean sawAdditional = false;
        for (JsonNode ch : changes) {
            ids.add(ch.path("id").asText());
            String artifact = ch.path("artifact").asText("");
            assertFalse(artifact.isEmpty(), "multi-artifact change must carry artifact: " + ch);
            if ("lib-a".equals(artifact)) {
                sawPrimary = true;
            }
            if ("lib-b".equals(artifact)) {
                sawAdditional = true;
            }
            assertTrue(sawPrimary, "primary artifact changes must be assigned first: " + artifact);
        }
        assertTrue(sawAdditional);
        Set<String> unique = new HashSet<>(ids);
        assertEquals(ids.size(), unique.size(), "change ids must be globally unique");
        for (int i = 0; i < ids.size(); i++) {
            assertEquals(String.format("C%03d", i + 1), ids.get(i));
        }
    }

    @Test
    void t1_3_usesAreTaggedWithTheChangedArtifactThatOwnsThem(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Fixture f = removedClassFixture(dir);
        Path report = analyze(dir, f, "multi");
        JsonNode uses = JSON.readTree(report.toFile()).get("uses");

        JsonNode alpha = findUse(uses, "demo.a.Alpha");
        JsonNode beta = findUse(uses, "demo.b.Beta");
        assertNotNull(alpha, "primary use must be present");
        assertNotNull(beta, "transitive use must be present");
        assertEquals("lib-a", alpha.path("artifact").asText());
        assertEquals("lib-b", beta.path("artifact").asText());
        assertEquals("affected", beta.path("status").asText());
    }

    @Test
    void t1_4_linkerDoesNotCrossArtifactBoundaries() throws Exception {
        ApiChange libBRemoval = new ApiChange("C001", "class_removed",
                "demo.shared.Widget", null, "removed in lib-b", false, false);
        setArtifact(libBRemoval, "lib-b");

        Use useA = use("type_reference", "demo.shared.Widget", "demo.shared.Widget");
        setArtifact(useA, "lib-a");
        Use useB = use("type_reference", "demo.shared.Widget", "demo.shared.Widget");
        setArtifact(useB, "lib-b");

        Map<String, List<ApiChange>> byArtifact = new HashMap<>();
        byArtifact.put("lib-a", List.of());
        byArtifact.put("lib-b", List.of(libBRemoval));
        Constructor<Linker> ctor = Linker.class.getConstructor(
                Map.class, HierarchyProbe.class, HierarchyProbe.class);
        Probe probe = new Probe();
        Linker linker = ctor.newInstance(byArtifact, probe, probe);
        linker.link(List.of(useA, useB));

        assertEquals("unaffected", useA.status,
                "a use owned by lib-a must not link to a lib-b removal");
        assertTrue(useA.changes.isEmpty());
        assertEquals("affected", useB.status);
        assertEquals(List.of("C001"), useB.changes);
    }

    @Test
    void t1_5_classVersionCheckUsesTheUsesOwnArtifactJar(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Path alphaOld = jar(dir, "alpha-old", 11, Map.of(
                "demo/a/Alpha.java", "package demo.a; public class Alpha { public void ping() {} }"));
        Path alphaNew = jar(dir, "alpha-new", 11, Map.of(
                "demo/a/Alpha.java", "package demo.a; public class Alpha { public void ping() {} }"));
        Path betaOld = jar(dir, "beta-old", 11, Map.of(
                "demo/b/Beta.java", "package demo.b; public class Beta { public void ping() {} }"));
        Path betaNew = jar(dir, "beta-new", 17, Map.of(
                "demo/b/Beta.java", "package demo.b; public class Beta { public void ping() {} }"));

        SourceFixture src = source(dir,
                "package app;\n"
                        + "import demo.a.Alpha;\n"
                        + "import demo.b.Beta;\n"
                        + "class App {\n"
                        + "  Alpha a;\n"
                        + "  Beta b;\n"
                        + "}\n");
        ArtifactPair a = new ArtifactPair("lib-a", "demo:lib-a", alphaOld, alphaNew, "1", "2");
        ArtifactPair b = new ArtifactPair("lib-b", "demo:lib-b", betaOld, betaNew, "1", "2");
        Path manifest = writeManifest(dir, src, List.of("demo.a", "demo.b"), List.of(a, b), "multi");
        Path reportPath = dir.resolve("report.json");
        AnalyzerMain.run(manifest, reportPath);

        JsonNode report = JSON.readTree(reportPath.toFile());
        JsonNode uses = report.get("uses");
        JsonNode alpha = findUse(uses, "demo.a.Alpha");
        JsonNode beta = findUse(uses, "demo.b.Beta");
        assertNotNull(alpha);
        assertNotNull(beta);
        assertEquals("lib-a", alpha.path("artifact").asText());
        assertEquals("unaffected", alpha.path("status").asText());
        assertEquals("55", alpha.path("classFileVersion").asText());
        assertEquals("lib-b", beta.path("artifact").asText());
        assertEquals("affected", beta.path("status").asText());
        assertEquals("61", beta.path("classFileVersion").asText());
        assertTrue(beta.path("reason").asText().contains("class file version 61 > target 55"));

        JsonNode synthetic = findChange(report.get("apiChanges"),
                "class_file_version_too_new", "demo.b.Beta");
        assertNotNull(synthetic, "lib-b class-version change must be recorded");
        assertEquals("lib-b", synthetic.path("artifact").asText());
        assertEquals("61", synthetic.path("newName").asText());
    }

    @Test
    void t1_6_singleArtifactKeepsLegacyShapeWhileMultiArtifactTagsEverything(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Fixture multi = removedClassFixture(dir);
        Path multiReport = analyze(dir, multi, "multi");
        JsonNode multiJson = JSON.readTree(multiReport.toFile());
        for (JsonNode ch : multiJson.get("apiChanges")) {
            assertFalse(ch.path("artifact").asText("").isEmpty());
        }
        assertTrue(multiJson.path("inputs").has("artifacts"));

        Fixture single = new Fixture(
                jar(dir, "single-alpha-old", 11, Map.of(
                        "demo/a/Alpha.java", "package demo.a; public class Alpha {}")),
                jar(dir, "single-alpha-new", 11, Map.of(
                        "demo/a/Other.java", "package demo.a; public class Other {}")),
                source(dir, "package app;\nimport demo.a.Alpha;\nclass App { Alpha a; }\n"));
        Path manifest = writeManifest(dir, single.src, List.of("demo.a"),
                List.of(single.primary), "single");
        Path reportPath = dir.resolve("single-report.json");
        AnalyzerMain.run(manifest, reportPath);
        JsonNode report = JSON.readTree(reportPath.toFile());

        assertFalse(report.path("inputs").has("artifacts"));
        for (JsonNode ch : report.get("apiChanges")) {
            assertFalse(ch.has("artifact"), "single-artifact change must not gain artifact: " + ch);
        }
        for (JsonNode use : report.get("uses")) {
            assertFalse(use.has("artifact"), "single-artifact use must not gain artifact: " + use);
        }
        assertEquals("affected", findUse(report.get("uses"), "demo.a.Alpha").path("status").asText());
    }

    @Test
    void t1_7_classMovedToAnotherArtifactIsUnaffectedWithMovedReason(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Path alphaOld = jar(dir, "moved-alpha-old", 11, Map.of(
                "demo/a/Widget.java",
                "package demo.a; public class Widget { public String ping() { return \"p\"; } }",
                "demo/a/Gone.java", "package demo.a; public class Gone {}"));
        Path alphaNew = jar(dir, "moved-alpha-new", 11, Map.of(
                "demo/a/Other.java", "package demo.a; public class Other {}"));
        Path betaOld = jar(dir, "moved-beta-old", 11, Map.of(
                "demo/b/Other.java", "package demo.b; public class Other {}"));
        Path betaNew = jar(dir, "moved-beta-new", 11, Map.of(
                "demo/a/Widget.java",
                "package demo.a; public class Widget { public String ping() { return \"p\"; } }"));
        SourceFixture src = source(dir,
                "package app;\n"
                        + "import demo.a.Gone;\n"
                        + "import demo.a.Widget;\n"
                        + "class App {\n"
                        + "  String f(Widget w) { return w.ping(); }\n"
                        + "  Gone g() { return null; }\n"
                        + "}\n");
        ArtifactPair primary = new ArtifactPair("lib-a", "demo:lib-a", alphaOld, alphaNew, "1", "2");
        ArtifactPair moved = new ArtifactPair("lib-b", "demo:lib-b", betaOld, betaNew, "1", "2");
        Fixture f = new Fixture(List.of(primary, moved), primary, src);

        JsonNode report = JSON.readTree(analyze(dir, f, "moved").toFile());

        JsonNode typeUse = findUse(report.get("uses"), "demo.a.Widget");
        assertNotNull(typeUse);
        assertEquals("unaffected", typeUse.path("status").asText(),
                "a moved class is still on the combined new classpath");
        assertEquals("moved from lib-a to lib-b", typeUse.path("reason").asText());

        JsonNode call = findUse(report.get("uses"), "Widget#ping");
        assertNotNull(call);
        assertEquals("unaffected", call.path("status").asText());
        assertEquals("moved from lib-a to lib-b", call.path("reason").asText());

        JsonNode changed = findChange(report.get("apiChanges"), "class_moved", "demo.a.Widget");
        assertNotNull(changed, "a cross-artifact move must be recorded as class_moved");
        assertEquals("lib-a", changed.path("artifact").asText());
        assertEquals("lib-b", changed.path("newName").asText());
        assertNull(findChange(report.get("apiChanges"), "class_removed", "demo.a.Widget"));

        JsonNode genuine = findUse(report.get("uses"), "demo.a.Gone");
        assertNotNull(genuine);
        assertEquals("affected", genuine.path("status").asText(),
                "a class that exists in no new artifact is a true removal");
        assertEquals("lib-a", findChange(report.get("apiChanges"),
                "class_removed", "demo.a.Gone").path("artifact").asText());
    }

    @Test
    void t1_8_movedClassThatBecameFinalStillBreaksExtendsUse(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Path alphaOld = jar(dir, "final-alpha-old", 11, Map.of(
                "demo/a/Widget.java",
                "package demo.a; public class Widget { public String ping() { return \"p\"; } }"));
        Path alphaNew = jar(dir, "final-alpha-new", 11, Map.of(
                "demo/a/Other.java", "package demo.a; public class Other {}"));
        Path betaOld = jar(dir, "final-beta-old", 11, Map.of(
                "demo/b/Other.java", "package demo.b; public class Other {}"));
        Path betaNew = jar(dir, "final-beta-new", 11, Map.of(
                "demo/a/Widget.java",
                "package demo.a; public final class Widget { public String ping() { return \"p\"; } }"));
        SourceFixture src = source(dir,
                "package app;\n"
                        + "import demo.a.Widget;\n"
                        + "class App {\n"
                        + "  Widget w() { return new Widget(); }\n"
                        + "}\n"
                        + "class Sub extends Widget {}\n");
        ArtifactPair primary = new ArtifactPair("lib-a", "demo:lib-a", alphaOld, alphaNew, "1", "2");
        ArtifactPair moved = new ArtifactPair("lib-b", "demo:lib-b", betaOld, betaNew, "1", "2");
        Fixture f = new Fixture(List.of(primary, moved), primary, src);

        JsonNode report = JSON.readTree(analyze(dir, f, "final").toFile());
        JsonNode typeUse = null;
        JsonNode extendUse = null;
        for (JsonNode u : report.get("uses")) {
            if (!"demo.a.Widget".equals(u.path("symbol").asText())) {
                continue;
            }
            if ("extends".equals(u.path("kind").asText())) {
                extendUse = u;
            } else if (typeUse == null) {
                typeUse = u;
            }
        }
        assertNotNull(typeUse);
        assertNotNull(extendUse);
        assertEquals("unaffected", typeUse.path("status").asText());
        assertEquals("moved from lib-a to lib-b", typeUse.path("reason").asText());
        assertEquals("affected", extendUse.path("status").asText(),
                "a moved class that became final cannot be extended");
        assertEquals("class is now final", extendUse.path("reason").asText());
        JsonNode nowFinal = findChange(report.get("apiChanges"), "class_now_final", "demo.a.Widget");
        assertNotNull(nowFinal);
        assertEquals("lib-a", nowFinal.path("artifact").asText());
        assertFalse(nowFinal.path("binaryCompatible").asBoolean());
    }

    // ------------------------------------------------------------------ fixtures

    private static Fixture removedClassFixture(Path dir) throws Exception {
        Path alphaOld = jar(dir, "alpha-old", 11, Map.of(
                "demo/a/Alpha.java", "package demo.a; public class Alpha {}"));
        Path alphaNew = jar(dir, "alpha-new", 11, Map.of(
                "demo/a/Other.java", "package demo.a; public class Other {}"));
        Path betaOld = jar(dir, "beta-old", 11, Map.of(
                "demo/b/Beta.java", "package demo.b; public class Beta {}"));
        Path betaNew = jar(dir, "beta-new", 11, Map.of(
                "demo/b/Other.java", "package demo.b; public class Other {}"));
        SourceFixture src = source(dir,
                "package app;\n"
                        + "import demo.a.Alpha;\n"
                        + "import demo.b.Beta;\n"
                        + "class App {\n"
                        + "  Alpha a;\n"
                        + "  Beta b;\n"
                        + "}\n");
        ArtifactPair primary = new ArtifactPair("lib-a", "demo:lib-a", alphaOld, alphaNew, "1", "2");
        ArtifactPair transitive = new ArtifactPair("lib-b", "demo:lib-b", betaOld, betaNew, "1", "2");
        return new Fixture(List.of(primary, transitive), primary, src);
    }

    private static Path analyze(Path dir, Fixture fixture, String tag) throws Exception {
        List<String> packages = new ArrayList<>();
        for (ArtifactPair p : fixture.pairs) {
            String pkg = p.coordinate.substring(p.coordinate.indexOf(':') + 1).replace("lib-", "demo.");
            if (!packages.contains(pkg)) {
                packages.add(pkg);
            }
        }
        packages.sort(null);
        List<ArtifactPair> pairs = fixture.pairs.size() > 1 ? fixture.pairs : List.of(fixture.primary);
        Path manifest = writeManifest(dir, fixture.src, packages, pairs, tag);
        Path out = dir.resolve(tag + "-report.json");
        AnalyzerMain.run(manifest, out);
        return out;
    }

    private static Path writeManifest(Path dir, SourceFixture src, List<String> packages,
                                      List<ArtifactPair> pairs, String tag) throws Exception {
        ArtifactPair primary = pairs.get(0);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", 1);
        Map<String, Object> caseInfo = new LinkedHashMap<>();
        caseInfo.put("sha", "0123456789abcdef0123456789abcdef01234567");
        caseInfo.put("project", "fixture-" + tag);
        caseInfo.put("library", primary.coordinate);
        caseInfo.put("oldVersion", primary.oldVersion);
        caseInfo.put("newVersion", primary.newVersion);
        caseInfo.put("javaVersion", "11");
        caseInfo.put("expectedCategory", "COMPILATION_FAILURE");
        root.put("case", caseInfo);
        root.put("projectRootContainer", "/fixture");
        root.put("libraryPackages", packages);

        Map<String, Object> source = new LinkedHashMap<>();
        source.put("root", src.root.toString());
        source.put("mainDir", src.mainDir.toString());
        source.put("testDir", "");
        source.put("mainDirs", List.of(src.mainDir.toString()));
        source.put("testDirs", List.of());
        source.put("mainFiles", 1);
        source.put("testFiles", 0);
        source.put("pruned", List.of());
        source.put("prePomSha256", null);
        source.put("breakingPomSha256", null);
        source.put("pomChanged", false);
        root.put("source", source);

        Map<String, Object> jars = new LinkedHashMap<>();
        jars.put("old", jarInfo(primary.oldJar, primary.oldVersion));
        jars.put("new", jarInfo(primary.newJar, primary.newVersion));
        if (pairs.size() > 1) {
            List<Map<String, Object>> artifacts = new ArrayList<>();
            for (ArtifactPair p : pairs) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("artifact", p.artifact);
                entry.put("coordinate", p.coordinate);
                entry.put("old", jarInfo(p.oldJar, p.oldVersion));
                entry.put("new", jarInfo(p.newJar, p.newVersion));
                artifacts.add(entry);
            }
            jars.put("artifacts", artifacts);
        }
        root.put("jars", jars);

        List<String> classpathJars = new ArrayList<>();
        for (ArtifactPair p : pairs) {
            classpathJars.add(p.oldJar.toAbsolutePath().toString());
        }
        Map<String, Object> classpath = new LinkedHashMap<>();
        classpath.put("method", "fixture");
        classpath.put("log", null);
        classpath.put("libraryJar", primary.oldJar.toAbsolutePath().toString());
        classpath.put("exitCode", 0);
        classpath.put("jars", classpathJars);
        classpath.put("containerJars", List.of());
        classpath.put("missing", List.of());
        root.put("classpath", classpath);
        root.put("images", Map.of());
        Path breakingLog = dir.resolve(tag + "-breaking.log");
        Files.write(breakingLog, new byte[0]);
        root.put("breakingLog", breakingLog.toString());

        Path manifest = dir.resolve(tag + "-manifest.json");
        JSON.writerWithDefaultPrettyPrinter().writeValue(manifest.toFile(), root);
        return manifest;
    }

    private static Map<String, Object> jarInfo(Path jar, String version) throws Exception {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("path", jar.toAbsolutePath().toString());
        info.put("sha256", AnalyzerMain.sha256(jar));
        info.put("version", version);
        info.put("bytes", Files.size(jar));
        info.put("classMajor", 0);
        return info;
    }

    private static Path jar(Path dir, String name, int release, Map<String, String> sources) throws Exception {
        Path work = Files.createTempDirectory(dir, name + "-");
        Path src = work.resolve("src");
        Path classes = work.resolve("classes");
        Files.createDirectories(classes);
        List<String> files = new ArrayList<>();
        for (Map.Entry<String, String> e : sources.entrySet()) {
            Path p = src.resolve(e.getKey());
            Files.createDirectories(p.getParent());
            Files.write(p, e.getValue().getBytes(StandardCharsets.UTF_8));
            files.add(p.toString());
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "a JDK is required to build fixture jars");
        List<String> args = new ArrayList<>();
        args.add("--release");
        args.add(String.valueOf(release));
        args.add("-d");
        args.add(classes.toString());
        args.addAll(files);
        int rc = compiler.run(null, null, null, args.toArray(new String[0]));
        assertEquals(0, rc, "fixture compiler failed for " + name);

        Path jar = dir.resolve(name + ".jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            List<Path> classFiles = new ArrayList<>();
            try (java.util.stream.Stream<Path> walk = Files.walk(classes)) {
                walk.filter(p -> p.toString().endsWith(".class")).forEach(classFiles::add);
            }
            classFiles.sort(null);
            for (Path cf : classFiles) {
                String entry = classes.relativize(cf).toString().replace('\\', '/');
                out.putNextEntry(new ZipEntry(entry));
                out.write(Files.readAllBytes(cf));
                out.closeEntry();
            }
        }
        return jar;
    }

    private static SourceFixture source(Path dir, String source) throws Exception {
        Path root = Files.createTempDirectory(dir, "project-");
        Path mainDir = root.resolve("src/main/java");
        Path file = mainDir.resolve("app/App.java");
        Files.createDirectories(file.getParent());
        Files.write(file, source.getBytes(StandardCharsets.UTF_8));
        return new SourceFixture(root, mainDir);
    }

    private static JsonNode findChange(JsonNode changes, String kind, String oldName) {
        for (JsonNode ch : changes) {
            if (kind.equals(ch.path("kind").asText()) && oldName.equals(ch.path("oldName").asText())) {
                return ch;
            }
        }
        return null;
    }

    private static JsonNode findUse(JsonNode uses, String symbolNeedle) {
        for (JsonNode use : uses) {
            if (use.path("symbol").asText().contains(symbolNeedle)) {
                return use;
            }
        }
        return null;
    }

    private static Use use(String kind, String symbol, String declaring) {
        Use u = new Use();
        u.kind = kind;
        u.symbol = symbol;
        u.declaringType = declaring;
        u.file = "src/main/java/demo/A.java";
        u.line = 1;
        return u;
    }

    private static void setArtifact(Object target, String artifact) throws Exception {
        Field field = target.getClass().getDeclaredField("artifact");
        field.setAccessible(true);
        field.set(target, artifact);
    }

    private static final class ArtifactPair {
        final String artifact;
        final String coordinate;
        final Path oldJar;
        final Path newJar;
        final String oldVersion;
        final String newVersion;

        ArtifactPair(String artifact, String coordinate, Path oldJar, Path newJar,
                     String oldVersion, String newVersion) {
            this.artifact = artifact;
            this.coordinate = coordinate;
            this.oldJar = oldJar;
            this.newJar = newJar;
            this.oldVersion = oldVersion;
            this.newVersion = newVersion;
        }
    }

    private static final class SourceFixture {
        final Path root;
        final Path mainDir;

        SourceFixture(Path root, Path mainDir) {
            this.root = root;
            this.mainDir = mainDir;
        }
    }

    private static final class Fixture {
        final List<ArtifactPair> pairs;
        final ArtifactPair primary;
        final SourceFixture src;

        Fixture(List<ArtifactPair> pairs, ArtifactPair primary, SourceFixture src) {
            this.pairs = pairs;
            this.primary = primary;
            this.src = src;
        }

        Fixture(Path oldJar, Path newJar, SourceFixture src) {
            this.primary = new ArtifactPair("lib-a", "demo:lib-a", oldJar, newJar, "1", "2");
            this.pairs = List.of(this.primary);
            this.src = src;
        }
    }

    private static final class Probe implements HierarchyProbe {
        @Override
        public Found find(String typeFqn, String name, List<String> paramTypes) {
            return null;
        }

        @Override
        public boolean isSubtypeOf(String typeFqn, String ancestorFqn) {
            return typeFqn.equals(ancestorFqn);
        }
    }
}
