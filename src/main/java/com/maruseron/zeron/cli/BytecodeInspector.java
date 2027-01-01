package com.maruseron.zeron.cli;

import java.io.IOException;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.BootstrapMethodEntry;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.attribute.EnclosingMethodAttribute;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.LocalVariableInfo;
import java.lang.classfile.attribute.MethodParameterInfo;
import java.lang.classfile.attribute.RecordAttribute;
import java.lang.classfile.attribute.RecordComponentInfo;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.InvokeDynamicEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ConvertInstruction;
import java.lang.classfile.instruction.DiscontinuedInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/// Structural, read-only JVM bytecode inspector for `zeron dump bytecode`.
public final class BytecodeInspector {
    public static final int SCHEMA_VERSION = 1;
    public static final int CLASSIFICATION_VERSION = 1;

    private static final List<String> NOISE_ORDER = List.of(
            "synthetic_helper",
            "bridge_method",
            "function_shape_interface",
            "function_shape_adapter",
            "lambda_body",
            "witness_interface",
            "witness_class",
            "evidence_dictionary",
            "bootstrap_support",
            "nestmate_accessor");

    private static final Set<String> HIDDEN_CLASSIFICATIONS = Set.of(
            "synthetic_helper",
            "bridge_method",
            "function_shape_interface",
            "function_shape_adapter",
            "lambda_body",
            "witness_interface",
            "witness_class",
            "evidence_dictionary",
            "bootstrap_support",
            "nestmate_accessor");

    private BytecodeInspector() {}

    public static int run(final CliApplication application, final CliParser.DumpBytecode invocation) {
        try {
            final var report = inspect(application, invocation);
            if (invocation.json()) {
                System.out.println(renderJson(report));
            } else {
                System.out.print(renderText(report));
            }
            return 0;
        } catch (final Exception exception) {
            final var message = exception.getMessage();
            System.err.println("error: "
                    + (message == null || message.isBlank()
                            ? exception.getClass().getSimpleName()
                            : message));
            return 1;
        }
    }

    private static Report inspect(final CliApplication application, final CliParser.DumpBytecode invocation)
            throws IOException {
        final var target = invocation.target().toAbsolutePath().normalize();
        if (!Files.exists(target)) {
            throw new IOException("Bytecode target does not exist: " + displayPath(target));
        }
        if (!Files.isReadable(target)) {
            throw new IOException("Bytecode target is not readable: " + displayPath(target));
        }

        final var sources = new TreeMap<String, ClassSource>();
        final String kind;
        if (Files.isDirectory(target)) {
            kind = "directory";
            final List<Path> files;
            try (Stream<Path> walk = Files.walk(target)) {
                files = walk.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".class"))
                        .sorted(Comparator.comparing(path -> displayPath(target.relativize(path))))
                        .toList();
            }
            for (final var file : files) {
                final var relative = displayPath(target.relativize(file));
                final var bytes = Files.readAllBytes(file);
                final var binaryName = parseBinaryName(bytes, relative);
                if (sources.putIfAbsent(binaryName, new ClassSource(relative, bytes)) != null) {
                    throw new IOException(
                            "Duplicate class file for binary name " + binaryName + " in " + displayPath(target));
                }
            }
        } else if (Files.isRegularFile(target)) {
            final var fileName = target.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
            if (fileName.endsWith(".jar")) {
                kind = "jar";
                final List<String> entries = new ArrayList<>();
                try (JarFile jar = new JarFile(target.toFile())) {
                    final Enumeration<JarEntry> enumeration = jar.entries();
                    while (enumeration.hasMoreElements()) {
                        final var entry = enumeration.nextElement();
                        if (!entry.isDirectory() && entry.getName().endsWith(".class")) {
                            entries.add(entry.getName());
                        }
                    }
                    entries.sort(String::compareTo);
                    for (final var entryName : entries) {
                        final var entry = jar.getJarEntry(entryName);
                        if (entry == null) continue;
                        try (var input = jar.getInputStream(entry)) {
                            final var bytes = input.readAllBytes();
                            final var binaryName = parseBinaryName(bytes, entryName);
                            sources.putIfAbsent(binaryName, new ClassSource(entryName, bytes));
                        }
                    }
                }
            } else {
                kind = "class-file";
                final var bytes = Files.readAllBytes(target);
                final var binaryName =
                        parseBinaryName(bytes, target.getFileName().toString());
                sources.put(binaryName, new ClassSource(target.getFileName().toString(), bytes));
            }
        } else {
            throw new IOException("Bytecode target must be a class file, directory, or JAR: " + displayPath(target));
        }
        if (sources.isEmpty()) {
            throw new IOException("No class files found in bytecode target: " + displayPath(target));
        }

        final var mapper = BytecodeMapping.forTarget(target, application::debug);
        final List<ClassRecord> classes = new ArrayList<>();
        for (final var source : sources.values()) {
            classes.add(parseClass(source, mapper));
        }
        classes.sort(Comparator.comparing(ClassRecord::binaryName));

        final var requestedClass = invocation.className();
        List<ClassRecord> selected = classes;
        if (requestedClass.isPresent()) {
            final var name = requestedClass.get();
            selected = classes.stream()
                    .filter(record -> record.binaryName().equals(name))
                    .toList();
            if (selected.isEmpty()) {
                throw new IOException("Class not found in bytecode target: " + name);
            }
        }

        final var requestedMethod = invocation.methodName();
        final List<ClassRecord> filtered = new ArrayList<>();
        var matchingMethods = 0;
        for (final var record : selected) {
            if (requestedMethod.isEmpty()) {
                filtered.add(record);
                continue;
            }
            final var matching = record.methods().stream()
                    .filter(method -> method.name().equals(requestedMethod.get()))
                    .toList();
            matchingMethods += matching.size();
            if (!matching.isEmpty()) {
                filtered.add(record.withMethods(matching));
            }
        }
        if (requestedMethod.isPresent() && matchingMethods == 0) {
            final var classText =
                    requestedClass.map(name -> " in class " + name).orElse("");
            throw new IOException("Method not found in bytecode target" + classText + ": " + requestedMethod.get());
        }

        final var hiddenCounts = new java.util.LinkedHashMap<String, Integer>();
        int hiddenClasses = 0;
        int hiddenMembers = 0;
        int hiddenFields = 0;
        int hiddenMethods = 0;
        int totalFields = 0;
        int totalMethods = 0;
        int shownClasses = 0;
        for (final var record : filtered) {
            totalFields += record.fields().size();
            totalMethods += record.methods().size();
            if (record.hidden()) {
                hiddenClasses++;
                count(hiddenCounts, record.classification());
            } else {
                shownClasses++;
            }
            for (final var field : record.fields()) {
                if (field.hidden()) {
                    hiddenMembers++;
                    hiddenFields++;
                    count(hiddenCounts, field.classification());
                }
            }
            for (final var method : record.methods()) {
                if (method.hidden()) {
                    hiddenMembers++;
                    hiddenMethods++;
                    count(hiddenCounts, method.classification());
                }
            }
        }
        final var orderedCounts = new ArrayList<HiddenCount>();
        for (final var category : NOISE_ORDER) {
            final var count = hiddenCounts.remove(category);
            if (count != null && count > 0) orderedCounts.add(new HiddenCount(category, count));
        }
        hiddenCounts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> orderedCounts.add(new HiddenCount(entry.getKey(), entry.getValue())));
        final var hidden = new HiddenSummary(
                hiddenClasses + hiddenMembers,
                hiddenClasses,
                hiddenMembers,
                hiddenFields,
                hiddenMethods,
                orderedCounts);

        final var report = new Report(
                new TargetInfo(kind, displayPath(target)),
                invocation.className().orElse(null),
                invocation.methodName().orElse(null),
                invocation.showHidden(),
                filtered.size(),
                shownClasses,
                totalFields,
                totalMethods,
                hidden,
                filtered);
        return report;
    }

    private static void count(final Map<String, Integer> counts, final String category) {
        counts.merge(category, 1, Integer::sum);
    }

    private static String parseBinaryName(final byte[] bytes, final String sourceLabel) throws IOException {
        try {
            final var model = ClassFile.of().parse(bytes);
            final var internal = model.thisClass().asInternalName();
            if (internal == null || internal.isBlank()) {
                throw new IOException("Malformed class file: missing class name");
            }
            return internal.replace('/', '.');
        } catch (final IOException exception) {
            throw new IOException("Malformed class file " + sourceLabel + ": " + exception.getMessage(), exception);
        } catch (final Exception exception) {
            throw new IOException(
                    "Malformed class file " + sourceLabel + ": " + exceptionMessage(exception), exception);
        }
    }

    private static ClassRecord parseClass(final ClassSource source, final BytecodeMapping mapper) throws IOException {
        final ClassModel model;
        try {
            model = ClassFile.of().parse(source.bytes());
        } catch (final Exception exception) {
            throw new IOException(
                    "Malformed class file " + source.label() + ": " + exceptionMessage(exception), exception);
        }
        final var internalName = model.thisClass().asInternalName();
        final var binaryName = internalName.replace('/', '.');
        final var access = model.flags().flagsMask();
        final var classMapping = mapper.mapClass(internalName);
        final var classClassification = classifyClass(binaryName, internalName, access, classMapping);
        final var classHidden = HIDDEN_CLASSIFICATIONS.contains(classClassification);

        final var sourceFile = model.findAttribute(Attributes.sourceFile())
                .map(attribute -> attribute.sourceFile().stringValue())
                .orElse(null);
        final var signature = model.findAttribute(Attributes.signature())
                .map(attribute -> attribute.signature().stringValue())
                .orElse(null);
        final var deprecated = model.findAttribute(Attributes.deprecated()).isPresent();
        final var superclass = model.superclass()
                .map(entry -> entry.asInternalName().replace('/', '.'))
                .orElse(null);
        final var interfaces = model.interfaces().stream()
                .map(entry -> entry.asInternalName().replace('/', '.'))
                .toList();
        final var nestHost = model.findAttribute(Attributes.nestHost())
                .map(attribute -> attribute.nestHost().asInternalName().replace('/', '.'))
                .orElse(null);
        final var nestMembers = model.findAttribute(Attributes.nestMembers())
                .map(attribute -> attribute.nestMembers().stream()
                        .map(entry -> entry.asInternalName().replace('/', '.'))
                        .sorted()
                        .toList())
                .orElse(List.of());
        final var enclosing = model.findAttribute(Attributes.enclosingMethod())
                .map(BytecodeInspector::enclosingRecord)
                .orElse(null);
        final var innerClasses = model.findAttribute(Attributes.innerClasses())
                .map(attribute -> attribute.classes().stream()
                        .map(BytecodeInspector::innerClassRecord)
                        .toList())
                .orElse(List.of());
        final var permittedSubclasses = model.findAttribute(Attributes.permittedSubclasses())
                .map(attribute -> attribute.permittedSubclasses().stream()
                        .map(entry -> entry.asInternalName().replace('/', '.'))
                        .sorted()
                        .toList())
                .orElse(List.of());
        final var annotations = annotations(model);
        final var bootstrapMethods = bootstrapMethods(model);
        final var recordComponents = model.findAttribute(Attributes.record())
                .map(BytecodeInspector::recordComponents)
                .orElse(List.of());

        final List<FieldRecord> fields = new ArrayList<>();
        for (final var field : model.fields()) {
            final var name = field.fieldName().stringValue();
            final var descriptor = field.fieldType().stringValue();
            final var fieldAccess = field.flags().flagsMask();
            final var rawMapping = mapper.mapField(internalName, name, null);
            final var classification = classifyField(name, fieldAccess, rawMapping);
            final var sourceType = fieldSourceType(name, rawMapping);
            final var mapping = withSourceType(rawMapping, sourceType);
            final var constantValue = field.findAttribute(Attributes.constantValue())
                    .map(attribute -> constantText(attribute.constant().constantValue()))
                    .orElse(null);
            final var fieldSignature = field.findAttribute(Attributes.signature())
                    .map(attribute -> attribute.signature().stringValue())
                    .orElse(null);
            final var fieldDeprecated =
                    field.findAttribute(Attributes.deprecated()).isPresent();
            fields.add(new FieldRecord(
                    name,
                    descriptor,
                    fieldAccess,
                    flagNames(fieldAccess, "field"),
                    classification,
                    HIDDEN_CLASSIFICATIONS.contains(classification),
                    mapping,
                    sourceType,
                    constantValue,
                    fieldSignature,
                    fieldDeprecated,
                    annotations(field)));
        }

        final List<MethodRecord> methods = new ArrayList<>();
        for (final var method : model.methods()) {
            final var name = method.methodName().stringValue();
            final var descriptor = method.methodType().stringValue();
            final var methodAccess = method.flags().flagsMask();
            final CodeModel code = method.code().orElse(null);
            final List<LineNumberRecord> lineNumbers = new ArrayList<>();
            final List<LocalVariableRecord> localVariables = new ArrayList<>();
            final List<ExceptionHandlerRecord> exceptionHandlers = new ArrayList<>();
            final List<InstructionRecord> instructions = new ArrayList<>();
            Integer maxStack = null;
            Integer maxLocals = null;
            Integer codeLength = null;
            if (code != null) {
                for (final var element : code) {
                    if (element instanceof CodeElement ignored) {
                        // handled below
                    }
                }
                final var codeAttribute = code instanceof CodeAttribute attribute ? attribute : null;
                if (codeAttribute != null) {
                    maxStack = codeAttribute.maxStack();
                    maxLocals = codeAttribute.maxLocals();
                    codeLength = codeAttribute.codeLength();
                }
                final var lineTable =
                        code.findAttribute(Attributes.lineNumberTable()).orElse(null);
                if (lineTable != null) {
                    for (final var line : lineTable.lineNumbers()) {
                        lineNumbers.add(new LineNumberRecord(line.startPc(), line.lineNumber()));
                    }
                }
                final var localTable =
                        code.findAttribute(Attributes.localVariableTable()).orElse(null);
                if (localTable != null) {
                    for (final var local : localTable.localVariables()) {
                        lineOrLocal(local, codeAttribute, localVariables);
                    }
                }
                final var offset = new int[] {0};
                for (final var element : code) {
                    if (element instanceof Instruction instruction) {
                        instructions.add(instructionRecord(instruction, offset[0], codeAttribute));
                        offset[0] += instruction.sizeInBytes();
                    }
                }
                for (final var handler : code.exceptionHandlers()) {
                    exceptionHandlers.add(new ExceptionHandlerRecord(
                            labelOffset(codeAttribute, handler.tryStart()),
                            labelOffset(codeAttribute, handler.tryEnd()),
                            labelOffset(codeAttribute, handler.handler()),
                            handler.catchType()
                                    .map(type -> type.asInternalName().replace('/', '.'))
                                    .orElse(null)));
                }
            }
            final Integer firstLine = lineNumbers.isEmpty()
                    ? null
                    : lineNumbers.stream()
                            .map(LineNumberRecord::line)
                            .min(Integer::compareTo)
                            .orElse(null);
            final var rawMapping = mapper.mapMethod(internalName, name, descriptor, sourceFile, firstLine, null);
            final var classification = classifyMethod(name, methodAccess, rawMapping);
            final var sourceType = methodSourceType(name, rawMapping);
            final var mapping = withSourceType(rawMapping, sourceType);
            final var methodSignature = method.findAttribute(Attributes.signature())
                    .map(attribute -> attribute.signature().stringValue())
                    .orElse(null);
            final var methodDeprecated =
                    method.findAttribute(Attributes.deprecated()).isPresent();
            final var exceptions = method.findAttribute(Attributes.exceptions())
                    .map(attribute -> attribute.exceptions().stream()
                            .map(entry -> entry.asInternalName().replace('/', '.'))
                            .toList())
                    .orElse(List.of());
            final var defaultValue = method.findAttribute(Attributes.annotationDefault())
                    .map(attribute -> annotationValueText(attribute.defaultValue()))
                    .orElse(null);
            final var parameters = method.findAttribute(Attributes.methodParameters())
                    .map(attribute -> attribute.parameters().stream()
                            .map(BytecodeInspector::parameterRecord)
                            .toList())
                    .orElse(List.of());
            methods.add(new MethodRecord(
                    name,
                    descriptor,
                    methodAccess,
                    flagNames(methodAccess, "method"),
                    classification,
                    HIDDEN_CLASSIFICATIONS.contains(classification),
                    mapping,
                    sourceType,
                    methodSignature,
                    methodDeprecated,
                    annotations(method),
                    exceptions,
                    parameters,
                    defaultValue,
                    instructions,
                    lineNumbers,
                    localVariables,
                    exceptionHandlers,
                    maxStack,
                    maxLocals,
                    codeLength));
        }

        return new ClassRecord(
                binaryName,
                internalName,
                access,
                flagNames(access, "class"),
                model.majorVersion(),
                model.minorVersion(),
                superclass,
                interfaces,
                sourceFile,
                signature,
                deprecated,
                nestHost,
                nestMembers,
                enclosing,
                innerClasses,
                permittedSubclasses,
                annotations,
                bootstrapMethods,
                recordComponents,
                classClassification,
                classHidden,
                classMapping,
                fields,
                methods);
    }

    private static void lineOrLocal(
            final LocalVariableInfo local, final CodeAttribute codeAttribute, final List<LocalVariableRecord> target) {
        target.add(new LocalVariableRecord(
                local.startPc(),
                local.startPc() + local.length() - 1,
                local.length(),
                local.slot(),
                local.name().stringValue(),
                local.type().stringValue(),
                local.typeSymbol().descriptorString()));
    }

    private static String fieldSourceType(final String name, final BytecodeMapping.Mapping mapping) {
        return mapping.available() ? mapping.sourceType() : null;
    }

    private static String methodSourceType(final String name, final BytecodeMapping.Mapping mapping) {
        return mapping.available() ? mapping.sourceType() : null;
    }

    private static BytecodeMapping.Mapping withSourceType(
            final BytecodeMapping.Mapping mapping, final String sourceType) {
        if (mapping.sourceType() == null && sourceType != null) {
            return new BytecodeMapping.Mapping(
                    mapping.status(),
                    mapping.detail(),
                    mapping.declaration(),
                    mapping.sourceUri(),
                    mapping.range(),
                    mapping.line(),
                    mapping.origin(),
                    sourceType);
        }
        return mapping;
    }

    private static String classifyClass(
            final String binaryName,
            final String internalName,
            final int access,
            final BytecodeMapping.Mapping mapping) {
        final var simple = simpleNameOf(binaryName);
        if (binaryName.startsWith("zeron.runtime.Lambda$")) return "function_shape_interface";
        if (binaryName.equals("zeron.runtime.LambdaTemplateSupport")
                || binaryName.startsWith("zeron.runtime.LambdaTemplateSupport$")) {
            return "bootstrap_support";
        }
        if (simple.endsWith("$zeron$defaults") || simple.contains("$zeron$defaults$")) {
            return "witness_class";
        }
        if (simple.contains("$zeron$evidence")) {
            return "evidence_dictionary";
        }
        if (simple.contains("$zeron$witness") || simple.contains("$zeron$hkt$default")) {
            return (access & ClassFile.ACC_INTERFACE) != 0 ? "witness_interface" : "witness_class";
        }
        if (simple.contains("$zeron$bootstrap") || simple.contains("$zeron$condy")) {
            return "bootstrap_support";
        }
        if (simple.contains("$zeron$pattern$") && simple.endsWith("$result")) {
            return "synthetic_helper";
        }
        if (isSynthetic(access)) return "synthetic_helper";
        if (mapping.available()) return "declared_member";
        if (simple.contains("$$sum$")) return "declared_member";
        if (simple.startsWith("$zeron$")) return "unrecognized";
        return "declared_member";
    }

    private static String classifyField(final String name, final int access, final BytecodeMapping.Mapping mapping) {
        if (name.startsWith("$zeron$property$")) return "property_accessor";
        if (name.startsWith("$zeron$capture$")) return "lambda_body";
        if (name.contains("$zeron$evidence$")) return "evidence_dictionary";
        if (name.equals("$zeron$singleton")
                || name.equals("$zeron$initialized$")
                || name.startsWith("$zeron$initialized$")
                || name.equals("$zeron$effectDescriptor")
                || name.startsWith("$zeron$stored$")
                || name.startsWith("$zeron$init$")) {
            return "synthetic_helper";
        }
        if (name.startsWith("$zeron$payload$")) return "declared_member";
        if (name.startsWith("$zeron$witness") || name.startsWith("$zeron$default$")) {
            return "witness_class";
        }
        if (name.startsWith("$zeron$bootstrap")) return "bootstrap_support";
        if (name.equals("$this") || name.equals("val$") || name.startsWith("val$") || name.startsWith("this$")) {
            if (isSynthetic(access)) return "synthetic_helper";
        }
        if (isSynthetic(access)) return "synthetic_helper";
        if (name.startsWith("$") && !name.startsWith("$zeron$")) return "unrecognized";
        return "declared_member";
    }

    private static String classifyMethod(final String name, final int access, final BytecodeMapping.Mapping mapping) {
        if (name.startsWith("$zeron$get$") || name.startsWith("$zeron$set$")) {
            return "property_accessor";
        }
        if (name.startsWith("$zeron$lambda$read$")
                || name.startsWith("$zeron$lambda$write$")
                || name.startsWith("$zeron$lambda$call$")) {
            return "nestmate_accessor";
        }
        if (name.startsWith("$lambda$")) return "lambda_body";
        if (name.startsWith("$lambdaTemplateFactory$")
                || name.startsWith("$zeron$bootstrap$")
                || name.startsWith("$zeron$condy$")
                || name.startsWith("$zeron$shape$")) {
            return "bootstrap_support";
        }
        if (name.startsWith("$adapter$") || name.startsWith("$nullableAdapter$")) {
            return "function_shape_adapter";
        }
        if (name.startsWith("$zeron$witness$")
                || name.startsWith("$zeron$hkt$default$")
                || name.startsWith("$zeron$default$")) {
            return "witness_class";
        }
        if (name.contains("$zeron$evidence$")) return "evidence_dictionary";
        if (isBridge(access)) return "bridge_method";
        if (name.startsWith("$zeron$propertyRef")
                || name.startsWith("$zeron$propertyId")
                || name.startsWith("$zeron$callableId")
                || name.startsWith("$zeron$methodRef")
                || name.startsWith("$zeron$staticMethodRef")
                || name.startsWith("$zeron$constructorRef")
                || name.startsWith("$zeron$encode")
                || name.startsWith("$zeron$decode")
                || name.equals("$zeron$initialize")
                || name.startsWith("$zeron$init$")
                || name.equals("$zeron$effectDescriptor")) {
            return "synthetic_helper";
        }
        if (isSynthetic(access)) return "synthetic_helper";
        if (name.startsWith("$zeron$payload$") || name.startsWith("$zeron$pattern$")) {
            return "declared_member";
        }
        if (name.startsWith("$") && !name.startsWith("$zeron$")) return "unrecognized";
        if (name.startsWith("$zeron$")) return "unrecognized";
        return "declared_member";
    }

    private static boolean isSynthetic(final int access) {
        return (access & ClassFile.ACC_SYNTHETIC) != 0;
    }

    private static boolean isBridge(final int access) {
        return (access & ClassFile.ACC_BRIDGE) != 0;
    }

    private static List<String> flagNames(final int access, final String kind) {
        final List<String> names = new ArrayList<>();
        if ((access & ClassFile.ACC_PUBLIC) != 0) names.add("public");
        if ((access & ClassFile.ACC_PRIVATE) != 0) names.add("private");
        if ((access & ClassFile.ACC_PROTECTED) != 0) names.add("protected");
        if (kind.equals("class")) {
            if ((access & ClassFile.ACC_FINAL) != 0) names.add("final");
            if ((access & ClassFile.ACC_SUPER) != 0) names.add("super");
            if ((access & ClassFile.ACC_INTERFACE) != 0) names.add("interface");
            if ((access & ClassFile.ACC_ABSTRACT) != 0) names.add("abstract");
            if ((access & ClassFile.ACC_SYNTHETIC) != 0) names.add("synthetic");
            if ((access & ClassFile.ACC_ANNOTATION) != 0) names.add("annotation");
            if ((access & ClassFile.ACC_ENUM) != 0) names.add("enum");
            if ((access & ClassFile.ACC_MODULE) != 0) names.add("module");
            return List.copyOf(names);
        }
        if ((access & ClassFile.ACC_STATIC) != 0) names.add("static");
        if ((access & ClassFile.ACC_FINAL) != 0) names.add("final");
        if (kind.equals("method")) {
            if ((access & ClassFile.ACC_SYNCHRONIZED) != 0) names.add("synchronized");
            if ((access & ClassFile.ACC_BRIDGE) != 0) names.add("bridge");
            if ((access & ClassFile.ACC_VARARGS) != 0) names.add("varargs");
            if ((access & ClassFile.ACC_NATIVE) != 0) names.add("native");
            if ((access & ClassFile.ACC_ABSTRACT) != 0) names.add("abstract");
            if ((access & ClassFile.ACC_STRICT) != 0) names.add("strict");
        } else if (kind.equals("field")) {
            if ((access & ClassFile.ACC_VOLATILE) != 0) names.add("volatile");
            if ((access & ClassFile.ACC_TRANSIENT) != 0) names.add("transient");
            if ((access & ClassFile.ACC_ENUM) != 0) names.add("enum");
            if ((access & ClassFile.ACC_SYNTHETIC) != 0) names.add("synthetic");
            if ((access & ClassFile.ACC_MANDATED) != 0) names.add("mandated");
            return List.copyOf(names);
        } else {
            if ((access & ClassFile.ACC_INTERFACE) != 0) names.add("interface");
            if ((access & ClassFile.ACC_ABSTRACT) != 0) names.add("abstract");
            if ((access & ClassFile.ACC_ANNOTATION) != 0) names.add("annotation");
            if ((access & ClassFile.ACC_ENUM) != 0) names.add("enum");
        }
        if ((access & ClassFile.ACC_SYNTHETIC) != 0) names.add("synthetic");
        if ((access & ClassFile.ACC_MANDATED) != 0) names.add("mandated");
        return List.copyOf(names);
    }

    private static List<AnnotationRecord> annotations(final AttributedElement element) {
        final List<AnnotationRecord> result = new ArrayList<>();
        element.findAttribute(Attributes.runtimeVisibleAnnotations())
                .ifPresent(attribute -> attribute.annotations().stream()
                        .map(annotation -> annotationRecord(annotation, true))
                        .forEach(result::add));
        element.findAttribute(Attributes.runtimeInvisibleAnnotations())
                .ifPresent(attribute -> attribute.annotations().stream()
                        .map(annotation -> annotationRecord(annotation, false))
                        .forEach(result::add));
        return List.copyOf(result);
    }

    private static AnnotationRecord annotationRecord(final Annotation annotation, final boolean visible) {
        final List<AnnotationEntry> entries = annotation.elements().stream()
                .map(element -> new AnnotationEntry(element.name().stringValue(), annotationValueText(element.value())))
                .toList();
        return new AnnotationRecord(classDescriptorName(annotation.className().stringValue()), visible, entries);
    }

    private static String annotationValueText(final AnnotationValue value) {
        return switch (value) {
            case AnnotationValue.OfString string -> quoteText(string.stringValue());
            case AnnotationValue.OfClass clazz ->
                classDescriptorName(clazz.className().stringValue());
            case AnnotationValue.OfEnum enumeration ->
                classDescriptorName(enumeration.className().stringValue()) + "."
                        + enumeration.constantName().stringValue();
            case AnnotationValue.OfInt number -> Integer.toString(number.intValue());
            case AnnotationValue.OfLong number -> Long.toString(number.longValue()) + "L";
            case AnnotationValue.OfFloat number -> Float.toString(number.floatValue()) + "f";
            case AnnotationValue.OfDouble number -> Double.toString(number.doubleValue());
            case AnnotationValue.OfByte number -> Byte.toString(number.byteValue());
            case AnnotationValue.OfShort number -> Short.toString(number.shortValue());
            case AnnotationValue.OfChar character -> quoteText(Character.toString(character.charValue()));
            case AnnotationValue.OfBoolean bool -> Boolean.toString(bool.booleanValue());
            case AnnotationValue.OfArray array ->
                array.values().stream()
                        .map(BytecodeInspector::annotationValueText)
                        .collect(java.util.stream.Collectors.joining(", ", "[", "]"));
            case AnnotationValue.OfAnnotation nested -> "@" + annotationRecord(nested.annotation(), true);
        };
    }

    private static List<BootstrapMethodRecord> bootstrapMethods(final ClassModel model) {
        final var attribute = model.findAttribute(Attributes.bootstrapMethods()).orElse(null);
        if (attribute == null) return List.of();
        final List<BootstrapMethodRecord> result = new ArrayList<>();
        for (final var entry : attribute.bootstrapMethods()) {
            result.add(new BootstrapMethodRecord(
                    entry.bsmIndex(),
                    methodHandleText(entry),
                    entry.arguments().stream()
                            .map(argument -> constantText(argument.constantValue()))
                            .toList()));
        }
        return List.copyOf(result);
    }

    private static String methodHandleText(final BootstrapMethodEntry entry) {
        try {
            return constantText(entry.bootstrapMethod().asSymbol());
        } catch (final RuntimeException exception) {
            return constantText(entry.bootstrapMethod().constantValue());
        }
    }

    private static List<RecordComponentRecord> recordComponents(final RecordAttribute attribute) {
        final List<RecordComponentRecord> result = new ArrayList<>();
        for (final RecordComponentInfo component : attribute.components()) {
            final var signature = component
                    .findAttribute(Attributes.signature())
                    .map(value -> value.signature().stringValue())
                    .orElse(null);
            result.add(new RecordComponentRecord(
                    component.name().stringValue(),
                    component.descriptor().stringValue(),
                    signature,
                    annotations(component)));
        }
        return List.copyOf(result);
    }

    private static EnclosingRecord enclosingRecord(final EnclosingMethodAttribute attribute) {
        final var enclosingClass = attribute.enclosingClass().asInternalName().replace('/', '.');
        final var method = attribute.enclosingMethod();
        if (method.isPresent()) {
            return new EnclosingRecord(
                    enclosingClass,
                    method.get().name().stringValue(),
                    method.get().type().stringValue());
        }
        return new EnclosingRecord(enclosingClass, null, null);
    }

    private static InnerClassRecord innerClassRecord(final InnerClassInfo info) {
        return new InnerClassRecord(
                info.innerClass().asInternalName().replace('/', '.'),
                info.outerClass()
                        .map(entry -> entry.asInternalName().replace('/', '.'))
                        .orElse(null),
                info.innerName().map(Utf8Entry::stringValue).orElse(null),
                info.flagsMask(),
                flagNames(info.flagsMask(), "inner"));
    }

    private static ParameterRecord parameterRecord(final MethodParameterInfo info) {
        return new ParameterRecord(
                info.name().map(Utf8Entry::stringValue).orElse(null),
                info.flagsMask(),
                flagNames(info.flagsMask(), "parameter"));
    }

    private static InstructionRecord instructionRecord(
            final Instruction instruction, final int offset, final CodeAttribute codeAttribute) {
        final var opcode = instruction.opcode();
        final var mnemonic = opcode.name().toLowerCase(java.util.Locale.ROOT);
        final List<String> details = new ArrayList<>();
        String operand = "";
        switch (instruction) {
            case InvokeInstruction invoke -> {
                final var owner = invoke.owner().asInternalName().replace('/', '.');
                final var name = invoke.name().stringValue();
                final var descriptor = invoke.type().stringValue();
                operand = owner + "." + name + descriptor;
                details.add("owner=" + owner);
                details.add("name=" + name);
                details.add("descriptor=" + descriptor);
                details.add("interface=" + invoke.isInterface());
            }
            case InvokeDynamicInstruction dynamic -> {
                final var name = dynamic.name().stringValue();
                final var descriptor = dynamic.type().stringValue();
                final InvokeDynamicEntry entry = dynamic.invokedynamic();
                final var bsmIndex = entry.bootstrapMethodIndex();
                final var bootstrap = dynamic.bootstrapMethod();
                final var args = dynamic.bootstrapArgs();
                operand = name + descriptor + " [bsm#" + bsmIndex + " " + constantText(bootstrap) + "]";
                details.add("name=" + name);
                details.add("descriptor=" + descriptor);
                details.add("bootstrapMethod=" + constantText(bootstrap));
                details.add("bootstrapMethodIndex=" + bsmIndex);
                for (var index = 0; index < args.size(); index++) {
                    details.add("bootstrapArg" + index + "=" + constantText(args.get(index)));
                }
            }
            case FieldInstruction field -> {
                final FieldRefEntry reference = field.field();
                final var owner = reference.owner().asInternalName().replace('/', '.');
                final var name = reference.name().stringValue();
                final var descriptor = reference.type().stringValue();
                operand = owner + "." + name + ":" + descriptor;
                details.add("owner=" + owner);
                details.add("name=" + name);
                details.add("descriptor=" + descriptor);
            }
            case ConstantInstruction constant -> {
                final var value = constantText(constant.constantValue());
                operand = value;
                details.add("value=" + value);
                details.add("typeKind=" + constant.typeKind().name().toLowerCase(java.util.Locale.ROOT));
            }
            case BranchInstruction branch -> {
                final var target = labelOffset(codeAttribute, branch.target());
                operand = "-> " + target;
                details.add("target=" + target);
            }
            case LookupSwitchInstruction lookup -> {
                final var target = labelOffset(codeAttribute, lookup.defaultTarget());
                final var cases = lookup.cases().stream()
                        .map(item -> item.caseValue() + "->" + labelOffset(codeAttribute, item.target()))
                        .collect(java.util.stream.Collectors.joining(", "));
                operand = "default -> " + target + (cases.isEmpty() ? "" : " {" + cases + "}");
                details.add("defaultTarget=" + target);
            }
            case TableSwitchInstruction table -> {
                final var target = labelOffset(codeAttribute, table.defaultTarget());
                final var cases = table.cases().stream()
                        .map(item -> item.caseValue() + "->" + labelOffset(codeAttribute, item.target()))
                        .collect(java.util.stream.Collectors.joining(", "));
                operand = "default -> " + target + " {" + table.lowValue() + ".." + table.highValue() + ": " + cases
                        + "}";
                details.add("defaultTarget=" + target);
                details.add("low=" + table.lowValue());
                details.add("high=" + table.highValue());
            }
            case LoadInstruction load -> {
                operand = "slot " + load.slot();
                details.add("slot=" + load.slot());
                details.add("typeKind=" + load.typeKind().name().toLowerCase(java.util.Locale.ROOT));
            }
            case StoreInstruction store -> {
                operand = "slot " + store.slot();
                details.add("slot=" + store.slot());
                details.add("typeKind=" + store.typeKind().name().toLowerCase(java.util.Locale.ROOT));
            }
            case IncrementInstruction increment -> {
                operand = "slot " + increment.slot() + " by " + increment.constant();
                details.add("slot=" + increment.slot());
                details.add("constant=" + increment.constant());
            }
            case NewPrimitiveArrayInstruction array ->
                operand = array.typeKind().name().toLowerCase(java.util.Locale.ROOT);
            case NewReferenceArrayInstruction array -> {
                final var component = array.componentType().asInternalName().replace('/', '.');
                operand = component;
                details.add("componentType=" + component);
            }
            case TypeCheckInstruction check -> {
                final var type = check.type().asInternalName().replace('/', '.');
                operand = type;
                details.add("type=" + type);
            }
            case ConvertInstruction convert -> {
                operand = convert.fromType().name().toLowerCase(java.util.Locale.ROOT) + " -> "
                        + convert.toType().name().toLowerCase(java.util.Locale.ROOT);
            }
            case ArrayLoadInstruction array -> operand = array.typeKind().name().toLowerCase(java.util.Locale.ROOT);
            case ArrayStoreInstruction array ->
                operand = array.typeKind().name().toLowerCase(java.util.Locale.ROOT);
            case ReturnInstruction returning ->
                operand = returning.typeKind().name().toLowerCase(java.util.Locale.ROOT);
            case OperatorInstruction operator ->
                operand = operator.typeKind().name().toLowerCase(java.util.Locale.ROOT);
            case DiscontinuedInstruction.RetInstruction ret -> operand = "slot " + ret.slot();
            default -> {
                if (instruction instanceof ConstantInstruction) {
                    operand = "";
                }
            }
        }
        return new InstructionRecord(offset, mnemonic, operand, List.copyOf(details));
    }

    private static int labelOffset(final CodeAttribute codeAttribute, final Label label) {
        if (codeAttribute == null || label == null) return -1;
        try {
            return codeAttribute.labelToBci(label);
        } catch (final RuntimeException exception) {
            return -1;
        }
    }

    private static String constantText(final ConstantDesc value) {
        if (value == null) return "null";
        if (value instanceof String string) return quoteText(string);
        if (value instanceof ClassDesc clazz) return classDescriptorName(clazz.descriptorString());
        if (value instanceof MethodTypeDesc methodType) return methodType.descriptorString();
        if (value instanceof DirectMethodHandleDesc handle) {
            return handle.kind() + " "
                    + classDescriptorName(handle.owner().descriptorString()) + "."
                    + handle.methodName() + handle.lookupDescriptor();
        }
        if (value instanceof DynamicConstantDesc<?> dynamic) return dynamic.toString();
        return String.valueOf(value);
    }

    private static String classDescriptorName(final String descriptor) {
        var name = descriptor;
        if (name.startsWith("L") && name.endsWith(";")) {
            name = name.substring(1, name.length() - 1);
        }
        return name.replace('/', '.');
    }

    private static String simpleNameOf(final String binaryName) {
        final var index = binaryName.lastIndexOf('.');
        return index < 0 ? binaryName : binaryName.substring(index + 1);
    }

    private static String displayPath(final Path path) {
        return path.toString().replace('\\', '/');
    }

    private static String exceptionMessage(final Exception exception) {
        final var message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }

    private static String quoteText(final String value) {
        final var builder = new StringBuilder(value.length() + 2);
        builder.append('"');
        for (var index = 0; index < value.length(); index++) {
            final char character = value.charAt(index);
            switch (character) {
                case '\\' -> builder.append("\\\\");
                case '"' -> builder.append("\\\"");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                case '\b' -> builder.append("\\b");
                case '\f' -> builder.append("\\f");
                default -> {
                    if (character < 0x20 || character > 0x7e) {
                        builder.append(String.format("\\u%04x", (int) character));
                    } else {
                        builder.append(character);
                    }
                }
            }
        }
        builder.append('"');
        return builder.toString();
    }

    private static String renderText(final Report report) {
        final var out = new StringBuilder();
        out.append("Zeron bytecode inspector\n");
        out.append("Schema version: ").append(SCHEMA_VERSION).append('\n');
        out.append("Classification version: ").append(CLASSIFICATION_VERSION).append('\n');
        out.append("Target: ")
                .append(report.target().kind())
                .append(' ')
                .append(report.target().path())
                .append('\n');
        if (report.classFilter() != null) {
            out.append("Class filter: ").append(report.classFilter()).append('\n');
        }
        if (report.methodFilter() != null) {
            out.append("Method filter: ").append(report.methodFilter()).append('\n');
        }
        final var shownClasses =
                report.classes().stream().filter(record -> !record.hidden()).count();
        out.append("Classes: ")
                .append(shownClasses)
                .append(" shown, ")
                .append(report.hidden().classes())
                .append(" hidden\n");
        appendHiddenText(out, report.hidden());
        final var visible = report.classes().stream()
                .filter(record -> report.showHidden() || !record.hidden())
                .toList();
        if (visible.isEmpty()) {
            out.append("(no visible classes; use --show-hidden to expand hidden entries)\n");
        }
        for (final var record : visible) {
            out.append('\n');
            out.append("class ")
                    .append(record.binaryName())
                    .append(' ')
                    .append(record.flags())
                    .append(' ')
                    .append(record.classification());
            if (record.hidden()) out.append(" [hidden]");
            out.append('\n');
            out.append("  superclass: ")
                    .append(record.superclass() == null ? "(none)" : record.superclass())
                    .append('\n');
            if (record.interfaces().isEmpty()) {
                out.append("  interfaces: (none)\n");
            } else {
                out.append("  interfaces: ")
                        .append(String.join(", ", record.interfaces()))
                        .append('\n');
            }
            if (record.sourceFile() != null) {
                out.append("  source-file: ").append(record.sourceFile()).append('\n');
            }
            appendMappingText(out, "  ", record.mapping());
            if (record.signature() != null)
                out.append("  signature: ").append(record.signature()).append('\n');
            if (record.deprecated()) out.append("  deprecated: true\n");
            if (record.nestHost() != null)
                out.append("  nest-host: ").append(record.nestHost()).append('\n');
            if (!record.nestMembers().isEmpty()) {
                out.append("  nest-members: ")
                        .append(String.join(", ", record.nestMembers()))
                        .append('\n');
            }
            if (record.enclosingMethod() != null) {
                final var enclosing = record.enclosingMethod();
                out.append("  enclosing: ").append(enclosing.className());
                if (enclosing.methodName() != null) {
                    out.append('#').append(enclosing.methodName()).append(enclosing.descriptor());
                }
                out.append('\n');
            }
            for (final var inner : record.innerClasses()) {
                out.append("  inner-class: ")
                        .append(inner.innerClass())
                        .append(' ')
                        .append(inner.flags());
                if (inner.outerClass() != null) out.append(" outer=").append(inner.outerClass());
                if (inner.innerName() != null) out.append(" name=").append(inner.innerName());
                out.append('\n');
            }
            if (!record.permittedSubclasses().isEmpty()) {
                out.append("  permitted-subclasses: ")
                        .append(String.join(", ", record.permittedSubclasses()))
                        .append('\n');
            }
            for (final var annotation : record.annotations()) {
                out.append("  annotation: @")
                        .append(annotation.type())
                        .append(annotation.visible() ? "" : " [invisible]")
                        .append('\n');
            }
            if (!record.bootstrapMethods().isEmpty()) {
                out.append("  bootstrap-methods:\n");
                for (final var bootstrap : record.bootstrapMethods()) {
                    out.append("    #")
                            .append(bootstrap.index())
                            .append(' ')
                            .append(bootstrap.method())
                            .append('\n');
                    for (final var argument : bootstrap.arguments()) {
                        out.append("      ").append(argument).append('\n');
                    }
                }
            }
            for (final var component : record.recordComponents()) {
                out.append("  record-component: ")
                        .append(component.name())
                        .append(':')
                        .append(component.descriptor())
                        .append('\n');
            }
            final var visibleFields = record.fields().stream()
                    .filter(field -> report.showHidden() || !field.hidden())
                    .toList();
            if (!visibleFields.isEmpty()) {
                out.append("  fields:\n");
                for (final var field : visibleFields) {
                    out.append("    ")
                            .append(field.name())
                            .append(": ")
                            .append(field.descriptor())
                            .append(' ')
                            .append(field.flags())
                            .append(' ')
                            .append(field.classification());
                    if (field.hidden()) out.append(" [hidden]");
                    out.append('\n');
                    if (field.constantValue() != null) {
                        out.append("      constant: ")
                                .append(field.constantValue())
                                .append('\n');
                    }
                    if (field.sourceType() != null) {
                        out.append("      source-type: ")
                                .append(field.sourceType())
                                .append('\n');
                    }
                    appendMappingText(out, "      ", field.mapping());
                    appendAnnotationText(out, "      ", field.annotations());
                }
            }
            final var visibleMethods = record.methods().stream()
                    .filter(method -> report.showHidden() || !method.hidden())
                    .toList();
            if (!visibleMethods.isEmpty()) {
                out.append("  methods:\n");
                for (final var method : visibleMethods) {
                    out.append("    ")
                            .append(method.name())
                            .append(method.descriptor())
                            .append(' ')
                            .append(method.flags())
                            .append(' ')
                            .append(method.classification());
                    if (method.hidden()) out.append(" [hidden]");
                    out.append('\n');
                    if (method.sourceType() != null) {
                        out.append("      source-type: ")
                                .append(method.sourceType())
                                .append('\n');
                    }
                    appendMappingText(out, "      ", method.mapping());
                    if (!method.exceptions().isEmpty()) {
                        out.append("      exceptions: ")
                                .append(String.join(", ", method.exceptions()))
                                .append('\n');
                    }
                    if (!method.lineNumbers().isEmpty()) {
                        final var lines = method.lineNumbers().stream()
                                .map(line -> Integer.toString(line.line()))
                                .distinct()
                                .toList();
                        out.append("      lines: ")
                                .append(String.join(", ", lines))
                                .append('\n');
                    }
                    for (final var local : method.localVariables()) {
                        out.append("      local: ")
                                .append(local.slot())
                                .append(' ')
                                .append(local.name())
                                .append(':')
                                .append(local.descriptor())
                                .append(" [")
                                .append(local.startPc())
                                .append("..")
                                .append(local.endPc())
                                .append("]\n");
                    }
                    for (final var handler : method.exceptionHandlers()) {
                        out.append("      handler: ")
                                .append(handler.startPc())
                                .append("..")
                                .append(handler.endPc())
                                .append(" -> ")
                                .append(handler.handlerPc())
                                .append(handler.catchType() == null ? "" : " " + handler.catchType())
                                .append('\n');
                    }
                    appendAnnotationText(out, "      ", method.annotations());
                    if (method.instructions().isEmpty()) {
                        out.append("      instructions: (none)\n");
                    } else {
                        out.append("      instructions:\n");
                        for (final var instruction : method.instructions()) {
                            out.append("        ")
                                    .append(instruction.offset())
                                    .append(": ")
                                    .append(instruction.mnemonic());
                            if (instruction.operand() != null
                                    && !instruction.operand().isEmpty()) {
                                out.append(' ').append(instruction.operand());
                            }
                            out.append('\n');
                        }
                    }
                }
            }
        }
        return out.toString();
    }

    private static void appendHiddenText(final StringBuilder out, final HiddenSummary hidden) {
        out.append("Hidden: total=")
                .append(hidden.total())
                .append(" (classes=")
                .append(hidden.classes())
                .append(", members=")
                .append(hidden.members())
                .append(")\n");
        if (hidden.counts().isEmpty()) {
            out.append("Hidden categories: none\n");
        } else {
            out.append("Hidden categories: ");
            out.append(hidden.counts().stream()
                    .map(item -> item.category() + "=" + item.count())
                    .collect(java.util.stream.Collectors.joining(", ")));
            out.append('\n');
        }
    }

    private static void appendMappingText(
            final StringBuilder out, final String indent, final BytecodeMapping.Mapping mapping) {
        out.append(indent).append("mapping: ").append(mapping.status());
        if (!mapping.available()) {
            out.append('\n');
            return;
        }
        if (mapping.declaration() != null) out.append(' ').append(mapping.declaration());
        if (mapping.sourceUri() != null) {
            out.append(" @ ").append(mapping.sourceUri());
            if (mapping.range() != null) {
                out.append(':')
                        .append(mapping.range().startLine())
                        .append(':')
                        .append(mapping.range().startColumn());
            }
        }
        if (mapping.line() != null) out.append(" line ").append(mapping.line());
        if (mapping.origin() != null) out.append(" [").append(mapping.origin()).append(']');
        out.append('\n');
    }

    private static void appendAnnotationText(
            final StringBuilder out, final String indent, final List<AnnotationRecord> annotations) {
        for (final var annotation : annotations) {
            out.append(indent).append("@").append(annotation.type());
            if (!annotation.visible()) out.append(" [invisible]");
            if (!annotation.values().isEmpty()) {
                out.append('(')
                        .append(annotation.values().stream()
                                .map(entry -> entry.name() + "=" + entry.value())
                                .collect(java.util.stream.Collectors.joining(", ")))
                        .append(')');
            }
            out.append('\n');
        }
    }

    private static String renderJson(final Report report) {
        final var json = new JsonWriter();
        json.beginObject();
        json.field("schemaVersion", SCHEMA_VERSION);
        json.field("classificationVersion", CLASSIFICATION_VERSION);
        json.name("target")
                .beginObject()
                .field("kind", report.target().kind())
                .field("path", report.target().path())
                .endObject();
        json.name("filters")
                .beginObject()
                .field("class", report.classFilter())
                .field("method", report.methodFilter())
                .field("showHidden", report.showHidden())
                .endObject();
        final var visibleClasses = report.classes().stream()
                .filter(record -> report.showHidden() || !record.hidden())
                .toList();
        int shownFields = 0;
        int shownMethods = 0;
        for (final var record : report.classes()) {
            if (report.showHidden() || !record.hidden()) {
                for (final var field : record.fields()) {
                    if (report.showHidden() || !field.hidden()) shownFields++;
                }
                for (final var method : record.methods()) {
                    if (report.showHidden() || !method.hidden()) shownMethods++;
                }
            }
        }
        json.name("summary")
                .beginObject()
                .field("classes", report.classes().size())
                .field("shownClasses", visibleClasses.size())
                .field("hiddenClasses", report.hidden().classes())
                .field("fields", report.totalFields())
                .field("shownFields", shownFields)
                .field("hiddenFields", report.hidden().fields())
                .field("methods", report.totalMethods())
                .field("shownMethods", shownMethods)
                .field("hiddenMethods", report.hidden().methods())
                .endObject();
        json.name("hidden")
                .beginObject()
                .field("total", report.hidden().total())
                .field("classes", report.hidden().classes())
                .field("members", report.hidden().members())
                .name("counts")
                .beginArray();
        for (final var count : report.hidden().counts()) {
            json.beginObject()
                    .field("category", count.category())
                    .field("count", count.count())
                    .endObject();
        }
        json.endArray().endObject();
        json.name("classes").beginArray();
        for (final var record : visibleClasses) writeClassJson(json, record, report.showHidden());
        json.endArray();
        json.endObject();
        return json.toString();
    }

    private static void writeClassJson(final JsonWriter json, final ClassRecord record, final boolean showHidden) {
        json.beginObject();
        json.field("name", record.binaryName());
        json.field("binaryName", record.binaryName());
        json.field("internalName", record.internalName());
        json.name("flags").stringArray(record.flags());
        json.field("access", record.access());
        json.field("majorVersion", record.majorVersion());
        json.field("minorVersion", record.minorVersion());
        json.field("superclass", record.superclass());
        json.name("interfaces").stringArray(record.interfaces());
        json.field("sourceFile", record.sourceFile());
        json.field("signature", record.signature());
        json.field("deprecated", record.deprecated());
        json.field("nestHost", record.nestHost());
        json.name("nestMembers").stringArray(record.nestMembers());
        if (record.enclosingMethod() == null) {
            json.field("enclosingMethod", null);
        } else {
            json.name("enclosingMethod")
                    .beginObject()
                    .field("className", record.enclosingMethod().className())
                    .field("methodName", record.enclosingMethod().methodName())
                    .field("descriptor", record.enclosingMethod().descriptor())
                    .endObject();
        }
        json.name("innerClasses").beginArray();
        for (final var inner : record.innerClasses()) {
            json.beginObject()
                    .field("innerClass", inner.innerClass())
                    .field("outerClass", inner.outerClass())
                    .field("innerName", inner.innerName())
                    .field("access", inner.access())
                    .name("flags")
                    .stringArray(inner.flags())
                    .endObject();
        }
        json.endArray();
        json.name("permittedSubclasses").stringArray(record.permittedSubclasses());
        writeAnnotationsJson(json, "annotations", record.annotations());
        json.name("bootstrapMethods").beginArray();
        for (final var bootstrap : record.bootstrapMethods()) {
            json.beginObject()
                    .field("index", bootstrap.index())
                    .field("method", bootstrap.method())
                    .name("arguments")
                    .stringArray(bootstrap.arguments())
                    .endObject();
        }
        json.endArray();
        json.name("recordComponents").beginArray();
        for (final var component : record.recordComponents()) {
            json.beginObject()
                    .field("name", component.name())
                    .field("descriptor", component.descriptor())
                    .field("signature", component.signature());
            writeAnnotationsJson(json, "annotations", component.annotations());
            json.endObject();
        }
        json.endArray();
        json.field("classification", record.classification());
        json.field("hidden", record.hidden());
        writeMappingJson(json, record.mapping());
        json.name("fields").beginArray();
        for (final var field : record.fields()) {
            if (field.hidden() && !showHidden) continue;
            writeFieldJson(json, field);
        }
        json.endArray();
        json.name("methods").beginArray();
        for (final var method : record.methods()) {
            if (method.hidden() && !showHidden) continue;
            writeMethodJson(json, method);
        }
        json.endArray();
        json.endObject();
    }

    private static void writeFieldJson(final JsonWriter json, final FieldRecord field) {
        json.beginObject();
        json.field("name", field.name());
        json.field("descriptor", field.descriptor());
        json.name("flags").stringArray(field.flags());
        json.field("access", field.access());
        json.field("classification", field.classification());
        json.field("hidden", field.hidden());
        writeMappingJson(json, field.mapping());
        json.field("sourceType", field.sourceType());
        json.field("constantValue", field.constantValue());
        json.field("signature", field.signature());
        json.field("deprecated", field.deprecated());
        writeAnnotationsJson(json, "annotations", field.annotations());
        json.endObject();
    }

    private static void writeMethodJson(final JsonWriter json, final MethodRecord method) {
        json.beginObject();
        json.field("name", method.name());
        json.field("descriptor", method.descriptor());
        json.name("flags").stringArray(method.flags());
        json.field("access", method.access());
        json.field("classification", method.classification());
        json.field("hidden", method.hidden());
        writeMappingJson(json, method.mapping());
        json.field("sourceType", method.sourceType());
        json.field("signature", method.signature());
        json.field("deprecated", method.deprecated());
        writeAnnotationsJson(json, "annotations", method.annotations());
        json.name("exceptions").stringArray(method.exceptions());
        json.name("parameters").beginArray();
        for (final var parameter : method.parameters()) {
            json.beginObject()
                    .field("name", parameter.name())
                    .field("access", parameter.access())
                    .name("flags")
                    .stringArray(parameter.flags())
                    .endObject();
        }
        json.endArray();
        json.field("defaultValue", method.defaultValue());
        json.field("maxStack", method.maxStack());
        json.field("maxLocals", method.maxLocals());
        json.field("codeLength", method.codeLength());
        json.name("instructions").beginArray();
        for (final var instruction : method.instructions()) {
            json.beginObject()
                    .field("offset", instruction.offset())
                    .field("mnemonic", instruction.mnemonic())
                    .field("operand", instruction.operand());
            json.name("details").stringArray(instruction.details());
            json.endObject();
        }
        json.endArray();
        json.name("lineNumbers").beginArray();
        for (final var line : method.lineNumbers()) {
            json.beginObject()
                    .field("startPc", line.startPc())
                    .field("line", line.line())
                    .endObject();
        }
        json.endArray();
        json.name("localVariables").beginArray();
        for (final var local : method.localVariables()) {
            json.beginObject()
                    .field("startPc", local.startPc())
                    .field("endPc", local.endPc())
                    .field("length", local.length())
                    .field("slot", local.slot())
                    .field("name", local.name())
                    .field("descriptor", local.descriptor())
                    .field("signature", local.signature())
                    .endObject();
        }
        json.endArray();
        json.name("exceptionHandlers").beginArray();
        for (final var handler : method.exceptionHandlers()) {
            json.beginObject()
                    .field("startPc", handler.startPc())
                    .field("endPc", handler.endPc())
                    .field("handlerPc", handler.handlerPc())
                    .field("catchType", handler.catchType())
                    .endObject();
        }
        json.endArray();
        json.endObject();
    }

    private static void writeAnnotationsJson(
            final JsonWriter json, final String name, final List<AnnotationRecord> annotations) {
        json.name(name).beginArray();
        for (final var annotation : annotations) {
            json.beginObject().field("type", annotation.type()).field("visible", annotation.visible());
            json.name("values").beginArray();
            for (final var value : annotation.values()) {
                json.beginObject()
                        .field("name", value.name())
                        .field("value", value.value())
                        .endObject();
            }
            json.endArray();
            json.endObject();
        }
        json.endArray();
    }

    private static void writeMappingJson(final JsonWriter json, final BytecodeMapping.Mapping mapping) {
        json.name("mapping").beginObject();
        json.field("status", mapping.status());
        json.field("detail", mapping.detail());
        json.field("available", mapping.available());
        json.field("declaration", mapping.declaration());
        json.field("sourceUri", mapping.sourceUri());
        if (mapping.range() == null) {
            json.field("range", null);
        } else {
            final var range = mapping.range();
            json.name("range").beginObject();
            json.name("start")
                    .beginObject()
                    .field("line", range.startLine())
                    .field("column", range.startColumn())
                    .field("offset", range.startOffset())
                    .endObject();
            json.name("end")
                    .beginObject()
                    .field("line", range.endLine())
                    .field("column", range.endColumn())
                    .field("offset", range.endOffset())
                    .endObject();
            json.endObject();
        }
        json.field("line", mapping.line());
        json.field("origin", mapping.origin());
        json.field("sourceType", mapping.sourceType());
        json.endObject();
    }

    private record ClassSource(String label, byte[] bytes) {}

    private record TargetInfo(String kind, String path) {}

    private record HiddenCount(String category, int count) {}

    private record HiddenSummary(
            int total, int classes, int members, int fields, int methods, List<HiddenCount> counts) {}

    private record EnclosingRecord(String className, String methodName, String descriptor) {}

    private record InnerClassRecord(
            String innerClass, String outerClass, String innerName, int access, List<String> flags) {}

    private record ParameterRecord(String name, int access, List<String> flags) {}

    private record RecordComponentRecord(
            String name, String descriptor, String signature, List<AnnotationRecord> annotations) {}

    private record AnnotationEntry(String name, String value) {}

    private record AnnotationRecord(String type, boolean visible, List<AnnotationEntry> values) {
        @Override
        public String toString() {
            return "@" + type + values;
        }
    }

    private record BootstrapMethodRecord(int index, String method, List<String> arguments) {}

    private record InstructionRecord(int offset, String mnemonic, String operand, List<String> details) {}

    private record LineNumberRecord(int startPc, int line) {}

    private record LocalVariableRecord(
            int startPc, int endPc, int length, int slot, String name, String descriptor, String signature) {}

    private record ExceptionHandlerRecord(int startPc, int endPc, int handlerPc, String catchType) {}

    private record FieldRecord(
            String name,
            String descriptor,
            int access,
            List<String> flags,
            String classification,
            boolean hidden,
            BytecodeMapping.Mapping mapping,
            String sourceType,
            String constantValue,
            String signature,
            boolean deprecated,
            List<AnnotationRecord> annotations) {}

    private record MethodRecord(
            String name,
            String descriptor,
            int access,
            List<String> flags,
            String classification,
            boolean hidden,
            BytecodeMapping.Mapping mapping,
            String sourceType,
            String signature,
            boolean deprecated,
            List<AnnotationRecord> annotations,
            List<String> exceptions,
            List<ParameterRecord> parameters,
            String defaultValue,
            List<InstructionRecord> instructions,
            List<LineNumberRecord> lineNumbers,
            List<LocalVariableRecord> localVariables,
            List<ExceptionHandlerRecord> exceptionHandlers,
            Integer maxStack,
            Integer maxLocals,
            Integer codeLength) {}

    private record ClassRecord(
            String binaryName,
            String internalName,
            int access,
            List<String> flags,
            int majorVersion,
            int minorVersion,
            String superclass,
            List<String> interfaces,
            String sourceFile,
            String signature,
            boolean deprecated,
            String nestHost,
            List<String> nestMembers,
            EnclosingRecord enclosingMethod,
            List<InnerClassRecord> innerClasses,
            List<String> permittedSubclasses,
            List<AnnotationRecord> annotations,
            List<BootstrapMethodRecord> bootstrapMethods,
            List<RecordComponentRecord> recordComponents,
            String classification,
            boolean hidden,
            BytecodeMapping.Mapping mapping,
            List<FieldRecord> fields,
            List<MethodRecord> methods) {
        ClassRecord withMethods(final List<MethodRecord> newMethods) {
            return new ClassRecord(
                    binaryName,
                    internalName,
                    access,
                    flags,
                    majorVersion,
                    minorVersion,
                    superclass,
                    interfaces,
                    sourceFile,
                    signature,
                    deprecated,
                    nestHost,
                    nestMembers,
                    enclosingMethod,
                    innerClasses,
                    permittedSubclasses,
                    annotations,
                    bootstrapMethods,
                    recordComponents,
                    classification,
                    hidden,
                    mapping,
                    fields,
                    List.copyOf(newMethods));
        }
    }

    private record Report(
            TargetInfo target,
            String classFilter,
            String methodFilter,
            boolean showHidden,
            int totalClasses,
            int shownClasses,
            int totalFields,
            int totalMethods,
            HiddenSummary hidden,
            List<ClassRecord> classes) {}

    private static final class JsonWriter {
        private final StringBuilder out = new StringBuilder();
        private final List<boolean[]> stack = new ArrayList<>();
        private boolean afterName;

        JsonWriter beginObject() {
            beforeValue();
            out.append('{');
            stack.add(new boolean[] {true, true});
            return this;
        }

        JsonWriter endObject() {
            final var state = stack.removeLast();
            if (!state[1]) out.append('\n').append(indent(stack.size()));
            out.append('}');
            return this;
        }

        JsonWriter beginArray() {
            beforeValue();
            out.append('[');
            stack.add(new boolean[] {false, true});
            return this;
        }

        JsonWriter endArray() {
            final var state = stack.removeLast();
            if (!state[1]) out.append('\n').append(indent(stack.size()));
            out.append(']');
            return this;
        }

        JsonWriter name(final String name) {
            final var state = stack.getLast();
            if (!state[1]) out.append(',');
            state[1] = false;
            out.append('\n')
                    .append(indent(stack.size()))
                    .append(quoteText(name))
                    .append(": ");
            afterName = true;
            return this;
        }

        JsonWriter field(final String name, final Object value) {
            name(name);
            afterName = false;
            writeValue(value);
            return this;
        }

        JsonWriter stringArray(final List<String> values) {
            beginArray();
            for (final var value : values) {
                beforeValue();
                writeValue(value);
            }
            return endArray();
        }

        private void beforeValue() {
            if (afterName) {
                afterName = false;
                return;
            }
            if (stack.isEmpty()) return;
            final var state = stack.getLast();
            if (!state[1]) out.append(',');
            state[1] = false;
            out.append('\n').append(indent(stack.size()));
        }

        private void writeValue(final Object value) {
            if (value == null) {
                out.append("null");
            } else if (value instanceof Boolean || value instanceof Number) {
                out.append(value);
            } else {
                out.append(quoteText(String.valueOf(value)));
            }
        }

        private static String indent(final int level) {
            return "  ".repeat(Math.max(0, level));
        }

        @Override
        public String toString() {
            return out.toString();
        }
    }
}
