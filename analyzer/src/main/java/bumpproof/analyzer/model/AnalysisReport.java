package bumpproof.analyzer.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The whole reports/&lt;sha&gt;-analysis.json document. */
public final class AnalysisReport {
    public String schemaVersion = "1.0.0";
    public String generatedAt;

    @JsonProperty("case")
    public CaseInfo caseInfo;

    public Inputs inputs = new Inputs();
    public List<ApiChange> apiChanges = new ArrayList<>();
    public List<Use> uses = new ArrayList<>();
    public List<Unresolved> unresolved = new ArrayList<>();
    public CompilerCrosscheck compilerCrosscheck;
    public Summary summary = new Summary();
    public List<String> warnings = new ArrayList<>();

    public static final class CaseInfo {
        public String sha;
        public String project;
        public String library;
        public String oldVersion;
        public String newVersion;
        public String javaVersion;
        public String expectedCategory;
    }

    public static final class Inputs {
        public Images images = new Images();
        public SourceInfo source = new SourceInfo();
        public Jars jars = new Jars();
        /** Multi-artifact provenance only; omitted for single-artifact reports. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public List<ArtifactInfo> artifacts;
        public Tools tools = new Tools();
        public ClasspathInfo classpath = new ClasspathInfo();
        public List<JarRef> typeSolverJars = new ArrayList<>();
    }

    public static final class ArtifactInfo {
        public String artifact;
        public String coordinate;
        @JsonProperty("old")
        public JarInfo oldJar;
        @JsonProperty("new")
        public JarInfo newJar;
    }

    public static final class Images {
        public ImageInfo pre;
        public ImageInfo breaking;
    }

    public static final class ImageInfo {
        public String ref;
        public String digest;
        public String id;
        public String container;
    }

    public static final class SourceInfo {
        public String root;
        public String mainDir;
        public String testDir;
        public List<String> mainDirs = new ArrayList<>();
        public List<String> testDirs = new ArrayList<>();
        public int mainFiles;
        public int testFiles;
        public List<String> pruned = new ArrayList<>();
        public String prePomSha256;
        public String breakingPomSha256;
        public boolean pomChanged;
    }

    public static final class Jars {
        @JsonProperty("old")
        public JarInfo oldJar;
        @JsonProperty("new")
        public JarInfo newJar;
    }

    public static final class JarInfo {
        public String path;
        public String sha256;
        public String version;
        public long bytes;
        public int classMajor;
    }

    public static final class Tools {
        public String analyzerVersion = "0.1.0";
        public String javaVersion;
        public String japicmp = "0.23.1";
        public String javaparser = "3.26.4";
        public String japicmpMode = "library";
    }

    public static final class ClasspathInfo {
        public String method;
        public String log;
        public String libraryJar;
        public int exitCode;
        public List<String> jars = new ArrayList<>();
        public List<String> containerJars = new ArrayList<>();
        public List<String> missing = new ArrayList<>();
    }

    public static final class JarRef {
        public String path;
        public String sha256;

        public JarRef() {
        }

        public JarRef(String path, String sha256) {
            this.path = path;
            this.sha256 = sha256;
        }
    }

    public static final class CompilerCrosscheck {
        public String sourceLog;
        public int uniqueErrors;
        public int covered;
        public int missed;
        public List<CompilerError> errors = new ArrayList<>();
    }

    public static final class Summary {
        public int usesTotal;
        public int affected;
        public int unaffected;
        public int unresolvedUses;
        public int unresolvedSymbolsTotal;
        public Map<String, Integer> byKind = new LinkedHashMap<>();
        public Map<String, Integer> byStatus = new LinkedHashMap<>();
        public Map<String, Integer> byFile = new LinkedHashMap<>();
    }
}
