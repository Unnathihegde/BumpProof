package bumpproof.analyzer;

import com.github.javaparser.symbolsolver.resolution.typesolvers.ClassLoaderTypeSolver;

/**
 * Resolves only the JDK's {@code com.sun.net.httpserver} package.
 *
 * <p>{@link com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver}
 * is JRE-only and accepts only {@code java.} / {@code javax.}, so it rejects
 * this JDK module. Opening the analyzer classloader without a filter would also
 * make the analyzer's own dependencies resolvable, which is not the project's
 * classpath. This solver exposes exactly the JDK package we need.
 */
final class JdkHttpServerTypeSolver extends ClassLoaderTypeSolver {
    private static final String PREFIX = "com.sun.net.httpserver.";

    JdkHttpServerTypeSolver() {
        super(ClassLoader.getSystemClassLoader());
    }

    @Override
    protected boolean filterName(String name) {
        return name.startsWith(PREFIX);
    }
}
