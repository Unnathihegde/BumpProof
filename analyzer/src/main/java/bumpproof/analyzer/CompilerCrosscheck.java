package bumpproof.analyzer;

import bumpproof.analyzer.model.AnalysisReport;
import bumpproof.analyzer.model.CompilerError;
import bumpproof.analyzer.model.Unresolved;
import bumpproof.analyzer.model.Use;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compares the scan's affected uses with the real -breaking compiler errors. */
public final class CompilerCrosscheck {
    private static final Pattern ERROR = Pattern.compile(
            "^\\[ERROR\\]\\s+(?<file>\\S+\\.java):\\[(?<line>\\d+)(?:,(?<col>\\d+))?\\]\\s*(?<msg>.*)$");

    private CompilerCrosscheck() {
    }

    public static AnalysisReport.CompilerCrosscheck run(Path log, String containerRoot,
                                                        List<Use> uses, List<Unresolved> unresolved)
            throws IOException {
        AnalysisReport.CompilerCrosscheck out = new AnalysisReport.CompilerCrosscheck();
        out.sourceLog = log.toString();
        if (log == null || !Files.isRegularFile(log)) {
            return out;
        }
        List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
        Set<String> seen = new LinkedHashSet<>();
        for (String line : lines) {
            Matcher m = ERROR.matcher(line);
            if (!m.matches()) {
                continue;
            }
            String file = relativize(m.group("file"), containerRoot);
            int lineNo = Integer.parseInt(m.group("line"));
            int col = m.group("col") == null ? 0 : Integer.parseInt(m.group("col"));
            String msg = m.group("msg").trim();
            String key = file + "|" + lineNo + "|" + col + "|" + msg;
            if (!seen.add(key)) {
                continue;
            }

            CompilerError ce = new CompilerError();
            ce.file = file;
            ce.line = lineNo;
            ce.column = col;
            ce.message = msg;

            List<Use> affected = new ArrayList<>();
            List<Use> all = new ArrayList<>();
            for (Use u : uses) {
                if (u.file.equals(file) && u.line == lineNo) {
                    all.add(u);
                    if ("affected".equals(u.status)) {
                        affected.add(u);
                    }
                }
            }
            if (!affected.isEmpty()) {
                ce.covered = true;
                for (Use u : affected) {
                    ce.useIds.add(u.id);
                }
            } else {
                ce.covered = false;
                ce.reason = missReason(file, lineNo, all, unresolved);
            }
            out.errors.add(ce);
        }

        out.uniqueErrors = out.errors.size();
        for (CompilerError ce : out.errors) {
            if (ce.covered) {
                out.covered++;
            }
        }
        out.missed = out.uniqueErrors - out.covered;
        return out;
    }

    private static String missReason(String file, int line, List<Use> usesAtLine,
                                     List<Unresolved> unresolved) {
        List<String> unresolvedHere = new ArrayList<>();
        for (Unresolved u : unresolved) {
            if (u.file.equals(file) && u.line == line) {
                unresolvedHere.add(u.id + " (" + u.kind + ": " + u.reason + ")");
            }
        }
        if (!unresolvedHere.isEmpty()) {
            return "only unresolved node(s) at this line: " + String.join(", ", unresolvedHere);
        }
        if (!usesAtLine.isEmpty()) {
            List<String> ids = new ArrayList<>();
            for (Use u : usesAtLine) {
                ids.add(u.id + " " + u.kind + " " + u.symbol + " (" + u.status + ")");
            }
            return "uses exist at this line but none is marked affected: " + String.join("; ", ids);
        }
        return "no library-resolved use was found at this line";
    }

    private static String relativize(String path, String containerRoot) {
        String p = path.replace('\\', '/');
        if (containerRoot != null && !containerRoot.isEmpty()) {
            String root = containerRoot.endsWith("/") ? containerRoot : containerRoot + "/";
            int i = p.indexOf(root);
            if (i >= 0) {
                return p.substring(i + root.length());
            }
        }
        int src = p.indexOf("/src/");
        if (src >= 0) {
            return p.substring(src + 1);
        }
        return p;
    }
}
