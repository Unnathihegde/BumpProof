package bumpproof.analyzer.model;

import java.util.ArrayList;
import java.util.List;

/** One unique compiler error from the -breaking log, with scan coverage. */
public final class CompilerError {
    public String file;
    public int line;
    public int column;
    public String message;
    public boolean covered;
    public List<String> useIds = new ArrayList<>();
    /** null when covered; otherwise why no affected use was found at this line. */
    public String reason;

    public CompilerError() {
    }
}
