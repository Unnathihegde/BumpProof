package bumpproof.analyzer;

import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.types.ResolvedReferenceType;

import java.util.List;

/** Answers "does this member exist in that jar's type hierarchy?" via JavaParser. */
public final class JavaParserHierarchyProbe implements HierarchyProbe {
    private final TypeSolver solver;

    public JavaParserHierarchyProbe(TypeSolver solver) {
        this.solver = solver;
    }

    @Override
    public Found find(String typeFqn, String name, List<String> paramTypes) {
        if (typeFqn == null) {
            return null;
        }
        try {
            ResolvedReferenceTypeDeclaration decl = solver.solveType(typeFqn);
            for (MethodUsage usage : decl.getAllMethods()) {
                ResolvedMethodDeclaration m = usage.getDeclaration();
                if (!m.getName().equals(name)) {
                    continue;
                }
                if (!params(m).equals(paramTypes)) {
                    continue;
                }
                return new Found(m.declaringType().getQualifiedName(), m.getReturnType().describe());
            }
        } catch (Throwable ignored) {
            // Type absent from this jar, or the solver cannot load it: caller treats as "not found".
        }
        return null;
    }

    @Override
    public boolean isSubtypeOf(String typeFqn, String ancestorFqn) {
        if (typeFqn == null || ancestorFqn == null) {
            return false;
        }
        if (typeFqn.equals(ancestorFqn)) {
            return true;
        }
        try {
            ResolvedReferenceTypeDeclaration decl = solver.solveType(typeFqn);
            for (ResolvedReferenceType ancestor : decl.getAncestors()) {
                if (ancestor.getQualifiedName().equals(ancestorFqn)) {
                    return true;
                }
            }
            for (ResolvedReferenceType ancestor : decl.getAncestors()) {
                if (isSubtypeOf(ancestor.getQualifiedName(), ancestorFqn)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // Unknown type: not a subtype as far as this probe can tell.
        }
        return false;
    }

    private static List<String> params(ResolvedMethodDeclaration m) {
        List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < m.getNumberOfParams(); i++) {
            out.add(Canon.type(m.getParam(i).getType().describe()));
        }
        return out;
    }
}
