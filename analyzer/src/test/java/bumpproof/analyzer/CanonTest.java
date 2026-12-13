package bumpproof.analyzer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanonTest {

    @Test
    void erasesGenericsAndKeepsSimpleNames() {
        assertEquals("Map", Canon.type("java.util.Map<String, java.util.List<Integer>>"));
        assertEquals("String[]", Canon.type("java.lang.String..."));
        assertEquals("Foo[]", Canon.type("com.example.Foo[]"));
        assertEquals("Client", Canon.type("redis.clients.jedis.Client"));
    }

    @Test
    void buildsStableSignatures() {
        assertEquals("a.B#m(Map,int[])",
                Canon.signature("a.B", "m", List.of(
                        "java.util.Map<String, java.util.List<Integer>>", "int[]")));
        assertEquals("a.B#m(String)",
                Canon.signature("a.B#m(java.lang.String)"));
    }

    @Test
    void memberKeyDropsTheOwner() {
        assertEquals("m(String)", Canon.memberKey("a.B#m(String)"));
        assertTrue(Canon.signature("a.B#m(String)").startsWith("a.B#m("));
    }
}
