package bumpproof.analyzer;

import bumpproof.analyzer.model.ApiChange;
import bumpproof.analyzer.model.Use;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Additive post-link check: a surviving library use is affected when the new
 * jar's class file major version is higher than the project's target Java
 * major version. Compatible classes keep their existing status and reason.
 */
public final class ClassVersionCheck {
    public static final String KIND = "class_file_version_too_new";
    public static final String UNKNOWN = "unknown";

    private ClassVersionCheck() {
    }

    /** Legacy single-artifact entry point. */
    public static void apply(List<Use> uses, List<ApiChange> changes,
                             ClassFileVersions versions, int targetMajor,
                             List<String> warnings) {
        if (targetMajor <= 0) {
            warnings.add("project target Java version unknown; class-file version check skipped");
            return;
        }
        if (versions == null) {
            warnings.add("class file versions unavailable; class-file version check skipped");
            return;
        }
        applyInternal(uses, changes, versions, null, targetMajor, warnings);
    }

    /**
     * Multi-artifact entry point: each use is checked only against the new jar
     * of the artifact it is tagged with. Untagged uses are left untouched.
     */
    public static void applyByArtifact(List<Use> uses, List<ApiChange> changes,
                                       Map<String, ClassFileVersions> versionsByArtifact,
                                       int targetMajor, List<String> warnings) {
        if (targetMajor <= 0) {
            warnings.add("project target Java version unknown; class-file version check skipped");
            return;
        }
        if (versionsByArtifact == null) {
            warnings.add("class file versions unavailable; class-file version check skipped");
            return;
        }
        applyInternal(uses, changes, null, versionsByArtifact, targetMajor, warnings);
    }

    private static void applyInternal(List<Use> uses, List<ApiChange> changes,
                                      ClassFileVersions singleVersions,
                                      Map<String, ClassFileVersions> versionsByArtifact,
                                      int targetMajor, List<String> warnings) {
        boolean multi = versionsByArtifact != null;
        Map<String, ApiChange> changeByClass = new HashMap<>();
        Set<String> warnedUnknown = new LinkedHashSet<>();
        for (Use u : uses) {
            ClassFileVersions versions = singleVersions;
            if (multi) {
                if (u.artifact == null) {
                    continue;
                }
                versions = versionsByArtifact.get(u.artifact);
                if (versions == null) {
                    continue;
                }
            }
            for (String className : candidateClasses(u)) {
                ClassFileVersions.Lookup lookup = versions.lookup(className);
                if (!lookup.found) {
                    continue;
                }
                if (lookup.major == null) {
                    if (u.classFileVersion == null) {
                        u.classFileVersion = UNKNOWN;
                    }
                    String warnKey = multi ? u.artifact + "\u0000" + className : className;
                    if (warnedUnknown.add(warnKey)) {
                        warnings.add("class file version unknown for " + className);
                    }
                    continue;
                }
                String major = String.valueOf(lookup.major);
                if (lookup.major > targetMajor && !"affected".equals(u.status)) {
                    u.classFileVersion = major;
                    String description = "class file version " + lookup.major
                            + " > target " + targetMajor;
                    String changeKey = multi ? u.artifact + "\u0000" + className : className;
                    ApiChange change = changeByClass.get(changeKey);
                    if (change == null) {
                        change = new ApiChange(null, KIND, className, major,
                                description, false, false);
                        if (multi) {
                            change.artifact = u.artifact;
                        }
                        change.id = String.format("C%03d", changes.size() + 1);
                        changes.add(change);
                        changeByClass.put(changeKey, change);
                    }
                    u.status = "affected";
                    if (!u.changes.contains(change.id)) {
                        u.changes.add(change.id);
                    }
                    u.reason = description;
                    break;
                }
                if (u.classFileVersion == null) {
                    u.classFileVersion = major;
                }
            }
        }
    }

    private static List<String> candidateClasses(Use u) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        switch (String.valueOf(u.kind)) {
            case "import":
            case "type_reference":
            case "extends":
            case "implements":
            case "annotation":
                add(out, u.symbol);
                add(out, u.declaringType);
                break;
            default:
                add(out, u.declaringType);
                add(out, u.receiverType);
                if (u.declaringType == null && u.symbol != null) {
                    int hash = u.symbol.indexOf('#');
                    if (hash > 0) {
                        add(out, u.symbol.substring(0, hash));
                    }
                }
                break;
        }
        return new ArrayList<>(out);
    }

    private static void add(Set<String> out, String className) {
        if (className != null && !className.trim().isEmpty()) {
            out.add(className);
        }
    }
}
