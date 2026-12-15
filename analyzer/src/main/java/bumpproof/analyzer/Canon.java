package bumpproof.analyzer;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Signature normalization shared by the jar diff, the source scan and the linker. */
public final class Canon {
    private static final Pattern GENERICS = Pattern.compile("<[^<>]*>");

    private Canon() {
    }

    /** Erase generics, varargs, whitespace and array sugar; keep the simple name. */
    public static String type(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim();
        t = t.replace("...", "[]");
        String prev;
        do {
            prev = t;
            t = GENERICS.matcher(t).replaceAll("");
        } while (!prev.equals(t));
        t = t.replaceAll("\\s+", "");
        t = t.replaceFirst("^\\?extends", "").replaceFirst("^\\?super", "").replaceFirst("^\\?", "");
        t = t.replace('$', '.');
        int lastDot = t.lastIndexOf('.');
        if (lastDot >= 0) {
            t = t.substring(lastDot + 1);
        }
        return t;
    }

    /** {@code Owner#name(a,b)} with each parameter type canonicalized. */
    public static String signature(String owner, String name, List<String> paramTypes) {
        List<String> parts = new ArrayList<>();
        for (String p : paramTypes) {
            parts.add(type(p));
        }
        return owner + "#" + name + "(" + String.join(",", parts) + ")";
    }

    /**
     * Canonical dotted class name: the binary nested-class separator {@code $}
     * is written as the source separator {@code .}.
     */
    public static String className(String name) {
        return name == null ? "" : name.replace('$', '.');
    }

    /** Canonicalizes the owner and parameter part of an already-built signature. */
    public static String signature(String signature) {
        int hash = signature.indexOf('#');
        int open = signature.indexOf('(', hash + 1);
        if (hash < 0 || open < 0 || !signature.endsWith(")")) {
            return signature;
        }
        String owner = Canon.className(signature.substring(0, hash));
        String name = signature.substring(hash + 1, open);
        String inner = signature.substring(open + 1, signature.length() - 1);
        List<String> params = new ArrayList<>();
        if (!inner.trim().isEmpty()) {
            for (String p : inner.split(",")) {
                params.add(p);
            }
        }
        return signature(owner, name, params);
    }

    /** {@code Owner#name(a,b)} -> {@code name(a,b)}; used for cross-class fallback. */
    public static String memberKey(String signature) {
        int hash = signature.indexOf('#');
        return hash < 0 ? signature : signature.substring(hash + 1);
    }

    public static String simpleName(String typeName) {
        if (typeName == null) {
            return "";
        }
        String t = typeName.replace('$', '.');
        int dot = t.lastIndexOf('.');
        return dot < 0 ? t : t.substring(dot + 1);
    }
}
