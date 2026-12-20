package bumpproof.analyzer;

import bumpproof.analyzer.model.ApiChange;
import bumpproof.analyzer.model.Unresolved;
import bumpproof.analyzer.model.Use;
import com.github.javaparser.resolution.TypeSolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceScanTest {

    @Test
    void unresolvedSymbolsAreRecordedAndNeverDropped(@TempDir Path dir) throws Exception {
        Path file = write(dir, "src/main/java/demo/A.java",
                "package demo;\n"
                        + "class A {\n"
                        + "  void f() {\n"
                        + "    nope();\n"
                        + "  }\n"
                        + "}\n");
        SourceScan.Result r = scan(dir, file);

        assertTrue(r.uses.isEmpty(), "no library use expected");
        assertFalse(r.unresolved.isEmpty(), "the unknown call must be reported");
        assertEquals("src/main/java/demo/A.java", r.unresolved.get(0).file);
        assertEquals(4, r.unresolved.get(0).line);
    }

    @Test
    void nonLibraryCodeProducesNoUses(@TempDir Path dir) throws Exception {
        Path file = write(dir, "src/main/java/demo/B.java",
                "package demo;\n"
                        + "import java.util.ArrayList;\n"
                        + "class B {\n"
                        + "  Object f() { return new ArrayList<String>(); }\n"
                        + "}\n");
        SourceScan.Result r = scan(dir, file);

        assertTrue(r.uses.isEmpty());
        assertTrue(r.unresolved.isEmpty());
    }

    @Test
    void overrideOfNonLibraryInterfaceIsNotAUse(@TempDir Path dir) throws Exception {
        Path file = write(dir, "src/main/java/demo/C.java",
                "package demo;\n"
                        + "interface I { void m(); }\n"
                        + "class C implements I {\n"
                        + "  @Override public void m() {}\n"
                        + "}\n");
        SourceScan.Result r = scan(dir, file);

        assertTrue(r.uses.isEmpty());
    }

    @Test
    void explicitAndImplicitSuperCallsTargetTheDirectParent(@TempDir Path dir) throws Exception {
        write(dir, "src/main/java/demo/library/Base.java",
                "package demo.library;\n"
                        + "public class Base {\n"
                        + "  public Base() {}\n"
                        + "  public Base(String s) {}\n"
                        + "}\n");
        Path file = write(dir, "src/main/java/demo/Child.java",
                "package demo;\n"
                        + "import demo.library.Base;\n"
                        + "class Explicit extends Base {\n"
                        + "  Explicit() { super(\"x\"); }\n"
                        + "}\n"
                        + "class Implicit extends Base {\n"
                        + "  Implicit() {}\n"
                        + "}\n"
                        + "class Chained extends Base {\n"
                        + "  Chained() { this(\"x\"); }\n"
                        + "  Chained(String s) { super(s); }\n"
                        + "}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        List<String> constructors = new ArrayList<>();
        for (Use u : r.uses) {
            if ("constructor_call".equals(u.kind)) {
                constructors.add(u.symbol);
            }
        }
        constructors.sort(null);
        assertEquals(List.of(
                "demo.library.Base#<init>()",
                "demo.library.Base#<init>(String)",
                "demo.library.Base#<init>(String)"), constructors);
    }

    @Test
    void anonymousObjectCreationIsAConstructorCallOnTheSupertype(@TempDir Path dir) throws Exception {
        write(dir, "src/main/java/demo/library/Base.java",
                "package demo.library;\n"
                        + "public class Base {\n"
                        + "  public Base() {}\n"
                        + "}\n");
        Path file = write(dir, "src/main/java/demo/WithAnon.java",
                "package demo;\n"
                        + "import demo.library.Base;\n"
                        + "class WithAnon {\n"
                        + "  Object f() { return new Base() {}; }\n"
                        + "}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        List<String> constructors = new ArrayList<>();
        for (Use u : r.uses) {
            if ("constructor_call".equals(u.kind)) {
                constructors.add(u.symbol);
            }
        }
        assertEquals(List.of("demo.library.Base#<init>()"), constructors);
    }

    @Test
    void implicitSuperOnVarargsParentUsesArrayConstructor(@TempDir Path dir) throws Exception {
        write(dir, "src/main/java/demo/library/Parent.java",
                "package demo.library;\n"
                        + "public class Parent {\n"
                        + "  public Parent(String... names) {}\n"
                        + "}\n");
        Path file = write(dir, "src/main/java/demo/Child.java",
                "package demo;\n"
                        + "import demo.library.Parent;\n"
                        + "class Child extends Parent {}\n");

        SourceScan.Result r = scanWithSources(dir, file);
        Use superUse = null;
        for (Use u : r.uses) {
            if ("constructor_call".equals(u.kind)) {
                superUse = u;
            }
        }
        assertNotNull(superUse);
        assertEquals("demo.library.Parent#<init>(String[])", superUse.symbol);

        ApiChange removed = new ApiChange("C001", "constructor_removed",
                "demo.library.Parent#<init>(String[])", null,
                "constructor removed", false, false);
        new Linker(List.of(removed), noHierarchy(), noHierarchy()).link(r.uses);
        assertEquals("affected", superUse.status);
    }

    @Test
    void ambiguousVarargsImplicitSuperIsUnresolved(@TempDir Path dir) throws Exception {
        write(dir, "src/main/java/demo/library/Parent.java",
                "package demo.library;\n"
                        + "public class Parent {\n"
                        + "  public Parent(Object... values) {}\n"
                        + "  public Parent(String... names) {}\n"
                        + "}\n");
        Path file = write(dir, "src/main/java/demo/Child.java",
                "package demo;\n"
                        + "import demo.library.Parent;\n"
                        + "class Child extends Parent {}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        for (Use u : r.uses) {
            assertFalse("constructor_call".equals(u.kind),
                    "ambiguous implicit super must not pick a constructor: " + u.symbol);
        }
        Unresolved unresolved = null;
        for (Unresolved u : r.unresolved) {
            if ("constructor_call".equals(u.kind)) {
                unresolved = u;
            }
        }
        assertNotNull(unresolved, "ambiguous implicit super must be recorded as unresolved");
        assertTrue(unresolved.reason.contains("ambiguous"),
                "reason should say the implicit super is ambiguous: " + unresolved.reason);
    }

    @Test
    void jdkHttpServerTypesResolve(@TempDir Path dir) throws Exception {
        Path file = write(dir, "src/main/java/demo/UsesHttpExchange.java",
                "package demo;\n"
                        + "import com.sun.net.httpserver.HttpExchange;\n"
                        + "class UsesHttpExchange {\n"
                        + "  void handle(final HttpExchange exchange) {}\n"
                        + "}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        assertTrue(r.unresolved.isEmpty(),
                "JDK com.sun.net.httpserver types must resolve: " + r.unresolved);
        assertTrue(r.uses.isEmpty());
    }

    @Test
    void analyzerClasspathTypesStayUnresolved(@TempDir Path dir) throws Exception {
        Path file = write(dir, "src/main/java/demo/UsesAnalyzerClass.java",
                "package demo;\n"
                        + "import com.github.javaparser.JavaParser;\n"
                        + "class UsesAnalyzerClass {\n"
                        + "  JavaParser parser;\n"
                        + "}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        boolean recorded = false;
        for (Unresolved u : r.unresolved) {
            if ("type".equals(u.kind)) {
                recorded = true;
            }
        }
        assertTrue(recorded, "analyzer classpath must not become resolvable");
    }

    @Test
    void unresolvedParentOfImplicitSuperIsRecorded(@TempDir Path dir) throws Exception {
        Path file = write(dir, "src/main/java/demo/Child.java",
                "package demo;\n"
                        + "import demo.library.Missing;\n"
                        + "class Child extends Missing {}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        boolean recorded = false;
        for (Unresolved u : r.unresolved) {
            if ("constructor_call".equals(u.kind)) {
                recorded = true;
            }
        }
        assertTrue(recorded, "unresolved implicit super must not be silently dropped");
    }

    @Test
    void staticImportMethodFieldAndNestedAreScanned(@TempDir Path dir) throws Exception {
        write(dir, "src/main/java/demo/library/Util.java",
                "package demo.library;\n"
                        + "public class Util {\n"
                        + "  public static final int CONST = 1;\n"
                        + "  public static int helper() { return 1; }\n"
                        + "  public static class Inner { public static int nested() { return 2; } }\n"
                        + "}\n");
        Path file = write(dir, "src/main/java/demo/App.java",
                "package demo;\n"
                        + "import static demo.library.Util.CONST;\n"
                        + "import static demo.library.Util.helper;\n"
                        + "import static demo.library.Util.Inner.nested;\n"
                        + "class App { int run() { return CONST + helper() + nested(); } }\n");

        SourceScan.Result r = scanWithSources(dir, file);

        assertTrue(r.uses.stream().anyMatch(u ->
                u.line == 2 && "field_access".equals(u.kind) && "demo.library.Util#CONST".equals(u.symbol)));
        assertTrue(r.uses.stream().anyMatch(u ->
                u.line == 3 && "method_call".equals(u.kind) && "demo.library.Util#helper()".equals(u.symbol)));
        assertTrue(r.uses.stream().anyMatch(u ->
                u.line == 5 && "field_access".equals(u.kind) && "demo.library.Util#CONST".equals(u.symbol)));
        assertTrue(r.uses.stream().anyMatch(u ->
                u.line == 4 && "method_call".equals(u.kind) && u.symbol.contains("nested()")));
    }

    @Test
    void multilineCallChainUsesMemberNameLine(@TempDir Path dir) throws Exception {
        write(dir, "src/main/java/demo/library/Builder.java",
                "package demo.library;\n"
                        + "public class Builder {\n"
                        + "  public Builder step() { return this; }\n"
                        + "  public void build() {}\n"
                        + "}\n");
        Path file = write(dir, "src/main/java/demo/App.java",
                "package demo;\n"
                        + "import demo.library.Builder;\n"
                        + "class App {\n"
                        + "  void run(Builder b) {\n"
                        + "    b\n"
                        + "      .step()\n"
                        + "      .build();\n"
                        + "  }\n"
                        + "}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        assertTrue(r.uses.stream().anyMatch(u -> u.line == 6 && u.symbol.endsWith("#step()")));
        assertTrue(r.uses.stream().anyMatch(u -> u.line == 7 && u.symbol.endsWith("#build()")));
    }

    @Test
    void lombokSlf4jAndDataCallsAreNotRecordedAsUnresolved(@TempDir Path dir) throws Exception {
        Path file = write(dir, "src/main/java/demo/App.java",
                "package demo;\n"
                        + "@interface Slf4j {}\n"
                        + "@interface Data {}\n"
                        + "@Slf4j\n"
                        + "@Data\n"
                        + "class App {\n"
                        + "  private int value;\n"
                        + "  void run(App other) {\n"
                        + "    log.info(\"hello\");\n"
                        + "    other.getValue();\n"
                        + "  }\n"
                        + "}\n");

        SourceScan.Result r = scanWithSources(dir, file);

        assertTrue(r.unresolved.isEmpty(), "Lombok synthetic calls should not inflate unresolved: " + r.unresolved);
    }

    private static HierarchyProbe noHierarchy() {
        return new HierarchyProbe() {
            @Override
            public Found find(String typeFqn, String name, List<String> paramTypes) {
                return null;
            }

            @Override
            public boolean isSubtypeOf(String typeFqn, String ancestorFqn) {
                return typeFqn.equals(ancestorFqn);
            }
        };
    }

    private static SourceScan.Result scan(Path root, Path file) throws Exception {
        return scanWithSources(root, file);
    }

    private static SourceScan.Result scanWithSources(Path root, Path file) throws Exception {
        TypeSolver solver = ScanSolver.create(
                List.of(root.resolve("src/main/java")), List.of(), List.of());
        List<Path> files = new ArrayList<>();
        files.add(file);
        return new SourceScan(solver, root, List.of("demo.library")).scan(files);
    }

    private static Path write(Path root, String rel, String content) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
        return p;
    }
}
