package bumpproof.analyzer.model;

/**
 * One normalized change between the old and the new jar.
 *
 * <p>Per-kind meaning of oldName/newName is documented in docs/analysis-schema.md:
 * class/interface changes carry fully-qualified type names, method changes carry
 * {@code Owner#name(paramTypes)} signatures, return-type changes carry the
 * signature plus the new return type.
 */
public final class ApiChange {
    public String id;
    public String kind;
    public String oldName;
    public String newName;
    public String description;
    public boolean binaryCompatible;
    public boolean sourceCompatible;

    public ApiChange() {
    }

    public ApiChange(String id, String kind, String oldName, String newName,
                     String description, boolean binaryCompatible, boolean sourceCompatible) {
        this.id = id;
        this.kind = kind;
        this.oldName = oldName;
        this.newName = newName;
        this.description = description;
        this.binaryCompatible = binaryCompatible;
        this.sourceCompatible = sourceCompatible;
    }
}
