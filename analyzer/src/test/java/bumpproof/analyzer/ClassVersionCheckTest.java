package bumpproof.analyzer;

import bumpproof.analyzer.model.ApiChange;
import bumpproof.analyzer.model.Use;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClassVersionCheckTest {

    @Test
    void newerClassFileMajorMarksUseAffected(@TempDir Path dir) throws Exception {
        Path jar = jarWithEntries(dir, "demo/lib/Newer.class", classFile(61));
        ClassFileVersions versions = ClassFileVersions.read(jar, 55);
        Use u = use("type_reference", "demo.lib.Newer", "demo.lib.Newer", null);
        List<ApiChange> changes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        ClassVersionCheck.apply(List.of(u), changes, versions, 55, warnings);

        assertEquals("affected", u.status);
        assertTrue(u.reason.contains("class file version 61 > target 55"),
                "reason should state the class-file mismatch: " + u.reason);
        assertEquals("61", u.classFileVersion);
        assertEquals(1, changes.size());
        ApiChange change = changes.get(0);
        assertEquals("class_file_version_too_new", change.kind);
        assertEquals("demo.lib.Newer", change.oldName);
        assertTrue(u.changes.contains(change.id));
        assertFalse(change.binaryCompatible);
        assertFalse(change.sourceCompatible);
        assertTrue(warnings.isEmpty());
    }

    @Test
    void sameOrLowerMajorKeepsExistingVerdictUnchanged(@TempDir Path dir) throws Exception {
        Path jar = jarWithEntries(dir,
                "demo/lib/Same.class", classFile(55),
                "demo/lib/Lower.class", classFile(52));
        ClassFileVersions versions = ClassFileVersions.read(jar, 55);
        Use same = use("type_reference", "demo.lib.Same", "demo.lib.Same", null);
        same.status = "unaffected";
        same.reason = "type still exists in the new jar";
        Use lower = use("method_call", "demo.lib.Lower#run()", "demo.lib.Lower", null, null);
        lower.status = "unaffected";
        lower.reason = "no API change affects this use";
        List<ApiChange> changes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        ClassVersionCheck.apply(List.of(same, lower), changes, versions, 55, warnings);

        assertEquals("unaffected", same.status);
        assertEquals("type still exists in the new jar", same.reason);
        assertEquals("55", same.classFileVersion);
        assertEquals("unaffected", lower.status);
        assertEquals("no API change affects this use", lower.reason);
        assertEquals("52", lower.classFileVersion);
        assertTrue(changes.isEmpty());
        assertTrue(same.changes.isEmpty());
        assertTrue(lower.changes.isEmpty());
    }

    @Test
    void missingVersionIsRecordedAsUnknownWithoutCrashing(@TempDir Path dir) throws Exception {
        Path jar = jarWithEntries(dir, "demo/lib/NoVersion.class", new byte[0]);
        ClassFileVersions versions = ClassFileVersions.read(jar, 55);
        Use u = use("type_reference", "demo.lib.NoVersion", "demo.lib.NoVersion", null);
        u.status = "unaffected";
        u.reason = "type still exists in the new jar";
        List<ApiChange> changes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        ClassVersionCheck.apply(List.of(u), changes, versions, 55, warnings);

        assertEquals("unaffected", u.status);
        assertEquals("type still exists in the new jar", u.reason);
        assertEquals("unknown", u.classFileVersion);
        assertTrue(changes.isEmpty());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("demo.lib.NoVersion")
                && w.contains("unknown")), "missing version should be warned about: " + warnings);
    }

    @Test
    void nestedClassUsesDollarBinaryNameLookup(@TempDir Path dir) throws Exception {
        Path jar = jarWithEntries(dir, "demo/lib/Outer$Inner.class", classFile(61));
        ClassFileVersions versions = ClassFileVersions.read(jar, 55);
        Use u = use("type_reference", "demo.lib.Outer.Inner", "demo.lib.Outer.Inner", null);

        ClassVersionCheck.apply(List.of(u), new ArrayList<>(), versions, 55, new ArrayList<>());

        assertEquals("affected", u.status);
        assertEquals("61", u.classFileVersion);
        assertTrue(u.reason.contains("class file version 61 > target 55"));
    }

    @Test
    void multiReleaseSelectsVariantForTargetFeature(@TempDir Path dir) throws Exception {
        Path jar = jarWithEntries(dir,
                "demo/lib/C.class", classFile(52),
                "META-INF/versions/17/demo/lib/C.class", classFile(61));
        ClassFileVersions versions = ClassFileVersions.read(jar, 61);

        ClassFileVersions.Lookup found = versions.lookup("demo.lib.C");

        assertTrue(found.found);
        assertEquals(61, found.major);
    }

    @Test
    void unknownTargetSkipsCheckWithWarning(@TempDir Path dir) throws Exception {
        Path jar = jarWithEntries(dir, "demo/lib/C.class", classFile(61));
        ClassFileVersions versions = ClassFileVersions.read(jar, 0);
        Use u = use("type_reference", "demo.lib.C", "demo.lib.C", null);
        u.status = "unaffected";
        List<String> warnings = new ArrayList<>();

        ClassVersionCheck.apply(List.of(u), new ArrayList<>(), versions, 0, warnings);

        assertEquals("unaffected", u.status);
        assertEquals(null, u.classFileVersion);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("target Java version unknown")));
    }

    @Test
    void parsesTargetJavaVersions() {
        assertEquals(55, ClassFileVersions.targetMajor("11"));
        assertEquals(52, ClassFileVersions.targetMajor("8"));
        assertEquals(52, ClassFileVersions.targetMajor("1.8"));
        assertEquals(61, ClassFileVersions.targetMajor("17"));
        assertEquals(0, ClassFileVersions.targetMajor(""));
        assertEquals(0, ClassFileVersions.targetMajor(null));
    }

    @Test
    void multiReleaseEntryAboveTargetDoesNotFlagBaseClass(@TempDir Path dir) throws Exception {
        Path jar = jarWithEntries(dir,
                "demo/lib/C.class", classFile(52),
                "META-INF/versions/17/demo/lib/C.class", classFile(61));
        ClassFileVersions versions = ClassFileVersions.read(jar, 55);
        Use u = use("type_reference", "demo.lib.C", "demo.lib.C", null);
        u.status = "unaffected";
        u.reason = "type still exists in the new jar";

        ClassVersionCheck.apply(List.of(u), new ArrayList<>(), versions, 55, new ArrayList<>());

        assertEquals("unaffected", u.status);
        assertEquals("52", u.classFileVersion);
    }

    private static Use use(String kind, String symbol, String declaring, String receiver) {
        return use(kind, symbol, declaring, receiver, null);
    }

    private static Use use(String kind, String symbol, String declaring, String receiver,
                           String returnType) {
        Use u = new Use();
        u.kind = kind;
        u.symbol = symbol;
        u.declaringType = declaring;
        u.receiverType = receiver;
        u.returnType = returnType;
        u.file = "src/main/java/demo/A.java";
        u.line = 1;
        return u;
    }

    private static byte[] classFile(int major) {
        return new byte[]{
                (byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE,
                0x00, 0x00, (byte) (major >>> 8), (byte) major
        };
    }

    private static Path jarWithEntries(Path dir, Object... nameAndBytes) throws IOException {
        Path jar = dir.resolve("new.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (int i = 0; i < nameAndBytes.length; i += 2) {
                String name = (String) nameAndBytes[i];
                byte[] bytes = (byte[]) nameAndBytes[i + 1];
                out.putNextEntry(new ZipEntry(name));
                out.write(bytes);
                out.closeEntry();
            }
        }
        return jar;
    }
}
