package bumpproof.analyzer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManifestTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void deserializesSingleArtifactManifestAndIgnoresUnknownFields() throws Exception {
        String raw = "{"
                + "\"schemaVersion\": 1,"
                + "\"extraField\": \"ignored\","
                + "\"case\": {\"sha\": \"abc\", \"project\": \"proj\", \"library\": \"g:lib\","
                + "  \"oldVersion\": \"1.0\", \"newVersion\": \"2.0\", \"javaVersion\": \"11\"},"
                + "\"libraryPackages\": [\"demo.lib\"],"
                + "\"source\": {\"root\": \"/proj\", \"mainDir\": \"/proj/src/main/java\","
                + "  \"testDir\": \"\", \"mainDirs\": [\"/proj/src/main/java\"], \"testDirs\": [],"
                + "  \"mainFiles\": 1, \"testFiles\": 0, \"pomChanged\": false},"
                + "\"jars\": {"
                + "  \"old\": {\"path\": \"/old.jar\", \"sha256\": \"a\", \"version\": \"1.0\", \"bytes\": 10, \"classMajor\": 55},"
                + "  \"new\": {\"path\": \"/new.jar\", \"sha256\": \"b\", \"version\": \"2.0\", \"bytes\": 12, \"classMajor\": 55}"
                + "},"
                + "\"classpath\": {\"method\": \"cli\", \"exitCode\": 0, \"jars\": [\"/old.jar\"]},"
                + "\"images\": {\"pre\": {\"ref\": \"pre-img\"}, \"breaking\": {\"ref\": \"brk-img\"}},"
                + "\"breakingLog\": \"/breaking.log\""
                + "}";

        Manifest m = JSON.readValue(raw, Manifest.class);
        assertEquals(1, m.schemaVersion);
        assertEquals("abc", m.caseInfo.sha);
        assertEquals("g:lib", m.caseInfo.library);
        assertEquals("11", m.caseInfo.javaVersion);
        assertEquals(List.of("demo.lib"), m.libraryPackages);
        assertFalse(m.source.pomChanged);
        assertEquals("/old.jar", m.jars.oldJar.path);
        assertEquals(55, m.jars.newJar.classMajor);
        assertNull(m.jars.artifacts);
        assertEquals("pre-img", m.images.pre.ref);
    }

    @Test
    void deserializesMultiArtifactManifest() throws Exception {
        String raw = "{"
                + "\"schemaVersion\": 1,"
                + "\"case\": {\"sha\": \"def\", \"library\": \"g:a\"},"
                + "\"jars\": {"
                + "  \"old\": {\"path\": \"/a1.jar\"},"
                + "  \"new\": {\"path\": \"/a2.jar\"},"
                + "  \"artifacts\": ["
                + "    {\"artifact\": \"a\", \"coordinate\": \"g:a\", \"old\": {\"path\": \"/a1.jar\"}, \"new\": {\"path\": \"/a2.jar\"}},"
                + "    {\"artifact\": \"b\", \"coordinate\": \"g:b\", \"old\": {\"path\": \"/b1.jar\"}, \"new\": {\"path\": \"/b2.jar\"}}"
                + "  ]"
                + "}"
                + "}";

        Manifest m = JSON.readValue(raw, Manifest.class);
        assertNotNull(m.jars.artifacts);
        assertEquals(2, m.jars.artifacts.size());
        assertEquals("g:b", m.jars.artifacts.get(1).coordinate);
        assertEquals("/b2.jar", m.jars.artifacts.get(1).newJar.path);
        assertTrue(m.classpath.jars.isEmpty());
    }
}
