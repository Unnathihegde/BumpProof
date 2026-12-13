package bumpproof.analyzer.model;

/** A source node the symbol solver could not resolve. Never dropped silently. */
public final class Unresolved {
    public String id;
    public String file;
    public int line;
    public int column;
    public String kind;
    public String code;
    public String reason;
    public boolean inLibraryScope;

    public Unresolved() {
    }
}
