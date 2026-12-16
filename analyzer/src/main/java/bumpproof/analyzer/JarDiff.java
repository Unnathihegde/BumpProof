package bumpproof.analyzer;

import japicmp.cmp.JApiCmpArchive;
import japicmp.cmp.JarArchiveComparator;
import japicmp.cmp.JarArchiveComparatorOptions;
import japicmp.model.JApiBehavior;
import japicmp.model.JApiChangeStatus;
import japicmp.model.JApiClass;
import japicmp.model.JApiCompatibilityChange;
import japicmp.model.JApiConstructor;
import japicmp.model.JApiField;
import japicmp.model.JApiImplementedInterface;
import japicmp.model.JApiMethod;
import japicmp.model.JApiParameter;
import japicmp.model.JApiSuperclass;
import bumpproof.analyzer.model.ApiChange;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Reads the old and new jars of the updated library and normalizes their differences. */
public final class JarDiff {
    private JarDiff() {
    }

    public static final class Result {
        public final List<ApiChange> changes = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
    }

    /** One changed artifact's old/new jar pair for the multi-artifact diff. */
    public static final class ArtifactJars {
        public final String artifact;
        public final Path oldJar;
        public final String oldVersion;
        public final Path newJar;
        public final String newVersion;

        public ArtifactJars(String artifact, Path oldJar, String oldVersion,
                            Path newJar, String newVersion) {
            this.artifact = artifact;
            this.oldJar = oldJar;
            this.oldVersion = oldVersion;
            this.newJar = newJar;
            this.newVersion = newVersion;
        }
    }

    public static Result compare(Path oldJar, String oldVersion, Path newJar, String newVersion,
                                 List<Path> classpath, String libraryArtifact) {
        String libraryPrefix = libraryArtifact + "-";
        return comparePair(oldJar, oldVersion, newJar, newVersion, classpath,
                p -> p.getFileName().toString().startsWith(libraryPrefix), null);
    }

    /**
     * Diffs every changed artifact independently, tags each change with its
     * artifact, and assigns globally unique deterministic ids in artifact order.
     */
    public static Result compareArtifacts(List<ArtifactJars> artifacts,
                                          List<Path> classpath) {
        Result all = new Result();
        Set<Path> oldJarPaths = new HashSet<>();
        Set<String> artifactPrefixes = new HashSet<>();
        for (ArtifactJars a : artifacts) {
            oldJarPaths.add(normalize(a.oldJar));
            if (a.artifact != null && !a.artifact.isEmpty()) {
                artifactPrefixes.add(a.artifact + "-");
            }
        }
        Predicate<Path> excluded = p -> {
            if (oldJarPaths.contains(normalize(p))) {
                return true;
            }
            String name = p.getFileName() == null ? "" : p.getFileName().toString();
            for (String prefix : artifactPrefixes) {
                if (name.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        };
        for (ArtifactJars a : artifacts) {
            Result one = comparePair(a.oldJar, a.oldVersion, a.newJar, a.newVersion,
                    classpath, excluded, a.artifact);
            all.warnings.addAll(one.warnings);
            all.changes.addAll(one.changes);
        }
        downgradeCrossArtifactMoves(artifacts, all);
        for (int i = 0; i < all.changes.size(); i++) {
            all.changes.get(i).id = String.format("C%03d", i + 1);
        }
        return all;
    }

    /**
     * A class reported as removed from one artifact but present in another
     * changed artifact's new jar did not disappear from the bump; it moved.
     * The removal is downgraded to a non-breaking {@code class_moved} change
     * naming the new owning artifact, and changes attributed to the class in
     * its old artifact are dropped. If the class is final in the new artifact
     * and was not final before, a {@code class_now_final} change keeps the
     * break visible. Genuine removals are left untouched.
     */
    private static void downgradeCrossArtifactMoves(List<ArtifactJars> artifacts, Result all) {
        Map<String, String> newOwner = new HashMap<>();
        Map<String, ArtifactJars> byArtifact = new HashMap<>();
        for (ArtifactJars a : artifacts) {
            if (a.artifact == null || a.artifact.isEmpty()) {
                continue;
            }
            byArtifact.put(a.artifact, a);
            for (String fqn : classNames(a.newJar)) {
                newOwner.putIfAbsent(fqn, a.artifact);
            }
        }
        Set<String> moved = new HashSet<>();
        Map<String, String> movedFrom = new HashMap<>();
        List<ApiChange> extra = new ArrayList<>();
        for (ApiChange ch : all.changes) {
            if (!"class_removed".equals(ch.kind)) {
                continue;
            }
            String target = newOwner.get(ch.oldName);
            if (target == null || target.equals(ch.artifact)) {
                continue;
            }
            ch.kind = "class_moved";
            ch.newName = target;
            ch.description = "class moved from " + ch.artifact + " to " + target
                    + ": " + ch.oldName;
            ch.binaryCompatible = true;
            ch.sourceCompatible = true;
            moved.add(ch.oldName);
            movedFrom.put(ch.oldName, ch.artifact);
            ArtifactJars from = byArtifact.get(ch.artifact);
            ArtifactJars to = byArtifact.get(target);
            if (from != null && to != null && becameFinal(from.oldJar, to.newJar, ch.oldName)) {
                // The move does not hide a class-level break: an existing subclass
                // can no longer extend a class that is final in its new artifact.
                extra.add(new ApiChange(null, "class_now_final", ch.oldName, null,
                        "class is now final: " + ch.oldName, false, false));
                extra.get(extra.size() - 1).artifact = ch.artifact;
            }
        }
        if (!moved.isEmpty()) {
            all.changes.removeIf(ch -> !"class_moved".equals(ch.kind)
                    && !"class_now_final".equals(ch.kind)
                    && moved.contains(ownerOf(ch.oldName))
                    && ch.artifact != null
                    && ch.artifact.equals(movedFrom.get(ownerOf(ch.oldName))));
            all.changes.addAll(extra);
        }
    }

    private static boolean becameFinal(Path oldJar, Path newJar, String fqn) {
        int oldAccess = classAccess(oldJar, fqn);
        int newAccess = classAccess(newJar, fqn);
        return oldAccess >= 0 && newAccess >= 0
                && (oldAccess & 0x0010) == 0 && (newAccess & 0x0010) != 0;
    }

    private static int classAccess(Path jar, String fqn) {
        String entry = fqn.replace('.', '/') + ".class";
        try (JarFile jf = new JarFile(jar.toFile())) {
            JarEntry e = jf.getJarEntry(entry);
            if (e == null) {
                return -1;
            }
            try (InputStream raw = jf.getInputStream(e);
                 DataInputStream in = new DataInputStream(raw)) {
                if (in.readInt() != 0xCAFEBABE) {
                    return -1;
                }
                in.readUnsignedShort(); // minor
                in.readUnsignedShort(); // major
                int poolCount = in.readUnsignedShort();
                for (int i = 1; i < poolCount; i++) {
                    int tag = in.readUnsignedByte();
                    switch (tag) {
                        case 7:  // Class
                        case 8:  // String
                        case 16: // MethodType
                        case 19: // Module
                        case 20: // Package
                            in.skipBytes(2);
                            break;
                        case 15: // MethodHandle
                            in.skipBytes(3);
                            break;
                        case 3:  // Integer
                        case 4:  // Float
                        case 9:  // Fieldref
                        case 10: // Methodref
                        case 11: // InterfaceMethodref
                        case 12: // NameAndType
                        case 17: // Dynamic
                        case 18: // InvokeDynamic
                            in.skipBytes(4);
                            break;
                        case 5:  // Long
                        case 6:  // Double
                            in.skipBytes(8);
                            i++;
                            break;
                        case 1:  // Utf8
                            in.skipBytes(in.readUnsignedShort());
                            break;
                        default:
                            return -1;
                    }
                }
                return in.readUnsignedShort();
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + entry + " in " + jar, e);
        }
    }

    private static Set<String> classNames(Path jar) {
        Set<String> names = new HashSet<>();
        try (JarFile jf = new JarFile(jar.toFile())) {
            java.util.Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.endsWith(".class") && !name.endsWith("module-info.class")
                        && !name.endsWith("package-info.class")) {
                    names.add(name.substring(0, name.length() - ".class".length())
                            .replace('/', '.'));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read new jar " + jar, e);
        }
        return names;
    }

    private static String ownerOf(String name) {
        if (name == null) {
            return null;
        }
        int hash = name.indexOf('#');
        return hash < 0 ? name : name.substring(0, hash);
    }

    private static Path normalize(Path p) {
        return p.toAbsolutePath().normalize();
    }

    private static Result comparePair(Path oldJar, String oldVersion, Path newJar,
                                      String newVersion, List<Path> classpath,
                                      Predicate<Path> excluded, String artifact) {
        Result result = new Result();
        JarArchiveComparatorOptions options = new JarArchiveComparatorOptions();
        options.getIgnoreMissingClasses().setIgnoreAllMissingClasses(true);

        List<String> cp = new ArrayList<>();
        for (Path p : classpath) {
            // Never let an old updated jar satisfy references while the new side is analysed.
            if (excluded.test(p)) {
                continue;
            }
            cp.add(p.toAbsolutePath().toString());
        }
        options.setOldClassPath(cp);
        options.setNewClassPath(cp);

        List<JApiClass> classes;
        try {
            JarArchiveComparator comparator = new JarArchiveComparator(options);
            classes = comparator.compare(
                    new JApiCmpArchive(oldJar.toFile(), oldVersion),
                    new JApiCmpArchive(newJar.toFile(), newVersion));
        } catch (Throwable t) {
            throw new IllegalStateException("japicmp failed: " + t, t);
        }
        if (classes.isEmpty()) {
            result.warnings.add("japicmp returned no classes; jar diff is empty");
        }

        Set<String> seen = new LinkedHashSet<>();
        for (JApiClass c : classes) {
            String fqn = c.getFullyQualifiedName();
            JApiChangeStatus st = c.getChangeStatus();
            if (st == JApiChangeStatus.REMOVED) {
                add(result, seen, "class_removed", fqn, null, "class removed: " + fqn,
                        c.isBinaryCompatible(), c.isSourceCompatible());
                continue;
            }
            if (st == JApiChangeStatus.NEW) {
                add(result, seen, "class_added", fqn, null, "class added: " + fqn,
                        c.isBinaryCompatible(), c.isSourceCompatible());
                continue;
            }
            if (st != JApiChangeStatus.MODIFIED) {
                continue;
            }

            JApiSuperclass sup = c.getSuperclass();
            if (sup.getChangeStatus() == JApiChangeStatus.MODIFIED) {
                add(result, seen, "superclass_changed",
                        sup.getOldSuperclassName().orElse(null),
                        sup.getNewSuperclassName().orElse(null),
                        "superclass changed: " + sup.getOldSuperclassName().orElse("?")
                                + " -> " + sup.getNewSuperclassName().orElse("?"),
                        sup.isBinaryCompatible(), sup.isSourceCompatible());
            }
            for (JApiImplementedInterface i : c.getInterfaces()) {
                if (i.getChangeStatus() == JApiChangeStatus.REMOVED) {
                    add(result, seen, "interface_removed", i.getFullyQualifiedName(), null,
                            "interface no longer implemented: " + i.getFullyQualifiedName(),
                            i.isBinaryCompatible(), i.isSourceCompatible());
                } else if (i.getChangeStatus() == JApiChangeStatus.NEW) {
                    add(result, seen, "interface_added", i.getFullyQualifiedName(), null,
                            "interface now implemented: " + i.getFullyQualifiedName(),
                            i.isBinaryCompatible(), i.isSourceCompatible());
                }
            }

            for (JApiMethod m : c.getMethods()) {
                methodChanges(result, seen, fqn, m);
            }
            for (JApiConstructor ctor : c.getConstructors()) {
                String sig = signature(fqn, ctor, "<init>");
                if (ctor.getChangeStatus() == JApiChangeStatus.REMOVED) {
                    add(result, seen, "constructor_removed", sig, null,
                            "constructor removed: " + sig,
                            ctor.isBinaryCompatible(), ctor.isSourceCompatible());
                } else if (ctor.getChangeStatus() == JApiChangeStatus.NEW) {
                    add(result, seen, "constructor_added", sig, null,
                            "constructor added: " + sig,
                            ctor.isBinaryCompatible(), ctor.isSourceCompatible());
                }
            }
            for (JApiField f : c.getFields()) {
                String name = fqn + "#" + f.getName();
                if (f.getChangeStatus() == JApiChangeStatus.REMOVED) {
                    add(result, seen, "field_removed", name, null,
                            "field removed: " + name,
                            f.isBinaryCompatible(), f.isSourceCompatible());
                } else if (f.getChangeStatus() == JApiChangeStatus.NEW) {
                    add(result, seen, "field_added", name, null,
                            "field added: " + name,
                            f.isBinaryCompatible(), f.isSourceCompatible());
                }
            }
        }

        if (artifact != null) {
            for (ApiChange ch : result.changes) {
                ch.artifact = artifact;
            }
        }
        result.changes.sort(Comparator
                .comparing((ApiChange ch) -> ch.kind)
                .thenComparing(ch -> ch.oldName == null ? "" : ch.oldName)
                .thenComparing(ch -> ch.newName == null ? "" : ch.newName));
        for (int i = 0; i < result.changes.size(); i++) {
            result.changes.get(i).id = String.format("C%03d", i + 1);
        }
        return result;
    }

    private static void methodChanges(Result result, Set<String> seen, String owner, JApiMethod m) {
        String sig = signature(owner, m, m.getName());
        if (m.getChangeStatus() == JApiChangeStatus.REMOVED) {
            add(result, seen, "method_removed", sig, null, "method removed: " + sig,
                    m.isBinaryCompatible(), m.isSourceCompatible());
            return;
        }
        if (m.getChangeStatus() == JApiChangeStatus.NEW) {
            add(result, seen, "method_added", sig, null, "method added: " + sig,
                    m.isBinaryCompatible(), m.isSourceCompatible());
            return;
        }
        if (m.getChangeStatus() != JApiChangeStatus.MODIFIED) {
            return;
        }
        if (m.getReturnType().getChangeStatus() == JApiChangeStatus.MODIFIED) {
            String oldType = m.getReturnType().getOldReturnType();
            String newType = m.getReturnType().getNewReturnType();
            add(result, seen, "return_type_changed", sig, newType,
                    "return type changed: " + oldType + " -> " + newType,
                    m.getReturnType().isBinaryCompatible(), m.getReturnType().isSourceCompatible());
        }
        for (JApiCompatibilityChange cc : m.getCompatibilityChanges()) {
            String kind = mapKind(cc.getType().name());
            if (kind == null || "return_type_changed".equals(kind) || "method_removed".equals(kind)) {
                continue;
            }
            add(result, seen, kind, sig, null,
                    "compatibility change " + cc.getType().name() + " on " + sig,
                    cc.isBinaryCompatible(), cc.isSourceCompatible());
        }
    }

    private static String mapKind(String japicmpType) {
        switch (japicmpType) {
            case "METHOD_RETURN_TYPE_CHANGED":
                return "return_type_changed";
            case "METHOD_PARAMETER_TYPE_CHANGED":
                return "parameter_type_changed";
            case "METHOD_REMOVED":
                return "method_removed";
            case "METHOD_NOW_ABSTRACT":
            case "METHOD_NOW_FINAL":
            case "METHOD_NOW_STATIC":
            case "METHOD_LESS_ACCESSIBLE":
            case "METHOD_ADDED_TO_INTERFACE":
            case "METHOD_ABSTRACT_ADDED_TO_CLASS":
            case "METHOD_ABSTRACT_ADDED_IN_IMPLEMENTED_INTERFACE":
            case "METHOD_DEFAULT_ADDED_IN_IMPLEMENTED_INTERFACE":
            case "METHOD_LESS_ACCESSIBLE_THAN_IN_SUPERCLASS":
                return japicmpType.toLowerCase();
            default:
                return null;
        }
    }

    private static String signature(String owner, JApiBehavior b, String name) {
        List<String> params = new ArrayList<>();
        for (JApiParameter p : b.getParameters()) {
            params.add(p.getType());
        }
        return Canon.signature(owner, name, params);
    }

    private static void add(Result result, Set<String> seen, String kind,
                            String oldName, String newName, String description,
                            boolean binaryCompatible, boolean sourceCompatible) {
        String key = kind + "\u0000" + oldName + "\u0000" + newName;
        if (!seen.add(key)) {
            return;
        }
        result.changes.add(new ApiChange(null, kind, oldName, newName, description,
                binaryCompatible, sourceCompatible));
    }
}
