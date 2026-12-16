package bumpproof.analyzer.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;

/** One place in the -pre source that touches the old library. */
public final class Use {
    public String id;
    /** Changed artifact that owns the declaring class; omitted for single-artifact reports. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String artifact;
    public String file;
    public int line;
    public int column;
    /** import | type_reference | extends | implements | annotation | method_call |
     *  constructor_call | field_access | override | inherited_implementation */
    public String kind;
    public String code;
    /** Canonical symbol: FQN for types, Owner#name(params) for members. */
    public String symbol;
    public String declaringType;
    /** Static type of the receiver expression, when one could be resolved. */
    public String receiverType;
    /** Declared return type of the resolved member (old jar), if any. */
    public String returnType;
    /** affected | unaffected | unresolved */
    public String status;
    public List<String> changes = new ArrayList<>();
    public String reason;
    /** New-jar class-file major for the used class ("unknown" if unreadable), or null. */
    public String classFileVersion;

    public Use() {
    }
}
