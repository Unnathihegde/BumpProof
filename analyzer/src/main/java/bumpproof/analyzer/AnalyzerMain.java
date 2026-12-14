package bumpproof.analyzer;

import bumpproof.analyzer.model.AnalysisReport;
import bumpproof.analyzer.model.ApiChange;
import bumpproof.analyzer.model.Use;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JarTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** CLI entry point: java -jar analyzer-jar-with-dependencies.jar --manifest ... --out ... */
public final class AnalyzerMain {
    private AnalyzerMain() {
    }

    public static void main(String[] args) {
        Path manifestPath = null;
        Path out = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--manifest":
                    manifestPath = Paths.get(args[++i]);
                    break;
                case "--out":
                    out = Paths.get(args[++i]);
                    break;
                default:
                    System.err.println("unknown argument: " + args[i]);
                    System.exit(2);
            }
        }
        if (manifestPath == null || out == null) {
            System.err.println("usage: analyzer --manifest <extraction.json> --out <report.json>");
            System.exit(2);
        }
        try {
            int rc = run(manifestPath, out);
            System.exit(rc);
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            System.exit(3);
        }
    }

    static int run(Path manifestPath, Path out) throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        Manifest m = mapper.readValue(manifestPath.toFile(), Manifest.class);

        Path oldJar = Paths.get(m.jars.oldJar.path);
        Path newJar = Paths.get(m.jars.newJar.path);
        Path sourceRoot = Paths.get(m.source.root);
        List<Path> mainDirs = sourceDirs(m.source.mainDirs, m.source.mainDir);
        List<Path> testDirs = sourceDirs(m.source.testDirs, m.source.testDir);
        List<Path> classpath = new ArrayList<>();
        for (String s : m.classpath.jars) {
            classpath.add(Paths.get(s));
        }
        if (m.libraryPackages == null || m.libraryPackages.isEmpty()) {
            throw new IllegalStateException(
                    "manifest has no libraryPackages; re-run scripts/analyze.py");
        }
        String libraryArtifact = artifactOf(m.caseInfo.library);

        JarDiff.Result diff = JarDiff.compare(oldJar, m.jars.oldJar.version,
                newJar, m.jars.newJar.version, classpath, libraryArtifact);

        CombinedTypeSolver scanSolver = new CombinedTypeSolver();
        scanSolver.add(new ReflectionTypeSolver());
        for (Path dir : mainDirs) {
            if (Files.isDirectory(dir)) {
                scanSolver.add(new JavaParserTypeSolver(dir.toFile()));
            }
        }
        for (Path dir : testDirs) {
            if (Files.isDirectory(dir)) {
                scanSolver.add(new JavaParserTypeSolver(dir.toFile()));
            }
        }
        for (Path jar : classpath) {
            if (Files.isRegularFile(jar)) {
                scanSolver.add(new JarTypeSolver(jar.toString()));
            }
        }

        List<Path> sources = new ArrayList<>();
        for (Path dir : mainDirs) {
            addJavaFiles(dir, sources);
        }
        for (Path dir : testDirs) {
            addJavaFiles(dir, sources);
        }
        sources.sort(Comparator.comparing(Path::toString));

        SourceScan.Result scan = new SourceScan(scanSolver, sourceRoot,
                m.libraryPackages).scan(sources);

        TypeSolver oldSolver = jarSolver(oldJar, classpath, libraryArtifact);
        TypeSolver newSolver = jarSolver(newJar, classpath, libraryArtifact);
        Linker linker = new Linker(diff.changes,
                new JavaParserHierarchyProbe(newSolver),
                new JavaParserHierarchyProbe(oldSolver));
        linker.link(scan.uses);

        scan.uses.sort(Comparator
                .comparing((Use u) -> u.file)
                .thenComparingInt(u -> u.line)
                .thenComparingInt(u -> u.column)
                .thenComparing(u -> u.kind)
                .thenComparing(u -> u.symbol));
        for (int i = 0; i < scan.uses.size(); i++) {
            scan.uses.get(i).id = String.format("U%03d", i + 1);
        }
        scan.unresolved.sort(Comparator
                .comparing((bumpproof.analyzer.model.Unresolved u) -> u.file)
                .thenComparingInt(u -> u.line)
                .thenComparingInt(u -> u.column));
        for (int i = 0; i < scan.unresolved.size(); i++) {
            scan.unresolved.get(i).id = String.format("X%03d", i + 1);
        }

        AnalysisReport report = new AnalysisReport();
        report.generatedAt = Instant.now().toString();
        report.caseInfo = new AnalysisReport.CaseInfo();
        report.caseInfo.sha = m.caseInfo.sha;
        report.caseInfo.project = m.caseInfo.project;
        report.caseInfo.library = m.caseInfo.library;
        report.caseInfo.oldVersion = m.caseInfo.oldVersion;
        report.caseInfo.newVersion = m.caseInfo.newVersion;
        report.caseInfo.javaVersion = m.caseInfo.javaVersion;
        report.caseInfo.expectedCategory = m.caseInfo.expectedCategory;

        report.inputs.images = images(m);
        report.inputs.source.root = m.source.root;
        report.inputs.source.mainDir = m.source.mainDir;
        report.inputs.source.testDir = m.source.testDir;
        report.inputs.source.mainDirs = dirStrings(m.source.mainDirs, m.source.mainDir);
        report.inputs.source.testDirs = dirStrings(m.source.testDirs, m.source.testDir);
        report.inputs.source.mainFiles = m.source.mainFiles;
        report.inputs.source.testFiles = m.source.testFiles;
        report.inputs.source.pruned = m.source.pruned;
        report.inputs.source.prePomSha256 = m.source.prePomSha256;
        report.inputs.source.breakingPomSha256 = m.source.breakingPomSha256;
        report.inputs.source.pomChanged = m.source.pomChanged;

        report.inputs.jars.oldJar = jarInfo(m.jars.oldJar, oldJar);
        report.inputs.jars.newJar = jarInfo(m.jars.newJar, newJar);

        report.inputs.tools.javaVersion = System.getProperty("java.version");
        report.inputs.classpath.method = m.classpath.method;
        report.inputs.classpath.log = m.classpath.log;
        report.inputs.classpath.libraryJar = m.classpath.libraryJar;
        report.inputs.classpath.exitCode = m.classpath.exitCode;
        report.inputs.classpath.jars = m.classpath.jars;
        report.inputs.classpath.containerJars = m.classpath.containerJars;
        report.inputs.classpath.missing = m.classpath.missing;

        for (Path jar : classpath) {
            if (Files.isRegularFile(jar)) {
                report.inputs.typeSolverJars.add(new AnalysisReport.JarRef(
                        jar.toAbsolutePath().toString(), sha256(jar)));
            }
        }

        report.apiChanges = diff.changes;
        report.uses = scan.uses;
        report.unresolved = scan.unresolved;

        report.compilerCrosscheck = CompilerCrosscheck.run(
                m.breakingLog == null ? null : Paths.get(m.breakingLog),
                m.projectRootContainer, scan.uses, scan.unresolved);

        report.warnings.addAll(diff.warnings);
        report.warnings.addAll(scan.warnings);
        for (String missing : m.classpath.missing) {
            report.warnings.add("classpath entry missing on host: " + missing);
        }

        summarize(report);

        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        mapper.enable(SerializationFeature.INDENT_OUTPUT);
        mapper.writeValue(out.toFile(), report);

        System.out.println("analysis  " + out);
        System.out.printf("changes   %d%n", report.apiChanges.size());
        System.out.printf("uses      %d total, %d affected, %d unaffected, %d unresolved-symbols%n",
                report.summary.usesTotal, report.summary.affected,
                report.summary.unaffected, report.summary.unresolvedSymbolsTotal);
        if (report.compilerCrosscheck != null && report.compilerCrosscheck.uniqueErrors > 0) {
            System.out.printf("compiler  %d unique errors, %d covered, %d without an affected use%n",
                    report.compilerCrosscheck.uniqueErrors,
                    report.compilerCrosscheck.covered,
                    report.compilerCrosscheck.missed);
        }
        return 0;
    }

    private static void summarize(AnalysisReport report) {
        AnalysisReport.Summary s = report.summary;
        s.unresolvedSymbolsTotal = report.unresolved.size();
        Map<String, Integer> byKind = new TreeMap<>();
        Map<String, Integer> byStatus = new TreeMap<>();
        Map<String, Integer> byFile = new TreeMap<>();
        for (Use u : report.uses) {
            s.usesTotal++;
            if ("affected".equals(u.status)) {
                s.affected++;
            } else if ("unaffected".equals(u.status)) {
                s.unaffected++;
            } else {
                s.unresolvedUses++;
            }
            byKind.merge(u.kind, 1, Integer::sum);
            byStatus.merge(String.valueOf(u.status), 1, Integer::sum);
            byFile.merge(u.file, 1, Integer::sum);
        }
        s.byKind = byKind;
        s.byStatus = byStatus;
        s.byFile = byFile;
    }

    private static AnalysisReport.Images images(Manifest m) {
        AnalysisReport.Images imgs = new AnalysisReport.Images();
        imgs.pre = image(m.images.pre);
        imgs.breaking = image(m.images.breaking);
        return imgs;
    }

    private static AnalysisReport.ImageInfo image(Manifest.Image in) {
        if (in == null) {
            return null;
        }
        AnalysisReport.ImageInfo out = new AnalysisReport.ImageInfo();
        out.ref = in.ref;
        out.digest = in.digest;
        out.id = in.id;
        out.container = in.container;
        return out;
    }

    private static AnalysisReport.JarInfo jarInfo(Manifest.Jar in, Path path) {
        AnalysisReport.JarInfo out = new AnalysisReport.JarInfo();
        out.path = path.toAbsolutePath().toString();
        out.version = in.version;
        out.sha256 = in.sha256;
        out.bytes = in.bytes;
        out.classMajor = in.classMajor;
        return out;
    }

    private static TypeSolver jarSolver(Path jar, List<Path> classpath,
                                        String libraryArtifact) throws IOException {
        CombinedTypeSolver solver = new CombinedTypeSolver();
        solver.add(new ReflectionTypeSolver());
        solver.add(new JarTypeSolver(jar.toString()));
        String libraryPrefix = libraryArtifact + "-";
        for (Path p : classpath) {
            String name = p.getFileName().toString();
            if (name.startsWith(libraryPrefix) || p.equals(jar) || !Files.isRegularFile(p)) {
                continue;
            }
            solver.add(new JarTypeSolver(p.toString()));
        }
        return solver;
    }

    /** Manifest v2 lists every module; a v1 manifest has a single dir. */
    private static List<Path> sourceDirs(List<String> dirs, String legacy) {
        List<Path> out = new ArrayList<>();
        if (dirs != null) {
            for (String s : dirs) {
                if (s != null && !s.isEmpty()) {
                    out.add(Paths.get(s));
                }
            }
        }
        if (out.isEmpty() && legacy != null && !legacy.isEmpty()) {
            out.add(Paths.get(legacy));
        }
        return out;
    }

    private static List<String> dirStrings(List<String> dirs, String legacy) {
        List<String> out = new ArrayList<>();
        if (dirs != null) {
            for (String s : dirs) {
                if (s != null && !s.isEmpty()) {
                    out.add(s);
                }
            }
        }
        if (out.isEmpty() && legacy != null && !legacy.isEmpty()) {
            out.add(legacy);
        }
        return out;
    }

    private static String artifactOf(String library) {
        if (library == null) {
            return "";
        }
        int colon = library.indexOf(':');
        return colon < 0 ? library : library.substring(colon + 1);
    }

    private static void addJavaFiles(Path dir, List<Path> out) throws IOException {
        if (dir == null || !Files.isDirectory(dir)) {
            return;
        }
        try (java.util.stream.Stream<Path> stream = Files.walk(dir)) {
            stream.filter(p -> p.toString().endsWith(".java"))
                    .filter(Files::isRegularFile)
                    .forEach(out::add);
        }
    }

    static String sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = Files.readAllBytes(path);
        byte[] hash = digest.digest(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
