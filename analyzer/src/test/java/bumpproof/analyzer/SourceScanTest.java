package bumpproof.analyzer;

import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    private static SourceScan.Result scan(Path root, Path file) {
        TypeSolver solver = new CombinedTypeSolver(new ReflectionTypeSolver());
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
