package bumpproof.analyzer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Class-file major versions read directly from the new library jar's class
 * entries. Multi-release entries are selected for the target Java feature, so
 * a Java 17 variant does not taint a base Java 8 class when the project targets
 * Java 11.
 */
public final class ClassFileVersions {
    private static final String CLASS_SUFFIX = ".class";
    private static final String VERSIONS_PREFIX = "META-INF/versions/";

    public static final class Lookup {
        public final boolean found;
        /** Class-file major, or null when the entry exists but has no valid header. */
        public final Integer major;

        private Lookup(boolean found, Integer major) {
            this.found = found;
            this.major = major;
        }

        static Lookup missing() {
            return new Lookup(false, null);
        }

        static Lookup unknown() {
            return new Lookup(true, null);
        }

        static Lookup of(int major) {
            return new Lookup(true, major);
        }
    }

    private final Map<String, TreeMap<Integer, Integer>> entries;
    private final int targetMajor;

    private ClassFileVersions(Map<String, TreeMap<Integer, Integer>> entries, int targetMajor) {
        this.entries = entries;
        this.targetMajor = targetMajor;
    }

    public static ClassFileVersions read(Path jar, int targetMajor) throws IOException {
        Map<String, TreeMap<Integer, Integer>> entries = new HashMap<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> it = zip.entries();
            while (it.hasMoreElements()) {
                ZipEntry entry = it.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                int release = 0;
                String classPath = name;
                if (name.startsWith(VERSIONS_PREFIX)) {
                    int slash = name.indexOf('/', VERSIONS_PREFIX.length());
                    if (slash < 0) {
                        continue;
                    }
                    String releaseText = name.substring(VERSIONS_PREFIX.length(), slash);
                    try {
                        release = Integer.parseInt(releaseText);
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    classPath = name.substring(slash + 1);
                }
                if (!classPath.endsWith(CLASS_SUFFIX)) {
                    continue;
                }
                if (classPath.equals("module-info.class")
                        || classPath.endsWith("/module-info.class")) {
                    continue;
                }
                String internalName = classPath.substring(0, classPath.length() - CLASS_SUFFIX.length());
                Integer major = readMajor(zip, entry);
                entries.computeIfAbsent(internalName, k -> new TreeMap<>()).put(release, major);
            }
        }
        return new ClassFileVersions(entries, targetMajor);
    }

    private static Integer readMajor(ZipFile zip, ZipEntry entry) {
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] header = in.readNBytes(8);
            if (header.length < 8
                    || (header[0] & 0xFF) != 0xCA
                    || (header[1] & 0xFF) != 0xFE
                    || (header[2] & 0xFF) != 0xBA
                    || (header[3] & 0xFF) != 0xBE) {
                return null;
            }
            return ((header[6] & 0xFF) << 8) | (header[7] & 0xFF);
        } catch (IOException e) {
            return null;
        }
    }

    public Lookup lookup(String className) {
        if (className == null) {
            return Lookup.missing();
        }
        String clean = className.trim();
        if (clean.isEmpty() || clean.contains("*")) {
            return Lookup.missing();
        }
        for (String internalName : candidates(clean)) {
            TreeMap<Integer, Integer> variants = entries.get(internalName);
            if (variants == null) {
                continue;
            }
            Integer release = variants.floorKey(targetFeature());
            if (release == null) {
                return Lookup.missing();
            }
            Integer major = variants.get(release);
            return major == null ? Lookup.unknown() : Lookup.of(major);
        }
        return Lookup.missing();
    }

    private int targetFeature() {
        return targetMajor > 44 ? targetMajor - 44 : 0;
    }

    /** Direct binary name first, then source-style nested names with '$'. */
    private static List<String> candidates(String className) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String[] parts = className.split("\\.", -1);
        for (int split = parts.length; split >= 1; split--) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < split; i++) {
                if (i > 0) {
                    sb.append('/');
                }
                sb.append(parts[i]);
            }
            if (split < parts.length) {
                sb.append('/');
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

    /** Convert metadata like "11", "17", "8" or "1.8" to a class-file major (0 if unknown). */
    public static int targetMajor(String javaVersion) {
        if (javaVersion == null || javaVersion.trim().isEmpty()) {
            return 0;
        }
        String s = javaVersion.trim();
        if (s.startsWith("1.")) {
            s = s.substring(2);
        }
        int start = 0;
        while (start < s.length() && !Character.isDigit(s.charAt(start))) {
            start++;
        }
        int end = start;
        while (end < s.length() && Character.isDigit(s.charAt(end))) {
            end++;
        }
        if (start == end) {
            return 0;
        }
        try {
            int feature = Integer.parseInt(s.substring(start, end));
            return feature >= 1 ? feature + 44 : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
