package bumpproof.analyzer;

import bumpproof.analyzer.model.AnalysisReport;
import bumpproof.analyzer.model.Use;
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

class CompilerCrosscheckTest {

    @Test
    void coveredAndMissedErrorsAreBothListed(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("breaking.log");
        Files.write(log, ("[ERROR] /proj/src/main/java/demo/A.java:[10,5] cannot find symbol\n"
                + "[ERROR] /proj/src/main/java/demo/A.java:[10,5] cannot find symbol\n"
                + "[INFO] BUILD FAILURE\n"
                + "[ERROR] /proj/src/main/java/demo/A.java:[20,1] error: other\n")
                .getBytes(StandardCharsets.UTF_8));

        Use covered = use("src/main/java/demo/A.java", 10, "affected");
        Use notAffected = use("src/main/java/demo/A.java", 20, "unaffected");
        List<Use> uses = new ArrayList<>();
        uses.add(covered);
        uses.add(notAffected);

        AnalysisReport.CompilerCrosscheck cc =
                CompilerCrosscheck.run(log, "/proj", uses, new ArrayList<>());

        assertEquals(2, cc.uniqueErrors, "duplicate diagnostics must collapse");
        assertEquals(1, cc.covered);
        assertEquals(1, cc.missed);
        assertTrue(cc.errors.get(0).covered);
        assertFalse(cc.errors.get(1).covered);
        assertTrue(cc.errors.get(1).reason.contains("none is marked affected"));
    }

    @Test
    void unresolvedOnlyLineExplainsTheMiss(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("breaking.log");
        Files.write(log, "[ERROR] /proj/src/main/java/demo/A.java:[30,2] cannot find symbol\n"
                .getBytes(StandardCharsets.UTF_8));

        List<bumpproof.analyzer.model.Unresolved> unresolved = new ArrayList<>();
        bumpproof.analyzer.model.Unresolved u = new bumpproof.analyzer.model.Unresolved();
        u.id = "X001";
        u.file = "src/main/java/demo/A.java";
        u.line = 30;
        u.kind = "method_call";
        u.reason = "UnsolvedSymbolException: x";
        unresolved.add(u);

        AnalysisReport.CompilerCrosscheck cc =
                CompilerCrosscheck.run(log, "/proj", new ArrayList<>(), unresolved);

        assertEquals(1, cc.missed);
        assertTrue(cc.errors.get(0).reason.contains("X001"));
    }

    private static Use use(String file, int line, String status) {
        Use u = new Use();
        u.file = file;
        u.line = line;
        u.status = status;
        u.kind = "method_call";
        u.symbol = "a.B#c()";
        return u;
    }
}
