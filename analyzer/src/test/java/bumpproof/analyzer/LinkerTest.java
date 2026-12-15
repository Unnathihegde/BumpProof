package bumpproof.analyzer;

import bumpproof.analyzer.model.ApiChange;
import bumpproof.analyzer.model.Use;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LinkerTest {

    private static final String CLIENT = "redis.clients.jedis.Client";
    private static final String JEDIS = "redis.clients.jedis.Jedis";
    private static final String BINARY = "redis.clients.jedis.BinaryJedis";
    private static final String JEDIS_POOL = "redis.clients.jedis.JedisPool";
    private static final String POOL = "redis.clients.jedis.util.Pool";

    @Test
    void removedClassMarksTypeUseAffected() {
        Linker linker = linker(change("C001", "class_removed", CLIENT, null));
        Use u = use("type_reference", CLIENT, CLIENT, null, null);
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C001"), u.changes);
    }

    @Test
    void removedNestedClassMatchesDottedSourceName() {
        Linker linker = linker(change("C014", "class_removed",
                "javax.servlet.FilterRegistration$Dynamic", null));
        Use u = use("type_reference",
                "javax.servlet.FilterRegistration.Dynamic",
                "javax.servlet.FilterRegistration.Dynamic", null, null);
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C014"), u.changes);
    }

    @Test
    void removedNestedClassDoesNotFlagEnclosingClass() {
        Linker linker = linker(change("C015", "class_removed",
                "javax.servlet.FilterRegistration$Dynamic", null));
        Use u = use("type_reference",
                "javax.servlet.FilterRegistration",
                "javax.servlet.FilterRegistration", null, null);
        linker.link(list(u));
        assertEquals("unaffected", u.status);
        assertTrue(u.changes.isEmpty());
    }

    @Test
    void removedNestedClassDoesNotFlagSiblingNestedClass() {
        Linker linker = linker(change("C016", "class_removed",
                "javax.servlet.FilterRegistration$Dynamic", null));
        Use u = use("type_reference",
                "javax.servlet.FilterRegistration.Other",
                "javax.servlet.FilterRegistration.Other", null, null);
        linker.link(list(u));
        assertEquals("unaffected", u.status);
        assertTrue(u.changes.isEmpty());
    }

    @Test
    void removedMethodWithoutReplacementIsAffected() {
        Linker linker = linker(change("C002", "method_removed", JEDIS + "#execGetResponse()", null));
        Use u = use("method_call", JEDIS + "#execGetResponse()", JEDIS, JEDIS, "java.lang.Object");
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C002"), u.changes);
    }

    @Test
    void removedMethodStillInheritedWithSameReturnIsUnaffected() {
        Probe probe = new Probe();
        probe.found.put(JEDIS + "#getClient()",
                new HierarchyProbe.Found(JEDIS, CLIENT));
        Linker linker = new Linker(
                List.of(change("C003", "method_removed", BINARY + "#getClient()", null)),
                probe, probe);
        Use u = use("method_call", BINARY + "#getClient()", BINARY, JEDIS, CLIENT);
        linker.link(list(u));
        assertEquals("unaffected", u.status);
        assertTrue(u.reason.contains("still reachable"));
    }

    @Test
    void removedMethodInheritedWithNewReturnIsAffected() {
        Probe probe = new Probe();
        probe.found.put(JEDIS + "#getClient()",
                new HierarchyProbe.Found(JEDIS, "redis.clients.jedis.Connection"));
        Linker linker = new Linker(
                List.of(change("C004", "method_removed", BINARY + "#getClient()", null)),
                probe, probe);
        Use u = use("method_call", BINARY + "#getClient()", BINARY, JEDIS, CLIENT);
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertTrue(u.reason.contains("changed return type"));
    }

    @Test
    void removalDeclaredOnSupertypeIsFoundViaOldHierarchy() {
        Probe probe = new Probe();
        probe.subtypes.add(JEDIS + "|" + BINARY);
        Linker linker = new Linker(
                List.of(change("C005", "method_removed", BINARY + "#execGetResponse()", null)),
                probe, probe);
        Use u = use("method_call", JEDIS + "#execGetResponse()", JEDIS, JEDIS, "java.lang.Object");
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C005"), u.changes);
    }

    @Test
    void unrelatedSupertypeDoesNotMatch() {
        Probe probe = new Probe();
        Linker linker = new Linker(
                List.of(change("C006", "method_removed", "redis.clients.jedis.Other#close()", null)),
                probe, probe);
        Use u = use("method_call", JEDIS + "#close()", JEDIS, JEDIS, "void");
        linker.link(list(u));
        assertEquals("unaffected", u.status);
    }

    @Test
    void returnTypeChangeIsAffected() {
        Linker linker = linker(change("C007", "return_type_changed", JEDIS + "#getClient()",
                "redis.clients.jedis.Connection"));
        Use u = use("method_call", JEDIS + "#getClient()", JEDIS, JEDIS, CLIENT);
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C007"), u.changes);
    }

    @Test
    void unchangedUseIsUnaffected() {
        Linker linker = linker();
        Use u = use("method_call", JEDIS + "#ping()", JEDIS, JEDIS, "java.lang.String");
        linker.link(list(u));
        assertEquals("unaffected", u.status);
        assertTrue(u.changes.isEmpty());
    }

    @Test
    void callThroughRemovedReceiverTypeIsAffected() {
        Linker linker = linker(change("C009", "class_removed", CLIENT, null));
        Use u = use("method_call",
                "redis.clients.jedis.Connection#sendCommand(ProtocolCommand,String[])",
                "redis.clients.jedis.Connection", CLIENT, "void");
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C009"), u.changes);
        assertTrue(u.reason.contains("receiver type"));
    }

    @Test
    void inheritedImplementationOfRemovedMethodIsAffected() {
        Linker linker = linker(change("C010", "method_removed",
                "redis.clients.jedis.Transaction#execGetResponse()", null));
        Use u = use("inherited_implementation",
                "redis.clients.jedis.Transaction#execGetResponse()",
                "redis.clients.jedis.Transaction",
                "com.example.ProjectTransaction", "java.util.List");
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C010"), u.changes);
    }

    @Test
    void inheritedImplementationStillPresentIsUnaffected() {
        Probe probe = new Probe();
        probe.found.put("redis.clients.jedis.Transaction#execGetResponse()",
                new HierarchyProbe.Found("redis.clients.jedis.Transaction", "java.util.List"));
        Linker linker = new Linker(
                List.of(change("C011", "method_removed",
                        "redis.clients.jedis.Transaction#execGetResponse()", null)),
                probe, probe);
        Use u = use("inherited_implementation",
                "redis.clients.jedis.Transaction#execGetResponse()",
                "redis.clients.jedis.Transaction",
                "com.example.ProjectTransaction", "java.util.List");
        linker.link(list(u));
        assertEquals("unaffected", u.status);
    }

    @Test
    void constructorCallIsNotJudgedAgainstSuperclassConstructor() {
        Probe probe = new Probe();
        probe.subtypes.add(JEDIS_POOL + "|" + POOL);
        Linker linker = new Linker(
                List.of(change("C012", "constructor_removed", POOL + "#<init>()", null)),
                probe, probe);
        Use u = use("constructor_call", JEDIS_POOL + "#<init>()", JEDIS_POOL, null, null);
        linker.link(list(u));
        assertEquals("unaffected", u.status);
        assertTrue(u.changes.isEmpty());
    }

    @Test
    void removedConstructorOnConstructedClassIsAffected() {
        Linker linker = linker(change("C013", "constructor_removed",
                JEDIS_POOL + "#<init>()", null));
        Use u = use("constructor_call", JEDIS_POOL + "#<init>()", JEDIS_POOL, null, null);
        linker.link(list(u));
        assertEquals("affected", u.status);
        assertEquals(List.of("C013"), u.changes);
    }

    @Test
    void overrideOfRemovedMethodIsAffected() {
        Linker linker = linker(change("C008", "method_removed", JEDIS + "#execGetResponse()", null));
        Use u = use("override", JEDIS + "#execGetResponse()", JEDIS, null, "java.lang.Object");
        linker.link(list(u));
        assertEquals("affected", u.status);
    }

    private static Linker linker(ApiChange... changes) {
        Probe probe = new Probe();
        return new Linker(List.of(changes), probe, probe);
    }

    private static ApiChange change(String id, String kind, String oldName, String newName) {
        return new ApiChange(id, kind, oldName, newName, kind + " " + oldName, false, false);
    }

    private static Use use(String kind, String symbol, String declaring, String receiver, String ret) {
        Use u = new Use();
        u.kind = kind;
        u.symbol = symbol;
        u.declaringType = declaring;
        u.receiverType = receiver;
        u.returnType = ret;
        u.file = "src/main/java/demo/A.java";
        u.line = 1;
        return u;
    }

    private static <T> List<T> list(T item) {
        List<T> out = new ArrayList<>();
        out.add(item);
        return out;
    }

    private static final class Probe implements HierarchyProbe {
        final Map<String, Found> found = new HashMap<>();
        final Set<String> subtypes = new HashSet<>();

        @Override
        public Found find(String typeFqn, String name, List<String> paramTypes) {
            return found.get(typeFqn + "#" + name + "(" + String.join(",", paramTypes) + ")");
        }

        @Override
        public boolean isSubtypeOf(String typeFqn, String ancestorFqn) {
            return typeFqn.equals(ancestorFqn) || subtypes.contains(typeFqn + "|" + ancestorFqn);
        }
    }
}
