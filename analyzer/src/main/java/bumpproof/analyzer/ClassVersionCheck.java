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
        Map<String, ApiChange> changeByClass = new HashMap<>();
        Set<String> warnedUnknown = new LinkedHashSet<>();
        for (Use u : uses) {
            for (String className : candidateClasses(u)) {
                ClassFileVersions.Lookup lookup = versions.lookup(className);
                if (!lookup.found) {
                    continue;
                }
                if (lookup.major == null) {
                    if (u.classFileVersion == null) {
                        u.classFileVersion = UNKNOWN;
                    }
                    if (warnedUnknown.add(className)) {
                        warnings.add("class file version unknown for " + className);
                    }
                    continue;
                }
                String major = String.valueOf(lookup.major);
                if (lookup.major > targetMajor && !"affected".equals(u.status)) {
                    u.classFileVersion = major;
                    String description = "class file version " + lookup.major
                            + " > target " + targetMajor;
                    ApiChange change = changeByClass.get(className);
                    if (change == null) {
                        change = new ApiChange(null, KIND, className, major,
                                description, false, false);
                        change.id = String.format("C%03d", changes.size() + 1);
                        changes.add(change);
                        changeByClass.put(className, change);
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
