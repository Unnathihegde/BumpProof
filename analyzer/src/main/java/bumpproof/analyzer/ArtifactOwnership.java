package bumpproof.analyzer;

import bumpproof.analyzer.model.Use;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Maps a library class to the changed artifact whose old jar owns it. Only
 * used in the multi-artifact path; the first artifact in deterministic order
 * wins when a class name appears in more than one old jar.
 */
final class ArtifactOwnership {
    private final Map<String, String> ownerByClass = new HashMap<>();
    private final Set<String> duplicateWarned = new LinkedHashSet<>();

    private ArtifactOwnership() {
    }

    static ArtifactOwnership read(List<JarDiff.ArtifactJars> artifacts,
                                  List<String> warnings) throws IOException {
        ArtifactOwnership ownership = new ArtifactOwnership();
        for (JarDiff.ArtifactJars artifact : artifacts) {
            Set<String> seenInJar = new LinkedHashSet<>();
            try (ZipFile zip = new ZipFile(artifact.oldJar.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory()) {
                        continue;
                    }
                    String name = entry.getName();
                    if (!name.endsWith(".class") || name.startsWith("META-INF/")) {
                        continue;
                    }
                    String internal = name.substring(0, name.length() - ".class".length());
                    if (internal.equals("module-info") || internal.endsWith("/module-info")) {
                        continue;
                    }
                    String dotted = internal.replace('/', '.');
                    if (!seenInJar.add(dotted)) {
                        continue;
                    }
                    String existing = ownership.ownerByClass.get(dotted);
                    if (existing == null) {
                        ownership.ownerByClass.put(dotted, artifact.artifact);
                    } else if (!existing.equals(artifact.artifact)
                            && ownership.duplicateWarned.add(dotted)) {
                        warnings.add("duplicate class " + dotted
                                + " in changed artifacts " + existing + " and "
                                + artifact.artifact + "; attributed to " + existing);
                    }
                }
            }
        }
        return ownership;
    }

    /** Tags each resolved use with the changed artifact that owns its declaring class. */
    void assign(List<Use> uses) {
        for (Use u : uses) {
            String owner = ownerClass(u);
            if (owner == null) {
                continue;
            }
            for (String candidate : candidates(owner)) {
                String artifact = ownerByClass.get(candidate);
                if (artifact != null) {
                    u.artifact = artifact;
                    break;
                }
            }
        }
    }

    private static String ownerClass(Use u) {
        switch (String.valueOf(u.kind)) {
            case "import":
            case "type_reference":
            case "extends":
            case "implements":
            case "annotation":
                return u.symbol;
            default:
                if (u.declaringType != null && !u.declaringType.trim().isEmpty()) {
                    return u.declaringType;
                }
                if (u.symbol != null) {
                    int hash = u.symbol.indexOf('#');
                    return hash > 0 ? u.symbol.substring(0, hash) : u.symbol;
                }
                return null;
        }
    }

    /** Direct binary name first, then source-style nested names with '$'. */
    private static List<String> candidates(String className) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String clean = className.trim();
        if (clean.isEmpty()) {
            return new ArrayList<>();
        }
        String[] parts = clean.split("\\.", -1);
        for (int split = parts.length; split >= 1; split--) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < split; i++) {
                if (i > 0) {
                    sb.append('.');
                }
                sb.append(parts[i]);
            }
            if (split < parts.length) {
                sb.append('.');
                for (int i = split; i < parts.length; i++) {
                    if (i > split) {
                        sb.append('$');
                    }
                    sb.append(parts[i]);
                }
            }
            out.add(sb.toString());
        }
        return new ArrayList<>(out);
    }
}
