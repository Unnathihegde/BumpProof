package bumpproof.analyzer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/** work/&lt;sha&gt;/extraction.json, written by scripts/analyze.py. */
@JsonIgnoreProperties(ignoreUnknown = true)
public final class Manifest {
    public int schemaVersion;

    @JsonProperty("case")
    public CaseInfo caseInfo;

    public String projectRootContainer;
    public List<String> libraryPackages = new ArrayList<>();
    public Source source = new Source();
    public Jars jars = new Jars();
    public Classpath classpath = new Classpath();
    public Images images = new Images();
    public String breakingLog;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class CaseInfo {
        public String sha;
        public String project;
        public String library;
        public String oldVersion;
        public String newVersion;
        public String javaVersion;
        public String expectedCategory;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Source {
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

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Jars {
        @JsonProperty("old")
        public Jar oldJar;
        @JsonProperty("new")
        public Jar newJar;
        /** Optional additive list of changed artifacts; present only for multi-artifact bumps. */
        public List<Artifact> artifacts;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Artifact {
        public String artifact;
        public String coordinate;
        @JsonProperty("old")
        public Jar oldJar;
        @JsonProperty("new")
        public Jar newJar;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Jar {
        public String path;
        public String sha256;
        public String version;
        public long bytes;
        public int classMajor;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Classpath {
        public String method;
        public String log;
        public String libraryJar;
        public int exitCode;
        public List<String> jars = new ArrayList<>();
        public List<String> containerJars = new ArrayList<>();
        public List<String> missing = new ArrayList<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Images {
        public Image pre;
        public Image breaking;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Image {
        public String ref;
        public String digest;
        public String id;
        public String container;
    }
}
