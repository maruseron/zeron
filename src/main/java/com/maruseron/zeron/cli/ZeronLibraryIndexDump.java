package com.maruseron.zeron.cli;

import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.domain.AnyDescriptor;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.ByteDescriptor;
import com.maruseron.zeron.domain.CapturedTypeDescriptor;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NeverDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeConstructorDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public final class ZeronLibraryIndexDump {
    private ZeronLibraryIndexDump() {}

    public static void main(final String... args) throws IOException {
        var compact = false;
        final var positional = new ArrayList<String>();
        for (final var arg : args) {
            if (arg.equals("--compact")) {
                compact = true;
            } else {
                positional.add(arg);
            }
        }
        if (positional.size() != 1) {
            System.err.println("Usage: ZeronLibraryIndexDump [--compact] <" + ZeronVersions.API_INDEX_FILE_NAME
                    + "|class-directory|library.jar>");
            return;
        }
        printSource(Path.of(positional.getFirst()), compact);
    }

    static void printSource(final Path path, final boolean compact) throws IOException {
        final var index = Files.isDirectory(path)
                ? ZeronLibraryIndex.readFromDirectory(path)
                : path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")
                        ? ZeronLibraryIndex.readFromJar(path)
                        : ZeronLibraryIndex.readFrom(path);
        print(index, null, compact);
    }

    static boolean dumpBundledStandardLibrary(
            final CliApplication application, final Optional<String> packageName, final boolean compact)
            throws IOException {
        final var outputDirectory = Files.createTempDirectory("zeron-stdlib-dump-");
        try {
            final var compiler = CompilationService.forStandardLibrary(outputDirectory);
            final var resolution = compiler.resolveWithDiagnostics();
            if (!resolution.errors().isEmpty()) {
                resolution.errors().forEach(application::reportResolutionDiagnostic);
                return false;
            }
            final var compilation = compiler.compileWithDiagnostics();
            compilation.diagnostics().forEach(application::reportCompilationDiagnostic);
            if (!compilation.successful()) return false;
            return print(ZeronLibraryIndex.readFromDirectory(outputDirectory), packageName.orElse(null), compact);
        } finally {
            deleteTree(outputDirectory);
        }
    }

    private static boolean print(final ZeronLibraryIndex index, final String packageName, final boolean compact) {
        final var declarations = packageName == null
                ? index.declarations()
                : index.declarations().stream()
                        .filter(declaration -> isInPackage(declaration.qualifiedName(), packageName))
                        .toList();
        if (packageName != null && declarations.isEmpty()) {
            System.err.println("No public declarations found in standard-library package: " + packageName);
            return false;
        }
        final var documentation = declarations.stream()
                .filter(ZeronLibraryIndex.DocumentationExport.class::isInstance)
                .map(ZeronLibraryIndex.DocumentationExport.class::cast)
                .collect(Collectors.toMap(
                        ZeronLibraryIndex.DocumentationExport::qualifiedName,
                        ZeronLibraryIndex.DocumentationExport::markdown,
                        (first, _) -> first,
                        LinkedHashMap::new));
        final var printedDocumentation = new HashSet<String>();
        System.out.println("Zeron public API index");
        System.out.println("  Format version: " + ZeronLibraryIndex.VERSION);
        System.out.println("  Standard-library API version: " + index.standardLibraryApiVersion());
        System.out.println("  Public declarations: " + declarations.size());
        if (packageName != null) System.out.println("  Package filter: " + packageName);

        final var namespacedItems = new LinkedHashMap<String, List<ZeronLibraryIndex.NamespacedDeclaration>>();
        for (final var declaration : declarations) {
            if (declaration instanceof ZeronLibraryIndex.NamespacedDeclaration namespaced
                    && namespaced.namespaceName() != null) {
                namespacedItems
                        .computeIfAbsent(getNamespace(namespaced), _ -> new ArrayList<>())
                        .add(namespaced);
                continue;
            }
            if (declaration instanceof ZeronLibraryIndex.WitnessExport) continue;
            if (declaration instanceof ZeronLibraryIndex.DocumentationExport) continue;
            System.out.println();
            switch (declaration) {
                case ZeronLibraryIndex.FunctionExport function -> {
                    System.out.println("function " + function.qualifiedName()
                            + formatTypeParameters(function.signature().typeParameters())
                            + formatParameters(function.signature(), function.variadic()) + ": "
                            + formatType(function.signature().returnType()));
                    // System.out.println("  Namespace: " + namespaceLabel(function.namespaceName()));
                    if (!compact) System.out.println("  JVM owner: " + function.jvmOwner());
                    printMinimumArity(function.signature(), function.minimumArity(), function.variadic());
                    printVariadic(function.variadic());
                    printReturnRefinement(function.returnEncoding());
                    printDocumentation(documentation, printedDocumentation, function.qualifiedName(), "  ");
                }
                case ZeronLibraryIndex.ExtensionExport _ ->
                    throw new IllegalStateException("Extension exports must be grouped before declaration printing.");
                case ZeronLibraryIndex.DocumentationExport ignored -> {}
                case ZeronLibraryIndex.EffectAliasExport alias -> {
                    System.out.println("effect alias " + alias.qualifiedName() + " = {"
                            + alias.expansion().stream()
                                    .map(ZeronLibraryIndexDump::formatType)
                                    .collect(Collectors.joining(", "))
                            + "}");
                    printDocumentation(documentation, printedDocumentation, alias.qualifiedName(), "  ");
                }
                case ZeronLibraryIndex.ValueExport value -> {
                    System.out.println("value " + value.qualifiedName() + ": " + formatType(value.type()));
                    // System.out.println("  Namespace: " + namespaceLabel(value.namespaceName()));
                    if (!compact) {
                        System.out.println("  JVM owner: " + value.jvmOwner());
                        System.out.println("  Initialization owner: " + value.initializationOwner());
                    }
                    printDocumentation(documentation, printedDocumentation, value.qualifiedName(), "  ");
                }
                case ZeronLibraryIndex.ModelExport model -> {
                    System.out.println("model " + model.qualifiedName() + " is "
                            + model.contract().qualifiedName() + " for "
                            + formatType(model.targetType()));
                    System.out.println("  Implementation: " + model.implementationClassName());
                    for (final var field : model.fields()) {
                        System.out.println("  " + field.propertyId() + " -> " + field.externalName());
                    }
                    for (final var assignment : model.assignments()) {
                        System.out.println("  " + assignment.propertyName() + " = " + formatType(assignment.type()));
                    }
                    printDocumentation(documentation, printedDocumentation, model.qualifiedName(), "  ");
                }
                case ZeronLibraryIndex.ExternalClassExport externalClass -> {
                    System.out.println(
                            "external class " + externalClass.qualifiedName() + " = " + externalClass.javaBinaryName());
                    printDocumentation(documentation, printedDocumentation, externalClass.qualifiedName(), "  ");
                    for (final var constructor : externalClass.constructors()) {
                        System.out.println("  public constructor new("
                                + constructor.parameterTypes().stream()
                                        .map(ZeronLibraryIndexDump::formatType)
                                        .collect(Collectors.joining(", "))
                                + ")");
                        for (final var mapping : constructor.exceptionMappings()) {
                            System.out.println("    throws " + mapping.exceptionType() + " -> " + mapping.effectType()
                                    + "::" + mapping.constructorName());
                        }
                        printDocumentation(
                                documentation, printedDocumentation, externalClass.qualifiedName() + ".new", "  ");
                    }
                    for (final var method : externalClass.methods()) {
                        System.out.println("  public " + (method.mutating() ? "mut " : "")
                                + method.signature().name()
                                + formatParameters(method.signature(), false) + ": "
                                + formatType(method.signature().returnType()));
                        for (final var mapping : method.exceptionMappings()) {
                            System.out.println("    throws " + mapping.exceptionType() + " -> " + mapping.effectType()
                                    + "::" + mapping.constructorName());
                        }
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                externalClass.qualifiedName() + "."
                                        + method.signature().name(),
                                "  ");
                    }
                    for (final var property : externalClass.staticProperties()) {
                        System.out.println(
                                "  public static property " + property.name() + ": " + formatType(property.type()));
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                externalClass.qualifiedName() + "." + property.name(),
                                "  ");
                    }
                }
                case ZeronLibraryIndex.ClassExport classExport -> {
                    System.out.println((classExport.immutable() ? "immutable " : "")
                            + "class " + classExport.qualifiedName()
                            + formatTypeParameters(classExport.typeParameters()));
                    printDocumentation(documentation, printedDocumentation, classExport.qualifiedName(), "  ");
                    if (!classExport.contracts().isEmpty()) {
                        final var contracts = classExport.contracts().stream()
                                .map(use -> use.qualifiedName() + formatTypeArguments(use.typeArguments()))
                                .collect(Collectors.joining(", "));
                        System.out.println("  conforms to: " + contracts);
                    }
                    if (classExport.canonicalConstructorPublic()) {
                        System.out.println("  public constructor new("
                                + classExport.canonicalConstructorParameters().stream()
                                        .map(ZeronLibraryIndexDump::formatType)
                                        .collect(Collectors.joining(", "))
                                + ")");
                    } else {
                        System.out.println("  private constructor new");
                    }
                    printDocumentation(documentation, printedDocumentation, classExport.qualifiedName() + ".new", "  ");
                    for (final var constructor : classExport.namedConstructors()) {
                        System.out.println("  public constructor " + constructor.name()
                                + formatParameters(constructor.signature(), constructor.variadic()) + ": "
                                + formatType(constructor.signature().returnType()));
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                classExport.qualifiedName() + "." + constructor.name(),
                                "  ");
                    }
                    for (final var method : classExport.methods()) {
                        System.out.println("  public " + (method.mutating() ? "mut " : "") + method.name()
                                + formatTypeParameters(method.signature().typeParameters())
                                + formatParameters(method.signature(), method.variadic()) + ": "
                                + formatType(method.signature().returnType()));
                        printMinimumArity(method.signature(), method.minimumArity(), method.variadic());
                        printVariadic(method.variadic());
                        printReturnRefinement(method.returnEncoding());
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                classExport.qualifiedName() + "." + method.name(),
                                "  ");
                    }
                    for (final var property : classExport.properties()) {
                        System.out.println("  public " + (property.mutating() ? "mut " : "")
                                + "property "
                                + property.name() + ": " + formatType(property.type()));
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                classExport.qualifiedName() + "." + property.name(),
                                "  ");
                    }
                }
                case ZeronLibraryIndex.ContractExport contract -> {
                    final var requirements = contract.requiredContracts().isEmpty()
                            ? ""
                            : " requires "
                                    + String.join(
                                            " + ",
                                            contract.requiredContracts().stream()
                                                    .map(required -> required.qualifiedName()
                                                            + (required.typeArguments()
                                                                            .isEmpty()
                                                                    ? ""
                                                                    : "<"
                                                                            + String.join(
                                                                                    ", ",
                                                                                    required.typeArguments().stream()
                                                                                            .map(
                                                                                                    ZeronLibraryIndexDump
                                                                                                            ::formatType)
                                                                                            .toList())
                                                                            + ">"))
                                                    .toList());
                    System.out.println("contract " + contract.qualifiedName()
                            + formatTypeParameters(contract.typeParameters()) + requirements);
                    printDocumentation(documentation, printedDocumentation, contract.qualifiedName(), "  ");
                    for (final var method : contract.methods()) {
                        System.out.println("  " + (method.defaultMethod() ? "default " : "")
                                + (method.mutating() ? "mut " : "") + method.name()
                                + formatTypeParameters(method.signature().typeParameters())
                                + formatParameters(method.signature(), method.variadic()) + ": "
                                + formatType(method.signature().returnType()));
                        printMinimumArity(method.signature(), method.minimumArity(), method.variadic());
                        printVariadic(method.variadic());
                        printReturnRefinement(method.returnEncoding());
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                contract.qualifiedName() + "." + method.name(),
                                "  ");
                    }
                    for (final var property : contract.properties()) {
                        System.out.println("  " + (property.mutating() ? "mut " : "") + property.name() + ": "
                                + formatType(property.type()));
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                contract.qualifiedName() + "." + property.name(),
                                "  ");
                    }
                }
                case ZeronLibraryIndex.SumExport sum -> {
                    System.out.println(
                            "type " + sum.qualifiedName() + formatTypeParameters(sum.typeParameters()) + " =");
                    printDocumentation(documentation, printedDocumentation, sum.qualifiedName(), "  ");
                    for (int caseIndex = 0; caseIndex < sum.cases().size(); caseIndex++) {
                        final var sumCase = sum.cases().get(caseIndex);
                        final var payloads = sumCase.payloads().stream()
                                .map(payload -> payload.name() + ": " + formatType(payload.type()))
                                .collect(Collectors.joining(", "));
                        System.out.println("  " + (caseIndex == 0 ? "" : "| ")
                                + sumCase.name() + formatTypeParameters(sumCase.typeParameters())
                                + (sumCase.payloads().isEmpty() ? "" : "(" + payloads + ")"));
                        printDocumentation(
                                documentation, printedDocumentation, sum.qualifiedName() + "." + sumCase.name(), "  ");
                    }
                }
                case ZeronLibraryIndex.ProductExport product -> {
                    final var components = product.components().stream()
                            .map(component -> component.name() + ": " + formatType(component.type()))
                            .collect(Collectors.joining(", "));
                    System.out.println("type " + product.qualifiedName()
                            + formatTypeParameters(product.typeParameters())
                            + " = (" + components + ")");
                    printDocumentation(documentation, printedDocumentation, product.qualifiedName(), "  ");
                    for (final var component : product.components()) {
                        printDocumentation(
                                documentation,
                                printedDocumentation,
                                product.qualifiedName() + "." + component.name(),
                                "  ");
                    }
                }
                case ZeronLibraryIndex.NewtypeExport newtype -> {
                    System.out.println("newtype " + newtype.qualifiedName() + " = "
                            + formatType(newtype.underlyingType())
                            + (newtype.validated() ? " where <validated>" : ""));
                    printDocumentation(documentation, printedDocumentation, newtype.qualifiedName(), "  ");
                }
                case ZeronLibraryIndex.AnnotationDeclarationExport annotation -> {
                    final var targets =
                            annotation.targets().stream().map(Enum::name).collect(Collectors.joining(", "));
                    final var parameters = annotation.parameters().stream()
                            .map(parameter -> parameter.name() + ": " + formatType(parameter.type())
                                    + (parameter.defaultValue() == null
                                            ? ""
                                            : " = " + formatAnnotationConstant(parameter.defaultValue())))
                            .collect(Collectors.joining(", "));
                    System.out.println(
                            "annotation " + annotation.qualifiedName() + "(" + parameters + ") on " + targets);
                    printDocumentation(documentation, printedDocumentation, annotation.qualifiedName(), "  ");
                }
                case ZeronLibraryIndex.AnnotationApplicationExport annotation -> {
                    final var arguments = annotation.arguments().stream()
                            .map(argument -> argument.name() + " = " + formatAnnotationConstant(argument.value()))
                            .collect(Collectors.joining(", "));
                    System.out.println("annotation use @" + annotation.annotationQualifiedName()
                            + " on " + annotation.target() + " " + annotation.targetName()
                            + (arguments.isEmpty() ? "" : " (" + arguments + ")"));
                }
                case ZeronLibraryIndex.WitnessExport _ -> {}
            }
        }
        printWitnesses(declarations);
        printNamespacedItems(namespacedItems, documentation, printedDocumentation, compact);
        for (final var entry : documentation.entrySet()) {
            if (printedDocumentation.contains(entry.getKey())) continue;
            System.out.println();
            System.out.println("documentation for " + entry.getKey() + " (target not printed)");
            System.out.println(indentMarkdown(entry.getValue(), "  "));
        }
        return true;
    }

    private static void printDocumentation(
            final Map<String, String> documentation,
            final Set<String> printedDocumentation,
            final String qualifiedName,
            final String indent) {
        final var markdown = documentation.get(qualifiedName);
        if (markdown == null || !printedDocumentation.add(qualifiedName)) return;
        System.out.println(indent + "documentation:");
        System.out.println(indentMarkdown(markdown, indent + "  "));
    }

    private static String indentMarkdown(final String markdown, final String indent) {
        return markdown.lines().map(line -> line.isEmpty() ? "" : indent + line).collect(Collectors.joining("\n"));
    }

    private static void printWitnesses(final List<ZeronLibraryIndex.ExportedDeclaration> declarations) {
        final var witnesses = declarations.stream()
                .filter(ZeronLibraryIndex.WitnessExport.class::isInstance)
                .map(ZeronLibraryIndex.WitnessExport.class::cast)
                .sorted(Comparator.comparing(
                                (ZeronLibraryIndex.WitnessExport witness) -> formatType(witness.targetType()))
                        .thenComparing(witness -> formatType(witness.contractType())))
                .toList();
        final var grouped = new LinkedHashMap<String, List<ZeronLibraryIndex.WitnessExport>>();
        for (final var witness : witnesses) {
            grouped.computeIfAbsent(formatType(witness.targetType()), _ -> new ArrayList<>())
                    .add(witness);
        }
        for (final var entry : grouped.entrySet()) {
            System.out.println();
            System.out.println("witnesses for " + entry.getKey() + ":");
            for (final var witness : entry.getValue()) {
                final var contract = formatType(witness.contractType());
                if (witness.methods().isEmpty()) {
                    System.out.println("  " + contract);
                    continue;
                }
                System.out.println("  " + contract + " {");
                for (final var method : witness.methods()) {
                    final var signature = method.methodSignature();
                    System.out.println("    " + (method.isStatic() ? "static " : "")
                            + method.requirementName()
                            + formatTypeParameters(signature.typeParameters())
                            + formatParameters(signature, method.variadic()) + ": "
                            + formatType(signature.returnType()));
                }
                System.out.println("  }");
            }
        }
    }

    private static boolean isInPackage(final String qualifiedName, final String packageName) {
        return qualifiedName.equals(packageName) || qualifiedName.startsWith(packageName + ".");
    }

    private static void deleteTree(final Path path) throws IOException {
        try (final var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }

    private static void printNamespacedItems(
            final Map<String, List<ZeronLibraryIndex.NamespacedDeclaration>> namespacedItems,
            final Map<String, String> documentation,
            final Set<String> printedDocumentation,
            final boolean compact) {
        for (final var namespace : namespacedItems.entrySet()) {
            System.out.println();
            System.out.println("namespace " + namespace.getKey()
                    + (compact ? "" : " (" + namespace.getValue().getFirst().jvmOwner() + ")"));
            printDocumentation(documentation, printedDocumentation, namespace.getKey(), "  ");
            for (final var namespacedItem : namespace.getValue()) {
                final var simpleName = simpleName(namespacedItem.qualifiedName());
                switch (namespacedItem) {
                    case ZeronLibraryIndex.ValueExport ve -> {
                        System.out.println("value " + ve.qualifiedName() + ": " + formatType(ve.type()));
                        printDocumentation(documentation, printedDocumentation, ve.qualifiedName(), "  ");
                    }
                    case ZeronLibraryIndex.FunctionExport function -> {
                        System.out.println("  function " + simpleName
                                + formatTypeParameters(function.signature().typeParameters())
                                + formatParameters(function.signature(), function.variadic()) + ": "
                                + formatType(function.signature().returnType()));
                        // System.out.println("  Namespace: " + namespaceLabel(function.namespaceName()));
                        // System.out.println("  JVM owner: " + function.jvmOwner());
                        printMinimumArity(function.signature(), function.minimumArity(), function.variadic());
                        printVariadic(function.variadic());
                        printReturnRefinement(function.returnEncoding());
                        printDocumentation(documentation, printedDocumentation, function.qualifiedName(), "  ");
                    }
                    case ZeronLibraryIndex.ExtensionExport extension -> {
                        final var signature = extension.signature();
                        final var parameters = signature.parameters().subList(1, signature.arity());
                        System.out.println("  extension " + (extension.mutating() ? "mut " : "")
                                + (extension.property() ? "property " : "fn ") + simpleName
                                + formatTypeParameters(signature.typeParameters())
                                + formatParameters(parameters, extension.variadic()) + ": "
                                + formatType(signature.returnType()));
                        // System.out.println("    Receiver: " + formatType(extension.receiverType()));
                        // System.out.println("    JVM owner: " + extension.jvmOwner());
                        printMinimumArity(parameters.size(), extension.minimumArity(), extension.variadic());
                        printVariadic(extension.variadic());
                        printDocumentation(documentation, printedDocumentation, extension.qualifiedName(), "  ");
                    }
                }
            }
        }
    }

    private static String getNamespace(final ZeronLibraryIndex.NamespacedDeclaration extension) {
        final var name = simpleName(extension.qualifiedName());
        return extension.qualifiedName().substring(0, extension.qualifiedName().length() - name.length() - 1);
    }

    private static String simpleName(final String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }

    private static void printMinimumArity(
            final FunctionDescriptor signature, final int minimumArity, final boolean variadic) {
        printMinimumArity(signature.arity(), minimumArity, variadic);
    }

    private static void printMinimumArity(final int arity, final int minimumArity, final boolean variadic) {
        final var fixedArity = arity - (variadic ? 1 : 0);
        if (minimumArity < fixedArity) {
            System.out.println("    Minimum arity: " + minimumArity);
        }
    }

    private static void printVariadic(final boolean variadic) {
        if (variadic) System.out.println("    Variadic: yes");
    }

    private static void printReturnRefinement(final String encoding) {
        if (encoding != null) System.out.println("    Return refinement: " + encoding);
    }

    private static String formatAnnotationConstant(final com.maruseron.zeron.domain.AnnotationConstant constant) {
        return switch (constant) {
            case com.maruseron.zeron.domain.AnnotationConstant.StringValue value -> "\"" + value.value() + "\"";
            case com.maruseron.zeron.domain.AnnotationConstant.BooleanValue value -> Boolean.toString(value.value());
            case com.maruseron.zeron.domain.AnnotationConstant.IntegerValue value ->
                value.value().toString();
            case com.maruseron.zeron.domain.AnnotationConstant.DecimalValue value ->
                value.value().toPlainString();
            case com.maruseron.zeron.domain.AnnotationConstant.NullValue ignored -> "null";
            case com.maruseron.zeron.domain.AnnotationConstant.ArrayValue value ->
                "["
                        + value.values().stream()
                                .map(ZeronLibraryIndexDump::formatAnnotationConstant)
                                .collect(Collectors.joining(", "))
                        + "]";
        };
    }

    private static String namespaceLabel(final String namespaceName) {
        return namespaceName == null ? "<top-level>" : namespaceName;
    }

    private static String formatTypeParameters(final List<TypeParameterDescriptor> parameters) {
        if (parameters.isEmpty()) return "";
        return parameters.stream()
                .map(parameter -> (parameter.variance() == TypeParameterDescriptor.Variance.COVARIANT ? "out " : "")
                        + parameter.name()
                        + (parameter.isHigherKinded() ? "<_>" : "")
                        + (parameter.bounds().isEmpty()
                                ? ""
                                : ": "
                                        + parameter.bounds().stream()
                                                .map(ZeronLibraryIndexDump::formatType)
                                                .collect(Collectors.joining(" + "))))
                .collect(Collectors.joining(", ", "<", ">"));
    }

    private static String formatTypeArguments(final List<TypeDescriptor> arguments) {
        if (arguments.isEmpty()) return "";
        return arguments.stream().map(ZeronLibraryIndexDump::formatType).collect(Collectors.joining(", ", "<", ">"));
    }

    private static String formatParameters(final FunctionDescriptor function, final boolean variadic) {
        return formatParameters(function.parameters(), variadic);
    }

    private static String formatParameters(final List<TypeDescriptor> parameterTypes, final boolean variadic) {
        final var fixedArity = parameterTypes.size() - (variadic ? 1 : 0);
        final var parameters = new ArrayList<String>(parameterTypes.size());
        for (int i = 0; i < parameterTypes.size(); i++) {
            final var type = parameterTypes.get(i);
            parameters.add(
                    variadic && i == fixedArity
                            ? formatType(((ArrayDescriptor) type).elementType()) + "..."
                            : formatType(type));
        }
        return parameters.stream().collect(Collectors.joining(", ", "(", ")"));
    }

    private static String formatType(final TypeDescriptor type) {
        return switch (type) {
            case NeverDescriptor _ -> "Never";
            case AnyDescriptor _ -> "Any";
            case UnitDescriptor _ -> "Unit";
            case IntDescriptor _ -> "Int";
            case CharDescriptor _ -> "Char";
            case LongDescriptor _ -> "Long";
            case ByteDescriptor _ -> "Byte";
            case ByteArrayDescriptor _ -> "ByteArray";
            case FloatDescriptor _ -> "Float";
            case BooleanDescriptor _ -> "Boolean";
            case StringDescriptor _ -> "String";
            case NullDescriptor _ -> "null";
            case InferDescriptor _ -> "<inferred>";
            case NominalDescriptor nominal -> nominal.name();
            case TypeParameterDescriptor parameter -> parameter.name() + (parameter.isHigherKinded() ? "<_>" : "");
            case AppliedConstructorDescriptor applied ->
                applied.constructor().name() + "<" + formatType(applied.argument()) + ">";
            case TypeConstructorDescriptor constructor ->
                constructor.baseType().name()
                        + constructor.arguments().stream()
                                .map(argument -> argument instanceof InferDescriptor ? "_" : formatType(argument))
                                .collect(Collectors.joining(", ", "<", ">"));
            case ArrayDescriptor array -> "Array<" + formatType(array.elementType()) + ">";
            case GenericDescriptor generic -> generic.baseType().name() + formatTypeArguments(generic.typeParameters());
            case TypeProjectionDescriptor projection ->
                (projection.kind() == TypeProjectionDescriptor.Kind.OUT ? "out " : "in ")
                        + formatType(projection.bound());
            case CapturedTypeDescriptor capture -> capture.name();
            case EffectRowDescriptor row -> row.name();
            case NullableDescriptor nullable -> formatType(nullable.baseType()) + "?";
            case ReferenceDescriptor reference -> "&" + formatType(reference.baseType());
            case FunctionDescriptor function
            when function.isHandler() ->
                formatType(function.returnType()) + " ~> "
                        + function.handledEffects().stream()
                                .map(ZeronLibraryIndexDump::formatType)
                                .collect(Collectors.joining(", ", "{", "}"))
                        + " performs "
                        + function.raisedEffects().stream()
                                .map(ZeronLibraryIndexDump::formatType)
                                .collect(Collectors.joining(", ", "{", "}"));
            case FunctionDescriptor function ->
                formatTypeParameters(function.typeParameters())
                        + function.parameters().stream()
                                .map(ZeronLibraryIndexDump::formatType)
                                .collect(Collectors.joining(", ", "(", ") -> "))
                        + formatType(function.returnType());
        };
    }
}
