package bumpproof.analyzer;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Compiles in-memory Java sources into temporary jars for unit tests. */
final class TestJars {
    private TestJars() {
    }

    static Path compileToJar(Path jar, Map<String, String> sources) throws IOException {
        Path work = Files.createTempDirectory(jar.getParent(), "compile-");
        Path src = work.resolve("src");
        Path classes = work.resolve("classes");
        Files.createDirectories(classes);
        List<String> args = new ArrayList<>();
        args.add("--release");
        args.add("11");
        args.add("-d");
        args.add(classes.toString());
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            Path file = src.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.write(file, entry.getValue().getBytes(StandardCharsets.UTF_8));
            args.add(file.toString());
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("JDK compiler unavailable");
        }
        int rc = compiler.run(null, null, null, args.toArray(new String[0]));
        if (rc != 0) {
            throw new IllegalStateException("javac failed compiling test jar " + jar);
        }
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            List<Path> classFiles = new ArrayList<>();
            try (var stream = Files.walk(classes)) {
                stream.filter(p -> p.toString().endsWith(".class")).forEach(classFiles::add);
            }
            classFiles.sort(null);
            for (Path cf : classFiles) {
                String entry = classes.relativize(cf).toString().replace('\\', '/');
                out.putNextEntry(new ZipEntry(entry));
                out.write(Files.readAllBytes(cf));
                out.closeEntry();
            }
        }
        return jar;
    }
}
