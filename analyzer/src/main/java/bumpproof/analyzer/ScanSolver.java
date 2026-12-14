package bumpproof.analyzer;

import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JarTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Builds the type solver used to resolve the project's -pre sources. */
final class ScanSolver {
    private ScanSolver() {
    }

    static CombinedTypeSolver create(List<Path> mainDirs, List<Path> testDirs,
                                     List<Path> classpath) throws IOException {
        CombinedTypeSolver solver = new CombinedTypeSolver();
        solver.add(new ReflectionTypeSolver());
        solver.add(new JdkHttpServerTypeSolver());
        for (Path dir : mainDirs) {
            if (Files.isDirectory(dir)) {
                solver.add(new JavaParserTypeSolver(dir.toFile()));
            }
        }
        for (Path dir : testDirs) {
            if (Files.isDirectory(dir)) {
                solver.add(new JavaParserTypeSolver(dir.toFile()));
            }
        }
        for (Path jar : classpath) {
            if (Files.isRegularFile(jar)) {
                solver.add(new JarTypeSolver(jar.toString()));
            }
        }
        return solver;
    }
}
