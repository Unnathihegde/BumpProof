package bumpproof.analyzer;

import bumpproof.analyzer.model.Unresolved;
import bumpproof.analyzer.model.Use;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedFieldDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedValueDeclaration;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** JavaParser + symbol solver pass over the -pre main and test sources. */
public final class SourceScan {
    public static final class Result {
        public final List<Use> uses = new ArrayList<>();
        public final List<Unresolved> unresolved = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
    }

    private final TypeSolver solver;
    private final Path projectRoot;
    private final List<String> libraryPrefixes;
    private final JavaParser parser;
    private final Set<String> useKeys = new LinkedHashSet<>();
    private final Set<String> unresolvedKeys = new LinkedHashSet<>();
    private final Result result = new Result();

    public SourceScan(TypeSolver solver, Path projectRoot,
                      Collection<String> libraryPrefixes) {
        this.solver = solver;
        this.projectRoot = projectRoot;
        this.libraryPrefixes = new ArrayList<>(libraryPrefixes);
        ParserConfiguration config = new ParserConfiguration()
                .setSymbolResolver(new JavaSymbolSolver(solver));
        this.parser = new JavaParser(config);
    }

    public Result scan(List<Path> files) {
        for (Path file : files) {
            scanFile(file);
        }
        return result;
    }

    private void scanFile(Path file) {
        String rel = relativize(file);
        String source;
        try {
            source = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            result.warnings.add("could not read " + rel + ": " + e);
            return;
        }
        String[] lines = source.split("\n", -1);
        boolean importsLibrary = importsLibrary(source);

        ParseResult<CompilationUnit> parsed;
        try {
            parsed = parser.parse(file);
        } catch (IOException e) {
            result.warnings.add("parse failed for " + rel + ": " + e);
            return;
        }
        if (!parsed.getResult().isPresent()) {
            result.warnings.add("parse failed for " + rel + ": " + parsed.getProblems());
            return;
        }
        CompilationUnit cu = parsed.getResult().get();

        for (ImportDeclaration imp : cu.findAll(ImportDeclaration.class)) {
            String name = imp.getNameAsString();
            if (imp.isStatic() && !imp.isAsterisk()) {
                addStaticImportUse(rel, imp, name, lines);
            } else if (inLibrary(name)) {
                addUse(rel, imp, "import", name, name, null, null, lineText(lines, imp));
            }
        }

        for (ClassOrInterfaceType t : cu.findAll(ClassOrInterfaceType.class)) {
            if (insideImport(t)) {
                continue;
            }
            try {
                ResolvedType rt = t.resolve();
                if (!rt.isReferenceType()) {
                    continue;
                }
                String fqn = rt.asReferenceType().getQualifiedName();
                if (!inLibrary(fqn)) {
                    continue;
                }
                addUse(rel, t, typeKind(t), fqn, fqn, null, null, lineText(lines, t));
            } catch (Throwable e) {
                addUnresolved(rel, t, "type", lineText(lines, t), e, importsLibrary);
            }
        }

        for (MethodCallExpr call : cu.findAll(MethodCallExpr.class)) {
            Node anchor = call.getName().getBegin().isPresent() ? call.getName() : call;
            try {
                ResolvedMethodDeclaration m = call.resolve();
                String owner = m.declaringType().getQualifiedName();
                if (!inLibrary(owner)) {
                    continue;
                }
                String symbol = Canon.signature(owner, m.getName(), paramTypes(m));
                String receiver = receiverType(call.getScope().orElse(null));
                addUse(rel, anchor, "method_call", symbol, owner, receiver,
                        m.getReturnType().describe(), lineText(lines, anchor));
            } catch (Throwable e) {
                if (!isLombokSyntheticCall(cu, call)) {
                    addUnresolved(rel, anchor, "method_call", lineText(lines, anchor), e, importsLibrary);
                }
            }
        }

        for (ObjectCreationExpr creation : cu.findAll(ObjectCreationExpr.class)) {
            try {
                ResolvedConstructorDeclaration ctor = creation.resolve();
                String owner = ctor.declaringType().getQualifiedName();
                if (!inLibrary(owner)) {
                    continue;
                }
                String symbol = Canon.signature(owner, "<init>", paramTypes(ctor));
                addUse(rel, creation, "constructor_call", symbol, owner, null, null,
                        lineText(lines, creation));
            } catch (Throwable e) {
                addUnresolved(rel, creation, "constructor_call", lineText(lines, creation), e, importsLibrary);
            }
        }

        addSuperConstructorUses(rel, cu, lines, importsLibrary);

        for (FieldAccessExpr access : cu.findAll(FieldAccessExpr.class)) {
            Node anchor = access.getName().getBegin().isPresent() ? access.getName() : access;
            try {
                ResolvedValueDeclaration v = access.resolve();
                if (!v.isField()) {
                    continue;
                }
                ResolvedFieldDeclaration f = v.asField();
                String owner = f.declaringType().getQualifiedName();
                if (!inLibrary(owner)) {
                    continue;
                }
                addUse(rel, anchor, "field_access", owner + "#" + f.getName(), owner,
                        receiverType(access.getScope()), f.getType().describe(), lineText(lines, anchor));
            } catch (Throwable e) {
                addUnresolved(rel, anchor, "field_access", lineText(lines, anchor), e, importsLibrary);
            }
        }

        for (NameExpr nameExpr : cu.findAll(NameExpr.class)) {
            if (nameExpr.getParentNode().map(p -> p instanceof FieldAccessExpr).orElse(false)) {
                continue;
            }
            try {
                ResolvedValueDeclaration v = nameExpr.resolve();
                if (!v.isField()) {
                    continue;
                }
                ResolvedFieldDeclaration f = v.asField();
                String owner = f.declaringType().getQualifiedName();
                if (!inLibrary(owner)) {
                    continue;
                }
                addUse(rel, nameExpr, "field_access", owner + "#" + f.getName(), owner,
                        null, f.getType().describe(), lineText(lines, nameExpr));
            } catch (Throwable ignored) {
                // Local variables/parameters or unrelated names; do not inflate unresolved.
            }
        }

        for (AnnotationExpr a : cu.findAll(AnnotationExpr.class)) {
            try {
                String fqn = a.resolve().getQualifiedName();
                if (inLibrary(fqn)) {
                    addUse(rel, a, "annotation", fqn, fqn, null, null, lineText(lines, a));
                }
            } catch (Throwable e) {
                addUnresolved(rel, a, "annotation", lineText(lines, a), e, importsLibrary);
            }
        }

        addOverrideUses(rel, cu, lines, importsLibrary);
        addInheritedImplementations(rel, cu, lines);
    }

    private boolean isLombokSyntheticCall(CompilationUnit cu, MethodCallExpr call) {
        String scopeText = call.getScope().map(Object::toString).orElse("");
        if (("log".equals(scopeText) || "this.log".equals(scopeText))
                && !libraryPrefixes.contains("org.slf4j")) {
            boolean hasLogger = call.findAncestor(ClassOrInterfaceDeclaration.class)
                    .map(c -> hasAnyAnnotation(c, Set.of("Slf4j", "Log", "Log4j", "Log4j2", "CommonsLog", "XSlf4j")))
                    .orElse(false);
            if (hasLogger) {
                return true;
            }
        }
        String name = call.getNameAsString();
        if ((name.startsWith("get") || name.startsWith("is") || name.startsWith("set"))
                && name.length() > 2) {
            return cu.findAll(ClassOrInterfaceDeclaration.class).stream()
                    .anyMatch(c -> hasAnyAnnotation(c, Set.of("Getter", "Setter", "Data")));
        }
        return false;
    }

    private static boolean hasAnyAnnotation(ClassOrInterfaceDeclaration decl, Set<String> names) {
        return decl.getAnnotations().stream().anyMatch(a -> {
            String n = a.getNameAsString();
            int dot = n.lastIndexOf('.');
            String simple = dot >= 0 ? n.substring(dot + 1) : n;
            return names.contains(simple);
        });
    }

    private void addStaticImportUse(String rel, ImportDeclaration imp, String name, String[] lines) {
        int lastDot = name.lastIndexOf('.');
        if (lastDot <= 0) {
            return;
        }
        String owner = name.substring(0, lastDot);
        String member = name.substring(lastDot + 1);
        if (!inLibrary(owner)) {
            return;
        }
        String code = lineText(lines, imp);
        ResolvedReferenceTypeDeclaration decl = solveLibraryType(owner);
        if (decl == null) {
            addUse(rel, imp, "import", owner, owner, null, null, code);
            return;
        }
        boolean matched = false;
        for (ResolvedFieldDeclaration f : decl.getAllFields()) {
            if (member.equals(f.getName())) {
                addUse(rel, imp, "field_access", owner + "#" + member, owner, null,
                        f.getType().describe(), code);
                matched = true;
                break;
            }
        }
        if (!matched) {
            List<ResolvedMethodDeclaration> methods = new ArrayList<>();
            for (MethodUsage mu : decl.getAllMethods()) {
                if (member.equals(mu.getName())) {
                    methods.add(mu.getDeclaration());
                }
            }
            if (methods.size() == 1) {
                ResolvedMethodDeclaration m = methods.get(0);
                addUse(rel, imp, "method_call", Canon.signature(owner, member, paramTypes(m)),
                        owner, null, m.getReturnType().describe(), code);
                matched = true;
            }
        }
        if (!matched) {
            addUse(rel, imp, "import", owner, owner, null, null, code);
        }
    }

    private ResolvedReferenceTypeDeclaration solveLibraryType(String fqn) {
        var ref = solver.tryToSolveType(fqn);
        if (ref.isSolved()) {
            return ref.getCorrespondingDeclaration();
        }
        // Fallback for nested classes written as Outer.Inner instead of Outer$Inner.
        String[] parts = fqn.split("\\.");
        for (int i = parts.length - 1; i >= 1; i--) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < parts.length; j++) {
                if (j > 0) {
                    sb.append(j >= i ? '$' : '.');
                }
                sb.append(parts[j]);
            }
            ref = solver.tryToSolveType(sb.toString());
            if (ref.isSolved()) {
                return ref.getCorrespondingDeclaration();
            }
        }
        return null;
    }

    /**
     * An explicit or implicit {@code super(...)} call is a constructor call on the
     * direct parent, not on the caller's class. Constructors are not inherited.
     */
    private void addSuperConstructorUses(String rel, CompilationUnit cu, String[] lines,
                                         boolean importsLibrary) {
        for (ExplicitConstructorInvocationStmt inv
                : cu.findAll(ExplicitConstructorInvocationStmt.class)) {
            if (inv.isThis()) {
                continue;
            }
            try {
                ResolvedConstructorDeclaration ctor = inv.resolve();
                String owner = ctor.declaringType().getQualifiedName();
                if (!inLibrary(owner)) {
                    continue;
                }
                String symbol = Canon.signature(owner, "<init>", paramTypes(ctor));
                addUse(rel, inv, "constructor_call", symbol, owner, null, null,
                        lineText(lines, inv));
            } catch (Throwable e) {
                addUnresolved(rel, inv, "constructor_call", lineText(lines, inv), e,
                        importsLibrary);
            }
        }

        for (ClassOrInterfaceDeclaration decl : cu.findAll(ClassOrInterfaceDeclaration.class)) {
            if (decl.isInterface() || decl.getExtendedTypes().isEmpty()) {
                continue;
            }
            ClassOrInterfaceType parentType = decl.getExtendedTypes().get(0);
            String parent;
            try {
                ResolvedType rt = parentType.resolve();
                if (!rt.isReferenceType()) {
                    continue;
                }
                parent = rt.asReferenceType().getQualifiedName();
                if (!inLibrary(parent)) {
                    continue;
                }
            } catch (Throwable e) {
                addUnresolved(rel, parentType, "constructor_call",
                        lineText(lines, parentType), e, importsLibrary);
                continue;
            }
            for (ConstructorDeclaration ctor : decl.getConstructors()) {
                if (startsWithConstructorInvocation(ctor)) {
                    continue;
                }
                addImplicitSuperUse(rel, ctor, parent, lines, importsLibrary);
            }
            // No declared constructor means the compiler inserts a default one,
            // whose first action is an implicit super().
            if (decl.getConstructors().isEmpty()) {
                addImplicitSuperUse(rel, decl, parent, lines, importsLibrary);
            }
        }
    }

    /**
     * Resolve the constructor that an implicit super() selects. A zero-argument
     * constructor wins; otherwise a single variadic parameter is applicable to
     * zero arguments. Constructors live under their erased/array signature.
     * More than one applicable variadic constructor is ambiguous: do not pick
     * the first one, record the call as unresolved instead.
     */
    private void addImplicitSuperUse(String rel, Node anchor, String parent, String[] lines,
                                     boolean importsLibrary) {
        String code = lineText(lines, anchor);
        try {
            ResolvedReferenceTypeDeclaration decl = solver.solveType(parent);
            ResolvedConstructorDeclaration ctor = implicitSuperConstructor(decl);
            if (ctor == null) {
                throw new IllegalStateException(
                        "no zero-argument or variadic constructor on " + parent);
            }
            String symbol = Canon.signature(parent, "<init>", paramTypes(ctor));
            addUse(rel, anchor, "constructor_call", symbol, parent, null, null, code);
        } catch (Throwable e) {
            addUnresolved(rel, anchor, "constructor_call", code, e, importsLibrary);
        }
    }

    private static ResolvedConstructorDeclaration implicitSuperConstructor(
            ResolvedReferenceTypeDeclaration decl) {
        for (ResolvedConstructorDeclaration ctor : decl.getConstructors()) {
            if (ctor.getNumberOfParams() == 0) {
                return ctor;
            }
        }
        List<ResolvedConstructorDeclaration> varargs = new ArrayList<>();
        for (ResolvedConstructorDeclaration ctor : decl.getConstructors()) {
            if (ctor.getNumberOfParams() == 1 && ctor.getParam(0).isVariadic()) {
                varargs.add(ctor);
            }
        }
        if (varargs.size() == 1) {
            return varargs.get(0);
        }
        if (varargs.size() > 1) {
            List<String> signatures = new ArrayList<>();
            for (ResolvedConstructorDeclaration ctor : varargs) {
                signatures.add(Canon.type(ctor.getParam(0).getType().describe()));
            }
            throw new IllegalStateException("ambiguous implicit super(): "
                    + varargs.size() + " applicable varargs constructors on "
                    + decl.getQualifiedName() + " (" + String.join(", ", signatures) + ")");
        }
        return null;
    }

    private static boolean startsWithConstructorInvocation(ConstructorDeclaration ctor) {
        return !ctor.getBody().getStatements().isEmpty()
                && ctor.getBody().getStatement(0) instanceof ExplicitConstructorInvocationStmt;
    }

    /** A method annotated @Override whose matching declaration lives in the old library. */
    private void addOverrideUses(String rel, CompilationUnit cu, String[] lines, boolean importsLibrary) {
        for (MethodDeclaration md : cu.findAll(MethodDeclaration.class)) {
            boolean overrides = md.getAnnotations().stream().anyMatch(a -> {
                String n = a.getNameAsString();
                return n.equals("Override") || n.endsWith(".Override");
            });
            if (!overrides) {
                continue;
            }
            try {
                ResolvedMethodDeclaration own = md.resolve();
                List<String> ownParams = paramTypes(own);
                ResolvedReferenceTypeDeclaration owner = own.declaringType();
                for (MethodUsage usage : owner.getAllMethods()) {
                    ResolvedMethodDeclaration inherited = usage.getDeclaration();
                    String inheritedOwner = inherited.declaringType().getQualifiedName();
                    if (!inLibrary(inheritedOwner)) {
                        continue;
                    }
                    if (!inherited.getName().equals(own.getName())
                            || !paramTypes(inherited).equals(ownParams)) {
                        continue;
                    }
                    String symbol = Canon.signature(inheritedOwner, inherited.getName(),
                            paramTypes(inherited));
                    addUse(rel, md, "override", symbol, inheritedOwner, null,
                            inherited.getReturnType().describe(), lineText(lines, md));
                    break;
                }
            } catch (Throwable e) {
                addUnresolved(rel, md, "override", lineText(lines, md), e, importsLibrary);
            }
        }
    }

    /**
     * A concrete project class can satisfy a project interface method by inheriting the
     * implementation from a library supertype. That inherited method is a real use of the
     * library even though no source line names it: when it disappears the class no longer
     * implements the interface.
     */
    private void addInheritedImplementations(String rel, CompilationUnit cu, String[] lines) {
        for (ClassOrInterfaceDeclaration decl : cu.findAll(ClassOrInterfaceDeclaration.class)) {
            if (decl.isInterface() || decl.getImplementedTypes().isEmpty()) {
                continue;
            }
            boolean isAbstract = decl.getModifiers().stream()
                    .anyMatch(m -> m.getKeyword() == Modifier.Keyword.ABSTRACT);
            if (isAbstract) {
                continue;
            }
            try {
                ResolvedReferenceTypeDeclaration own = decl.resolve();
                Set<String> ownDeclared = new HashSet<>();
                for (ResolvedMethodDeclaration m : own.getDeclaredMethods()) {
                    ownDeclared.add(memberKey(m.getName(), paramTypes(m)));
                }
                Node anchor = decl.getExtendedTypes().isEmpty()
                        ? decl.getName() : decl.getExtendedTypes().get(0);
                for (ClassOrInterfaceType implemented : decl.getImplementedTypes()) {
                    ResolvedType rt = implemented.resolve();
                    if (!rt.isReferenceType()) {
                        continue;
                    }
                    String ifaceFqn = rt.asReferenceType().getQualifiedName();
                    if (inLibrary(ifaceFqn)) {
                        continue;
                    }
                    ResolvedReferenceTypeDeclaration iface = solver.solveType(ifaceFqn);
                    for (ResolvedMethodDeclaration required : iface.getDeclaredMethods()) {
                        if (ownDeclared.contains(memberKey(required.getName(),
                                paramTypes(required)))) {
                            continue;
                        }
                        ResolvedMethodDeclaration impl = inheritedImplementation(decl,
                                required.getName(), paramTypes(required));
                        if (impl == null) {
                            continue;
                        }
                        String owner = impl.declaringType().getQualifiedName();
                        String symbol = Canon.signature(owner, impl.getName(), paramTypes(impl));
                        addUse(rel, anchor, "inherited_implementation", symbol, owner,
                                own.getQualifiedName(), impl.getReturnType().describe(),
                                lineText(lines, anchor));
                    }
                }
            } catch (Throwable e) {
                result.warnings.add("inherited-implementation scan failed for " + rel + ": " + e);
            }
        }
    }

    /** The library method that provides {@code name(params)} to {@code decl}'s supertypes. */
    private ResolvedMethodDeclaration inheritedImplementation(ClassOrInterfaceDeclaration decl,
                                                             String name, List<String> params) {
        List<String> wanted = canonical(params);
        for (ClassOrInterfaceType parentType : decl.getExtendedTypes()) {
            try {
                ResolvedType rt = parentType.resolve();
                if (!rt.isReferenceType()) {
                    continue;
                }
                ResolvedReferenceTypeDeclaration parent = rt.asReferenceType()
                        .getTypeDeclaration().orElse(null);
                if (parent == null) {
                    continue;
                }
                for (MethodUsage usage : parent.getAllMethods()) {
                    ResolvedMethodDeclaration m = usage.getDeclaration();
                    if (!m.getName().equals(name) || !canonical(paramTypes(m)).equals(wanted)) {
                        continue;
                    }
                    if (inLibrary(m.declaringType().getQualifiedName())) {
                        return m;
                    }
                }
            } catch (Throwable ignored) {
                // Unresolvable parent: try the next one.
            }
        }
        return null;
    }

    private static String memberKey(String name, List<String> params) {
        return name + "(" + String.join(",", canonical(params)) + ")";
    }

    private static List<String> canonical(List<String> params) {
        List<String> out = new ArrayList<>();
        for (String p : params) {
            out.add(Canon.type(p));
        }
        return out;
    }

    private String typeKind(ClassOrInterfaceType t) {
        Node parent = t.getParentNode().orElse(null);
        if (parent instanceof ClassOrInterfaceDeclaration) {
            ClassOrInterfaceDeclaration decl = (ClassOrInterfaceDeclaration) parent;
            if (decl.getExtendedTypes().stream().anyMatch(n -> n == t)) {
                return "extends";
            }
            if (decl.getImplementedTypes().stream().anyMatch(n -> n == t)) {
                return "implements";
            }
        }
        return "type_reference";
    }

    private String receiverType(Expression scope) {
        if (scope == null) {
            return null;
        }
        try {
            ResolvedType rt = scope.calculateResolvedType();
            return rt.isReferenceType() ? rt.asReferenceType().getQualifiedName() : rt.describe();
        } catch (Throwable e) {
            return null;
        }
    }

    private void addUse(String file, Node node, String kind, String symbol, String declaringType,
                        String receiverType, String returnType, String code) {
        String key = file + "|" + line(node) + "|" + column(node) + "|" + kind + "|" + symbol;
        if (!useKeys.add(key)) {
            return;
        }
        Use u = new Use();
        u.file = file;
        u.line = line(node);
        u.column = column(node);
        u.kind = kind;
        u.symbol = symbol;
        u.declaringType = declaringType;
        u.receiverType = receiverType;
        u.returnType = returnType;
        u.code = truncate(code);
        result.uses.add(u);
    }

    private void addUnresolved(String file, Node node, String kind, String code,
                               Throwable error, boolean importsLibrary) {
        String reason = error.getClass().getSimpleName() + ": " + error.getMessage();
        reason = truncate(reason);
        String key = file + "|" + line(node) + "|" + column(node) + "|" + kind + "|"
                + error.getClass().getSimpleName();
        if (!unresolvedKeys.add(key)) {
            return;
        }
        Unresolved u = new Unresolved();
        u.file = file;
        u.line = line(node);
        u.column = column(node);
        u.kind = kind;
        u.code = truncate(code);
        u.reason = reason;
        u.inLibraryScope = importsLibrary || mentionsLibrary(code);
        result.unresolved.add(u);
    }

    private boolean importsLibrary(String source) {
        for (String prefix : libraryPrefixes) {
            if (source.contains("import " + prefix + ".")
                    || source.contains("import static " + prefix + ".")) {
                return true;
            }
        }
        return false;
    }

    private boolean mentionsLibrary(String code) {
        if (code == null) {
            return false;
        }
        for (String prefix : libraryPrefixes) {
            if (code.contains(prefix)) {
                return true;
            }
        }
        return false;
    }

    private boolean insideImport(Node node) {
        Node current = node;
        for (int i = 0; i < 4 && current != null; i++) {
            if (current instanceof ImportDeclaration) {
                return true;
            }
            current = current.getParentNode().orElse(null);
        }
        return false;
    }

    private String relativize(Path file) {
        Path normalized = file.toAbsolutePath().normalize();
        Path root = projectRoot.toAbsolutePath().normalize();
        String rel = normalized.startsWith(root)
                ? root.relativize(normalized).toString()
                : normalized.toString();
        return rel.replace('\\', '/');
    }

    private static String lineText(String[] lines, Node node) {
        int line = line(node);
        if (line >= 1 && line <= lines.length) {
            return lines[line - 1].trim();
        }
        return truncate(node.toString());
    }

    private static int line(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }

    private static int column(Node node) {
        return node.getBegin().map(p -> p.column).orElse(0);
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        String oneLine = s.replace('\n', ' ').replace('\r', ' ').trim();
        return oneLine.length() <= 300 ? oneLine : oneLine.substring(0, 297) + "...";
    }

    private static List<String> paramTypes(ResolvedMethodDeclaration m) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < m.getNumberOfParams(); i++) {
            out.add(m.getParam(i).getType().describe());
        }
        return out;
    }

    private static List<String> paramTypes(ResolvedConstructorDeclaration c) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < c.getNumberOfParams(); i++) {
            out.add(c.getParam(i).getType().describe());
        }
        return out;
    }

    /** True when the FQN belongs to one of the packages found in the library jars. */
    private boolean inLibrary(String fqn) {
        if (fqn == null) {
            return false;
        }
        for (String prefix : libraryPrefixes) {
            if (fqn.equals(prefix)) {
                return true;
            }
            if (fqn.startsWith(prefix) && fqn.length() > prefix.length()
                    && fqn.charAt(prefix.length()) == '.') {
                return true;
            }
        }
        return false;
    }
}
