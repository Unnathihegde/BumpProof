package bumpproof.analyzer;

import bumpproof.analyzer.model.ApiChange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarDiffTest {

    @Test
    void unchangedJarsEmitNoChanges(@TempDir Path dir) throws Exception {
        Map<String, String> src = Map.of("demo/Foo.java",
                "package demo; public class Foo { public int x = 1; public int get() { return x; } }");
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), src);
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), src);

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertTrue(res.changes.isEmpty(), "expected no changes: " + res.changes);
    }

    @Test
    void detectsRemovedClass(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Keep.java", "package demo; public class Keep {}",
                "demo/Gone.java", "package demo; public class Gone {}"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Keep.java", "package demo; public class Keep {}"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        ApiChange ch = find(res.changes, "class_removed", "demo.Gone");
        assertNotNull(ch);
        assertFalse(ch.binaryCompatible);
        assertFalse(ch.sourceCompatible);
    }

    @Test
    void detectsAddedClass(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Keep.java", "package demo; public class Keep {}"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Keep.java", "package demo; public class Keep {}",
                "demo/Added.java", "package demo; public class Added {}"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        ApiChange ch = find(res.changes, "class_added", "demo.Added");
        assertNotNull(ch);
        assertTrue(ch.binaryCompatible);
        assertTrue(ch.sourceCompatible);
    }

    @Test
    void detectsRemovedMethod(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public void ping() {} }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo {}"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        ApiChange ch = find(res.changes, "method_removed", "demo.Foo#ping()");
        assertNotNull(ch);
        assertFalse(ch.binaryCompatible);
    }

    @Test
    void detectsAddedMethod(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo {}"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public void ping() {} }"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertNotNull(find(res.changes, "method_added", "demo.Foo#ping()"));
    }

    @Test
    void detectsRemovedConstructor(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public Foo(int n) {} }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public Foo(String s) {} }"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertNotNull(find(res.changes, "constructor_removed", "demo.Foo#<init>(int)"));
        assertNotNull(find(res.changes, "constructor_added", "demo.Foo#<init>(String)"));
    }

    @Test
    void detectsChangedReturnType(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public int val() { return 1; } }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public long val() { return 1L; } }"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        ApiChange ch = find(res.changes, "return_type_changed", "demo.Foo#val()");
        assertNotNull(ch);
        assertEquals("long", ch.newName);
    }

    @Test
    void detectsChangedParameterTypeAsRemovalAndAddition(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public void f(int x) {} }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public void f(String x) {} }"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertNotNull(find(res.changes, "method_removed", "demo.Foo#f(int)"));
        assertNotNull(find(res.changes, "method_added", "demo.Foo#f(String)"));
    }

    @Test
    void detectsRemovedAndAddedField(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public int oldField = 1; }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public int newField = 2; }"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertNotNull(find(res.changes, "field_removed", "demo.Foo#oldField"));
        assertNotNull(find(res.changes, "field_added", "demo.Foo#newField"));
    }

    @Test
    void detectsChangedSuperclass(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/BaseA.java", "package demo; public class BaseA {}",
                "demo/BaseB.java", "package demo; public class BaseB {}",
                "demo/Sub.java", "package demo; public class Sub extends BaseA {}"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/BaseA.java", "package demo; public class BaseA {}",
                "demo/BaseB.java", "package demo; public class BaseB {}",
                "demo/Sub.java", "package demo; public class Sub extends BaseB {}"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        ApiChange ch = find(res.changes, "superclass_changed", "demo.BaseA");
        assertNotNull(ch);
        assertEquals("demo.BaseB", ch.newName);
    }

    @Test
    void detectsRemovedAndAddedInterface(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/I1.java", "package demo; public interface I1 {}",
                "demo/I2.java", "package demo; public interface I2 {}",
                "demo/Impl.java", "package demo; public class Impl implements I1 {}"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/I1.java", "package demo; public interface I1 {}",
                "demo/I2.java", "package demo; public interface I2 {}",
                "demo/Impl.java", "package demo; public class Impl implements I2 {}"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertNotNull(find(res.changes, "interface_removed", "demo.I1"));
        assertNotNull(find(res.changes, "interface_added", "demo.I2"));
    }

    @Test
    void detectsMethodNowFinal(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public void m() {} }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Foo.java", "package demo; public class Foo { public final void m() {} }"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertNotNull(find(res.changes, "method_now_final", "demo.Foo#m()"));
    }

    @Test
    void detectsNestedClassWithBinaryDollarName(@TempDir Path dir) throws Exception {
        Path oldJar = TestJars.compileToJar(dir.resolve("lib-1.jar"), Map.of(
                "demo/Outer.java", "package demo; public class Outer { public static class Inner {} }"));
        Path newJar = TestJars.compileToJar(dir.resolve("lib-2.jar"), Map.of(
                "demo/Outer.java", "package demo; public class Outer {}"));

        JarDiff.Result res = JarDiff.compare(oldJar, "1", newJar, "2", List.of(), "lib");
        assertNotNull(find(res.changes, "class_removed", "demo.Outer$Inner"));
    }

    @Test
    void detectsClassMovedAndClassNowFinalAcrossArtifacts(@TempDir Path dir) throws Exception {
        Path aOld = TestJars.compileToJar(dir.resolve("a-1.jar"), Map.of(
                "demo/Moved.java", "package demo; public class Moved {}"));
        Path aNew = TestJars.compileToJar(dir.resolve("a-2.jar"), Map.of(
                "demo/Stay.java", "package demo; public class Stay {}"));
        Path bOld = TestJars.compileToJar(dir.resolve("b-1.jar"), Map.of(
                "demo/Other.java", "package demo; public class Other {}"));
        Path bNew = TestJars.compileToJar(dir.resolve("b-2.jar"), Map.of(
                "demo/Other.java", "package demo; public class Other {}",
                "demo/Moved.java", "package demo; public final class Moved {}"));

        JarDiff.Result res = JarDiff.compareArtifacts(List.of(
                new JarDiff.ArtifactJars("a", aOld, "1", aNew, "2"),
                new JarDiff.ArtifactJars("b", bOld, "1", bNew, "2")), List.of());

        ApiChange moved = find(res.changes, "class_moved", "demo.Moved");
        assertNotNull(moved);
        assertEquals("b", moved.newName);
        assertTrue(moved.binaryCompatible);
        assertTrue(moved.sourceCompatible);

        ApiChange nowFinal = find(res.changes, "class_now_final", "demo.Moved");
        assertNotNull(nowFinal);
        assertFalse(nowFinal.binaryCompatible);
        assertFalse(nowFinal.sourceCompatible);
    }

    private static ApiChange find(List<ApiChange> changes, String kind, String oldName) {
        return changes.stream()
                .filter(c -> kind.equals(c.kind) && oldName.equals(c.oldName))
                .findFirst()
                .orElse(null);
    }
}
