package bumpproof.analyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalyzerMainTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void runsEndToEndOnTinyGeneratedProjectAndMatchesExpectedReport(@TempDir(cleanup = CleanupMode.NEVER) Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.0.jar"), Map.of(
                "demo/lib/Api.java",
                "package demo.lib; public class Api { public void keep() {} public void gone() {} }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.0.jar"), Map.of(
                "demo/lib/Api.java",
                "package demo.lib; public class Api { public void keep() {} }"));

        Path proj = dir.resolve("app");
        Path mainDir = proj.resolve("src/main/java");
        Path appFile = mainDir.resolve("demo/app/App.java");
        Files.createDirectories(appFile.getParent());
        Files.writeString(appFile,
                "package demo.app;\n"
                        + "import demo.lib.Api;\n"
                        + "public class App {\n"
                        + "  public void run(Api api) {\n"
                        + "    api.keep();\n"
                        + "    api.gone();\n"
                        + "  }\n"
                        + "}\n",
                StandardCharsets.UTF_8);

        Path log = dir.resolve("breaking.log");
        Files.writeString(log,
                "[ERROR] /app/src/main/java/demo/app/App.java:[6,8] cannot find symbol\n",
                StandardCharsets.UTF_8);

        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1,
                "case", Map.of(
                        "sha", "0000000000000000000000000000000000000000",
                        "project", "tiny-app",
                        "library", "demo:lib",
                        "oldVersion", "1.0",
                        "newVersion", "2.0",
                        "javaVersion", "11",
                        "expectedCategory", "COMPILATION_FAILURE"),
                "projectRootContainer", "/app",
                "libraryPackages", List.of("demo.lib"),
                "source", Map.ofEntries(
                        Map.entry("root", proj.toString()),
                        Map.entry("mainDir", mainDir.toString()),
                        Map.entry("testDir", ""),
                        Map.entry("mainDirs", List.of(mainDir.toString())),
                        Map.entry("testDirs", List.of()),
                        Map.entry("mainFiles", 1),
                        Map.entry("testFiles", 0),
                        Map.entry("pruned", List.of()),
                        Map.entry("prePomSha256", "0"),
                        Map.entry("breakingPomSha256", "0"),
                        Map.entry("pomChanged", false)),
                "jars", Map.of(
                        "old", Map.of("path", oldJar.toString(), "sha256", "0", "version", "1.0", "bytes", Files.size(oldJar), "classMajor", 55),
                        "new", Map.of("path", newJar.toString(), "sha256", "0", "version", "2.0", "bytes", Files.size(newJar), "classMajor", 55)),
                "classpath", Map.of(
                        "method", "test",
                        "log", "",
                        "libraryJar", oldJar.toString(),
                        "exitCode", 0,
                        "jars", List.of(oldJar.toString()),
                        "containerJars", List.of(),
                        "missing", List.of()),
                "images", Map.of(
                        "pre", Map.of("ref", "pre"),
                        "breaking", Map.of("ref", "breaking")),
                "breakingLog", log.toString());

        Path manifestPath = dir.resolve("extraction.json");
        JSON.writerWithDefaultPrettyPrinter().writeValue(manifestPath.toFile(), manifest);
        Path outPath = dir.resolve("report.json");

        int rc = AnalyzerMain.run(manifestPath, outPath);
        assertEquals(0, rc);
        assertTrue(Files.isRegularFile(outPath));

        JsonNode report = JSON.readTree(outPath.toFile());
        assertEquals("1.0.0", report.path("schemaVersion").asText());
        assertFalse(report.path("generatedAt").asText().isEmpty());

        // Expected 1 API change: demo.lib.Api#gone() removed
        assertEquals(1, report.path("apiChanges").size());
        assertEquals("method_removed", report.path("apiChanges").get(0).path("kind").asText());
        assertEquals("demo.lib.Api#gone()", report.path("apiChanges").get(0).path("oldName").asText());

        // Expected 4 uses: import Api (unaffected), param Api (unaffected), api.keep() (unaffected), api.gone() (affected)
        JsonNode summary = report.path("summary");
        assertEquals(4, summary.path("usesTotal").asInt());
        assertEquals(1, summary.path("affected").asInt());
        assertEquals(3, summary.path("unaffected").asInt());
        assertEquals(0, summary.path("unresolvedSymbolsTotal").asInt());

        // Expected compiler crosscheck to cover the single error at line 6
        JsonNode cc = report.path("compilerCrosscheck");
        assertEquals(1, cc.path("uniqueErrors").asInt());
        assertEquals(1, cc.path("covered").asInt());
        assertEquals(0, cc.path("missed").asInt());
    }
}
