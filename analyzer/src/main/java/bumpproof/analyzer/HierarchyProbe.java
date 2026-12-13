package bumpproof.analyzer;

import java.util.List;

/** Minimal view of a jar needed by the linker. */
public interface HierarchyProbe {

    final class Found {
        public final String owner;
        public final String returnType;

        public Found(String owner, String returnType) {
            this.owner = owner;
            this.returnType = returnType;
        }
    }

    /** The member as reachable from {@code typeFqn}, including inherited declarations. */
    Found find(String typeFqn, String name, List<String> paramTypes);

    /** True when {@code typeFqn} is, or inherits from, {@code ancestorFqn}. */
    boolean isSubtypeOf(String typeFqn, String ancestorFqn);
}
