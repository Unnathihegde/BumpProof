package bumpproof.analyzer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanonTest {

    @ParameterizedTest
    @CsvSource({
            "'java.util.Map<String, java.util.List<Integer>>', Map",
            "'java.lang.String...', String[]",
            "'com.example.Foo[]', Foo[]",
            "'redis.clients.jedis.Client', Client"
    })
    void erasesGenericsAndKeepsSimpleNames(String rawType, String expected) {
        assertEquals(expected, Canon.type(rawType));
    }

    @Test
    void buildsStableSignatures() {
        assertEquals("a.B#m(Map,int[])",
                Canon.signature("a.B", "m", List.of(
                        "java.util.Map<String, java.util.List<Integer>>", "int[]")));
        assertEquals("a.B#m(String)",
                Canon.signature("a.B#m(java.lang.String)"));
    }

    @ParameterizedTest
    @CsvSource({
            "javax.servlet.FilterRegistration$Dynamic, javax.servlet.FilterRegistration.Dynamic",
            "redis.clients.jedis.Jedis, redis.clients.jedis.Jedis"
    })
    void canonicalizesNestedBinaryNames(String input, String expected) {
        assertEquals(expected, Canon.className(input));
    }

    @Test
    void canonicalizesNestedBinaryNameInSignature() {
        assertEquals("javax.servlet.FilterRegistration.Dynamic#m(String)",
                Canon.signature(
                        "javax.servlet.FilterRegistration$Dynamic#m(java.lang.String)"));
    }

    @Test
    void memberKeyDropsTheOwner() {
        assertEquals("m(String)", Canon.memberKey("a.B#m(String)"));
        assertTrue(Canon.signature("a.B#m(String)").startsWith("a.B#m("));
    }
}
