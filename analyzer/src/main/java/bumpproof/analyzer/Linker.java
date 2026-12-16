package bumpproof.analyzer;

import bumpproof.analyzer.model.ApiChange;
import bumpproof.analyzer.model.Use;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Joins each source use to the API change that can break it. */
public final class Linker {
    /** Change lookup indexes for one artifact (or the global single-artifact index). */
    private static final class Scope {
        final Map<String, ApiChange> classRemoved = new HashMap<>();
        final Map<String, ApiChange> classMoved = new HashMap<>();
        final Map<String, ApiChange> classNowFinal = new HashMap<>();
        final Map<String, ApiChange> interfaceRemoved = new HashMap<>();
        final Map<String, ApiChange> removedBySignature = new HashMap<>();
        final Map<String, List<ApiChange>> removedByMember = new HashMap<>();
        final Map<String, ApiChange> returnChanged = new HashMap<>();
        final Map<String, ApiChange> parameterChanged = new HashMap<>();
        final Map<String, ApiChange> fieldRemoved = new HashMap<>();

        Scope(List<ApiChange> changes) {
            for (ApiChange c : changes) {
                switch (c.kind) {
                    case "class_removed":
                        classRemoved.put(Canon.className(c.oldName), c);
                        break;
                    case "class_moved":
                        classMoved.put(Canon.className(c.oldName), c);
                        break;
                    case "class_now_final":
                        classNowFinal.put(Canon.className(c.oldName), c);
                        break;
                    case "interface_removed":
                        interfaceRemoved.put(Canon.className(c.oldName), c);
                        break;
                    case "method_removed":
                    case "constructor_removed":
                        String sig = Canon.signature(c.oldName);
                        removedBySignature.put(sig, c);
                        removedByMember.computeIfAbsent(Canon.memberKey(sig), k -> new ArrayList<>()).add(c);
                        break;
                    case "return_type_changed":
                        returnChanged.put(Canon.signature(c.oldName), c);
                        break;
                    case "parameter_type_changed":
                        parameterChanged.put(Canon.signature(c.oldName), c);
                        break;
                    case "field_removed":
                        fieldRemoved.put(canonicalMemberSymbol(c.oldName), c);
                        break;
                    default:
                        break;
                }
            }
        }
    }

    private static final Scope EMPTY = new Scope(Collections.emptyList());

    private final Scope single;
    private final Map<String, Scope> byArtifact;

    private final HierarchyProbe newApi;
    private final HierarchyProbe oldApi;

    /** Legacy single-artifact constructor: one unscoped index over all changes. */
    public Linker(List<ApiChange> changes, HierarchyProbe newApi, HierarchyProbe oldApi) {
        this.single = new Scope(changes);
        this.byArtifact = null;
        this.newApi = newApi;
        this.oldApi = oldApi;
    }

    /**
     * Multi-artifact constructor: each use is linked only against the changes of
     * the artifact it is tagged with. An untagged use matches no changed artifact.
     */
    public Linker(Map<String, List<ApiChange>> changesByArtifact,
                  HierarchyProbe newApi, HierarchyProbe oldApi) {
        this.single = null;
        this.byArtifact = new HashMap<>();
        if (changesByArtifact != null) {
            for (Map.Entry<String, List<ApiChange>> e : changesByArtifact.entrySet()) {
                byArtifact.put(e.getKey(), new Scope(e.getValue() == null
                        ? Collections.emptyList() : e.getValue()));
            }
        }
        this.newApi = newApi;
        this.oldApi = oldApi;
    }

    public void link(List<Use> uses) {
        for (Use u : uses) {
            Scope scope = scopeFor(u);
            if (scope == null) {
                unaffected(u, "use is not attributed to a changed artifact");
                continue;
            }
            switch (u.kind) {
                case "import":
                case "type_reference":
                case "extends":
                case "implements":
                case "annotation":
                    linkType(scope, u);
                    break;
                case "method_call":
                case "constructor_call":
                case "override":
                case "inherited_implementation":
                    linkMember(scope, u);
                    break;
                case "field_access":
                    linkField(scope, u);
                    break;
                default:
                    unaffected(u, "unrecognized use kind");
            }
        }
    }

    private Scope scopeFor(Use u) {
        if (byArtifact == null) {
            return single;
        }
        if (u.artifact == null) {
            return null;
        }
        Scope scope = byArtifact.get(u.artifact);
        return scope == null ? EMPTY : scope;
    }

    private void linkType(Scope scope, Use u) {
        if (u.status != null) {
            return;
        }
        ApiChange removed = scope.classRemoved.get(Canon.className(u.symbol));
        if (removed != null) {
            affected(u, removed, "type " + u.symbol + " no longer exists in the new jar");
            return;
        }
        ApiChange moved = scope.classMoved.get(Canon.className(u.symbol));
        if (moved != null) {
            ApiChange nowFinal = scope.classNowFinal.get(Canon.className(u.symbol));
            if (nowFinal != null && "extends".equals(u.kind)) {
                affected(u, nowFinal, "class is now final");
                return;
            }
            unaffected(u, movedReason(moved));
            return;
        }
        if ("implements".equals(u.kind)) {
            ApiChange iface = scope.interfaceRemoved.get(Canon.className(u.symbol));
            if (iface != null) {
                affected(u, iface, "interface " + u.symbol + " is no longer implemented by the new type");
                return;
            }
        }
        unaffected(u, "type still exists in the new jar");
    }

    private void linkMember(Scope scope, Use u) {
        if (u.status != null) {
            return;
        }
        String sig = Canon.signature(u.symbol);
        String name = nameOf(sig);
        List<String> params = paramsOf(sig);
        String probeType = u.receiverType != null ? u.receiverType : u.declaringType;

        ApiChange movedMember = scope.classMoved.get(Canon.className(u.declaringType));
        if (movedMember == null && u.receiverType != null) {
            movedMember = scope.classMoved.get(Canon.className(u.receiverType));
        }
        if (movedMember != null) {
            unaffected(u, movedReason(movedMember));
            return;
        }

        ApiChange classChange = scope.classRemoved.get(Canon.className(u.declaringType));
        if (classChange != null) {
            affected(u, classChange, "declaring type " + u.declaringType + " was removed");
            return;
        }
        // A call through a variable whose declared type disappeared cannot be compiled,
        // even when the member itself still exists on a surviving supertype.
        ApiChange receiverChange = u.receiverType == null ? null
                : scope.classRemoved.get(Canon.className(u.receiverType));
        if (receiverChange != null) {
            affected(u, receiverChange, "receiver type " + u.receiverType
                    + " was removed; this expression cannot be compiled");
            return;
        }
        if ("inherited_implementation".equals(u.kind)) {
            linkInheritedImplementation(scope, u, sig, name, params);
            return;
        }
        if ("override".equals(u.kind)) {
            ApiChange iface = scope.interfaceRemoved.get(Canon.className(u.declaringType));
            if (iface != null) {
                affected(u, iface, "overridden interface " + u.declaringType + " was removed");
                return;
            }
        }

        ApiChange removal = scope.removedBySignature.get(sig);
        // Constructors are not inherited: a new C() or super() call can only be
        // satisfied by a constructor declared on the class being constructed.
        if (removal == null && !"<init>".equals(name)) {
            removal = inheritedRemoval(scope, u, name, params);
        }
        if (removal != null) {
            if ("<init>".equals(name)) {
                affected(u, removal, "constructor " + sig + " no longer exists on "
                        + u.declaringType);
                return;
            }
            HierarchyProbe.Found found = newApi.find(probeType, name, params);
            if (found == null && !probeType.equals(u.declaringType)) {
                found = newApi.find(u.declaringType, name, params);
            }
            if (found == null) {
                affected(u, removal, "not reachable from " + probeType
                        + " in the new jar hierarchy");
                return;
            }
            boolean returnDiffers = u.returnType != null && found.returnType != null
                    && !Canon.type(u.returnType).equals(Canon.type(found.returnType));
            if (returnDiffers) {
                affected(u, removal, "removed from " + ownerOf(removal.oldName)
                        + " but still reachable on " + found.owner
                        + " with a changed return type "
                        + Canon.simpleName(u.returnType) + " -> "
                        + Canon.simpleName(found.returnType));
                return;
            }
            unaffected(u, "removed from " + ownerOf(removal.oldName)
                    + " but still reachable on " + found.owner + " in the new jar");
            return;
        }

        ApiChange ret = scope.returnChanged.get(sig);
        if (ret != null) {
            affected(u, ret, "return type changed (" + ret.description
                    + "); callers that use the result as the old type break");
            return;
        }
        ApiChange par = scope.parameterChanged.get(sig);
        if (par != null) {
            affected(u, par, "parameter types changed (" + par.description + ")");
            return;
        }
        unaffected(u, "no API change affects this use");
    }

    /**
     * A project class implements an interface method by inheriting the implementation
     * from a library type. If that inherited method disappears, the class no longer
     * satisfies the interface.
     */
    private void linkInheritedImplementation(Scope scope, Use u, String sig,
                                             String name, List<String> params) {
        ApiChange removal = scope.removedBySignature.get(sig);
        if (removal == null) {
            removal = inheritedRemoval(scope, u, name, params);
        }
        if (removal == null) {
            unaffected(u, "the inherited implementation " + sig + " is unchanged");
            return;
        }
        String member = name + "(" + String.join(",", params) + ")";
        HierarchyProbe.Found found = newApi.find(u.declaringType, name, params);
        if (found == null) {
            affected(u, removal, "class relies on inherited " + u.declaringType + "#"
                    + member + " to implement an interface method, but it was removed");
            return;
        }
        unaffected(u, "inherited " + u.declaringType + "#" + member
                + " is still provided by " + found.owner);
    }

    /** A removal declared on a supertype of the receiver, not on the resolved owner itself. */
    private ApiChange inheritedRemoval(Scope scope, Use u, String name, List<String> params) {
        List<ApiChange> candidates = scope.removedByMember.get(name + "(" + String.join(",", params) + ")");
        if (candidates == null) {
            return null;
        }
        String probeType = u.receiverType != null ? u.receiverType : u.declaringType;
        for (ApiChange c : candidates) {
            String owner = ownerOf(c.oldName);
            if (oldApi.isSubtypeOf(probeType, owner)
                    || oldApi.isSubtypeOf(u.declaringType, owner)) {
                return c;
            }
        }
        return null;
    }

    private void linkField(Scope scope, Use u) {
        if (u.status != null) {
            return;
        }
        ApiChange moved = scope.classMoved.get(Canon.className(u.declaringType));
        if (moved == null && u.receiverType != null) {
            moved = scope.classMoved.get(Canon.className(u.receiverType));
        }
        if (moved != null) {
            unaffected(u, movedReason(moved));
            return;
        }
        ApiChange receiverChange = u.receiverType == null ? null
                : scope.classRemoved.get(Canon.className(u.receiverType));
        if (receiverChange != null) {
            affected(u, receiverChange, "receiver type " + u.receiverType
                    + " was removed; this expression cannot be compiled");
            return;
        }
        ApiChange removed = scope.fieldRemoved.get(canonicalMemberSymbol(u.symbol));
        if (removed != null) {
            affected(u, removed, "field no longer exists in the new jar");
            return;
        }
        unaffected(u, "field still exists in the new jar");
    }

    private static void affected(Use u, ApiChange change, String reason) {
        u.status = "affected";
        u.changes.add(change.id);
        u.reason = reason;
    }

    private static void unaffected(Use u, String reason) {
        u.status = "unaffected";
        u.reason = reason;
    }

    private static String movedReason(ApiChange change) {
        return "moved from " + change.artifact + " to " + change.newName;
    }

    private static String ownerOf(String signature) {
        int hash = signature.indexOf('#');
        return Canon.className(hash < 0 ? signature : signature.substring(0, hash));
    }

    private static String canonicalMemberSymbol(String symbol) {
        int hash = symbol.indexOf('#');
        if (hash < 0) {
            return Canon.className(symbol);
        }
        return Canon.className(symbol.substring(0, hash)) + symbol.substring(hash);
    }

    private static String nameOf(String signature) {
        int hash = signature.indexOf('#');
        int open = signature.indexOf('(', hash + 1);
        if (hash < 0 || open < 0) {
            return signature;
        }
        return signature.substring(hash + 1, open);
    }

    private static List<String> paramsOf(String signature) {
        int open = signature.indexOf('(');
        List<String> out = new ArrayList<>();
        if (open < 0 || !signature.endsWith(")")) {
            return out;
        }
        String inner = signature.substring(open + 1, signature.length() - 1);
        if (inner.trim().isEmpty()) {
            return out;
        }
        for (String p : inner.split(",")) {
            out.add(p);
        }
        return out;
    }
}
