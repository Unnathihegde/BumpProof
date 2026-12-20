package bumpproof.analyzer;

import bumpproof.analyzer.model.Use;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArtifactOwnershipTest {

    @Test
    void assignsUsesToOwningArtifactIncludingNestedClasses(@TempDir Path dir) throws Exception {
        Path jarA = TestJars.compileToJar(dir.resolve("a-1.jar"), Map.of(
                "demo/a/Alpha.java",
                "package demo.a; public class Alpha { public static class Inner {} }"));
        Path jarB = TestJars.compileToJar(dir.resolve("b-1.jar"), Map.of(
                "demo/b/Beta.java",
                "package demo.b; public class Beta { public void go() {} }"));

        List<String> warnings = new ArrayList<>();
        ArtifactOwnership ownership = ArtifactOwnership.read(List.of(
                new JarDiff.ArtifactJars("lib-a", jarA, "1", jarA, "1"),
                new JarDiff.ArtifactJars("lib-b", jarB, "1", jarB, "1")), warnings);

        Use importA = use("import", "demo.a.Alpha", null);
        Use nestedA = use("type_reference", "demo.a.Alpha.Inner", null);
        Use methodB = use("method_call", "demo.b.Beta#go()", "demo.b.Beta");
        Use unowned = use("method_call", "java.lang.String#length()", "java.lang.String");

        List<Use> uses = List.of(importA, nestedA, methodB, unowned);
        ownership.assign(uses);

        assertEquals("lib-a", importA.artifact);
        assertEquals("lib-a", nestedA.artifact);
        assertEquals("lib-b", methodB.artifact);
        assertNull(unowned.artifact);
        assertTrue(warnings.isEmpty());
    }

    @Test
    void firstArtifactWinsOnDuplicateClassAndEmitsWarning(@TempDir Path dir) throws Exception {
        Path jarA = TestJars.compileToJar(dir.resolve("a-1.jar"), Map.of(
                "demo/Shared.java", "package demo; public class Shared {}"));
        Path jarB = TestJars.compileToJar(dir.resolve("b-1.jar"), Map.of(
                "demo/Shared.java", "package demo; public class Shared {}"));

        List<String> warnings = new ArrayList<>();
        ArtifactOwnership ownership = ArtifactOwnership.read(List.of(
                new JarDiff.ArtifactJars("first", jarA, "1", jarA, "1"),
                new JarDiff.ArtifactJars("second", jarB, "1", jarB, "1")), warnings);

        Use shared = use("type_reference", "demo.Shared", null);
        ownership.assign(List.of(shared));

        assertEquals("first", shared.artifact);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("duplicate class demo.Shared"));
    }

    @Test
    void ignoresMetaInfAndModuleInfoEntries(@TempDir Path dir) throws Exception {
        Path jar = dir.resolve("meta.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("META-INF/versions/11/demo/Hidden.class"));
            out.write(new byte[0]);
            out.closeEntry();
            out.putNextEntry(new ZipEntry("module-info.class"));
            out.write(new byte[0]);
            out.closeEntry();
        }
        List<String> warnings = new ArrayList<>();
        ArtifactOwnership ownership = ArtifactOwnership.read(
                List.of(new JarDiff.ArtifactJars("lib", jar, "1", jar, "1")), warnings);

        Use hidden = use("type_reference", "demo.Hidden", null);
        ownership.assign(List.of(hidden));
        assertNull(hidden.artifact);
    }

    private static Use use(String kind, String symbol, String declaringType) {
        Use u = new Use();
        u.kind = kind;
        u.symbol = symbol;
        u.declaringType = declaringType;
        return u;
    }
}
