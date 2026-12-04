package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.ByteDescriptor;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Derived deep immutability, the single eligibility query for type-intrinsic flow facts
/// (ZEP-0195) and the `admits immutable` admissibility marker (ZEP-0196).
///
/// <p>The classification is derived from declarations, never asserted by a caller. A recursive
/// declaration is assumed immutable while it is being classified, which is the greatest fixpoint of
/// the monotone conjunction of the rules. Unknown types — imported host types, open contracts, and
/// types without library metadata — are conservatively not immutable.
///
/// <p>For separate compilation, a type whose definition lives in another library is represented as
/// an <em>external requirement</em> rather than a flattened result. The consumer evaluates that edge
/// against the dependency's current pinned fact, so upgrading the dependency cannot leave a stale
/// "immutable" assertion behind.
final class TypeImmutability {
    enum State { IMMUTABLE, NOT_IMMUTABLE, CONDITIONAL }

    /// One obligation of a conditional fact: either a declaration parameter must be immutable, or a
    /// type defined outside the declaring library must be immutable.
    record Requirement(TypeParameterDescriptor parameter, TypeDescriptor externalType) {
        Requirement {
            if ((parameter == null) == (externalType == null)) {
                throw new IllegalArgumentException("A requirement names exactly one obligation.");
            }
        }

        static Requirement parameter(final TypeParameterDescriptor parameter) {
            return new Requirement(parameter, null);
        }

        static Requirement external(final TypeDescriptor type) {
            return new Requirement(null, type);
        }
    }

    /// A tri-state classification. `requirements` lists the obligations for a conditional type; it
    /// is empty for the other states.
    record Result(State state, List<Requirement> requirements) {
        static final Result IMMUTABLE = new Result(State.IMMUTABLE, List.of());
        static final Result NOT_IMMUTABLE = new Result(State.NOT_IMMUTABLE, List.of());

        Result {
            requirements = List.copyOf(requirements);
        }

        static Result conditional(final List<Requirement> requirements) {
            return requirements.isEmpty() ? IMMUTABLE : new Result(State.CONDITIONAL, requirements);
        }

        boolean isImmutable() {
            return state == State.IMMUTABLE;
        }

        boolean isNotImmutable() {
            return state == State.NOT_IMMUTABLE;
        }

        /// Conjunction of two obligations.
        Result and(final Result other) {
            if (isNotImmutable() || other.isNotImmutable()) return NOT_IMMUTABLE;
            if (other.requirements.isEmpty()) return this;
            if (requirements.isEmpty()) return other;
            final var merged = new LinkedHashSet<Requirement>(requirements);
            merged.addAll(other.requirements);
            return conditional(List.copyOf(merged));
        }
    }

    /// The declarations and pinned facts a classification runs against. Library facts take
    /// precedence over reconstructed declarations so a consumer never re-derives a library type.
    record Environment(Map<String, Stmt.ClassDecl> classes,
                       Map<String, Stmt.ContractDecl> contracts,
                       Map<String, Stmt.SumDecl> sums,
                       Map<String, Stmt.ProductDecl> products,
                       Map<String, Stmt.NewtypeDecl> newtypes,
                       Map<String, ZeronLibraryIndex.ImmutabilityFactExport> pinned,
                       Set<String> libraryTypes) {
        Environment {
            pinned = Map.copyOf(pinned);
            libraryTypes = Set.copyOf(libraryTypes);
        }

        static Environment of(final ResolutionContext context) {
            return new Environment(context.classes, context.contracts, context.sums,
                    context.products, context.newtypes, context.libraryImmutabilityFacts,
                    context.libraryTypes);
        }

        static Environment of(final ResolutionResult resolution,
                              final Map<String, ZeronLibraryIndex.ImmutabilityFactExport> pinned,
                              final Set<String> libraryTypes) {
            return new Environment(resolution.classes(), resolution.contracts(), resolution.sums(),
                    resolution.products(), resolution.newtypes(), pinned, libraryTypes);
        }
    }

    private TypeImmutability() {}

    /// Whether a value of this declared type can never be mutated after construction, including
    /// through aliases the compiler cannot see.
    static boolean isImmutable(final ResolutionContext context, final TypeDescriptor type) {
        return classify(context, type).isImmutable();
    }

    static Result classify(final ResolutionContext context, final TypeDescriptor type) {
        return classify(Environment.of(context), type);
    }

    static Result classify(final Environment environment, final TypeDescriptor type) {
        final var raw = raw(environment, type, new ArrayList<>(), false);
        return resolveExternals(environment, raw, new ArrayList<>());
    }

    /// The pinned fact for a declaration defined in this compilation. Cross-library references stay
    /// as external requirements instead of being flattened.
    static ZeronLibraryIndex.ImmutabilityFactExport exportFact(final Environment environment,
                                                               final String qualifiedName) {
        // Imported library declarations can be re-exported by a consumer's index. Their fact is
        // owned by the library that defines them; exporting a self-referential edge here would make
        // a later consumer trust a stale entry.
        if (environment.libraryTypes().contains(qualifiedName)) return null;
        if (!isNominalDeclaration(environment, qualifiedName)) return null;
        final var result = raw(environment, new NominalDescriptor(qualifiedName),
                new ArrayList<>(), true);
        final var declared = declaredTypeParameters(environment, qualifiedName);
        return switch (result.state()) {
            case IMMUTABLE -> ZeronLibraryIndex.ImmutabilityFactExport.IMMUTABLE;
            case NOT_IMMUTABLE -> ZeronLibraryIndex.ImmutabilityFactExport.NOT_IMMUTABLE;
            case CONDITIONAL -> {
                final var requirements = new ArrayList<ZeronLibraryIndex.ImmutabilityRequirementExport>();
                var valid = true;
                for (final var requirement : result.requirements()) {
                    if (requirement.parameter() != null) {
                        final var index = declared.indexOf(requirement.parameter());
                        if (index < 0) {
                            valid = false;
                            break;
                        }
                        requirements.add(new ZeronLibraryIndex.ParameterRequirementExport(index));
                    } else {
                        requirements.add(new ZeronLibraryIndex.ExternalRequirementExport(
                                requirement.externalType()));
                    }
                }
                if (!valid) yield null;
                yield ZeronLibraryIndex.ImmutabilityFactExport.conditional(requirements);
            }
        };
    }

    private static boolean isNominalDeclaration(final Environment environment, final String name) {
        return environment.classes().containsKey(name)
                || environment.contracts().containsKey(name)
                || environment.sums().containsKey(name)
                || environment.products().containsKey(name)
                || environment.newtypes().containsKey(name);
    }

    private static List<TypeParameterDescriptor> declaredTypeParameters(
            final Environment environment, final String name) {
        final var clazz = environment.classes().get(name);
        if (clazz != null) return clazz.typeParameters();
        final var contract = environment.contracts().get(name);
        if (contract != null) return contract.typeParameters();
        final var sum = environment.sums().get(name);
        if (sum != null) return sum.typeParameters();
        final var product = environment.products().get(name);
        if (product != null) return product.typeParameters();
        final var newtype = environment.newtypes().get(name);
        if (newtype != null) return newtype.typeParameters();
        return List.of();
    }

    private static Result raw(final Environment environment, final TypeDescriptor type,
                              final List<String> visiting, final boolean pinExternals) {
        return switch (type) {
            case null -> Result.NOT_IMMUTABLE;
            case UnitDescriptor ignored -> Result.IMMUTABLE;
            case BooleanDescriptor ignored -> Result.IMMUTABLE;
            case CharDescriptor ignored -> Result.IMMUTABLE;
            case ByteDescriptor ignored -> Result.IMMUTABLE;
            case IntDescriptor ignored -> Result.IMMUTABLE;
            case LongDescriptor ignored -> Result.IMMUTABLE;
            case FloatDescriptor ignored -> Result.IMMUTABLE;
            case StringDescriptor ignored -> Result.IMMUTABLE;
            case NullDescriptor ignored -> Result.IMMUTABLE;
            case ArrayDescriptor ignored -> Result.NOT_IMMUTABLE;
            case ByteArrayDescriptor ignored -> Result.NOT_IMMUTABLE;
            case ReferenceDescriptor ignored -> Result.NOT_IMMUTABLE;
            case FunctionDescriptor ignored -> Result.NOT_IMMUTABLE;
            case NullableDescriptor nullable -> raw(environment, nullable.baseType(), visiting,
                    pinExternals);
            case TypeParameterDescriptor parameter ->
                    parameter.isEffectKind() || parameter.isEffectRowKind()
                            ? Result.IMMUTABLE
                            : Result.conditional(List.of(Requirement.parameter(parameter)));
            case GenericDescriptor generic ->
                    classifyGeneric(environment, generic, visiting, pinExternals);
            case NominalDescriptor nominal ->
                    classifyNominal(environment, nominal, visiting, pinExternals);
            default -> Result.NOT_IMMUTABLE;
        };
    }

    /// Evaluates the external requirements left by a non-pinned classification. Every external
    /// type resolves through the dependency's pinned fact, which may in turn add requirements.
    private static Result resolveExternals(final Environment environment, final Result result,
                                           final List<String> visiting) {
        if (result.state() != State.CONDITIONAL) return result;
        var resolved = Result.IMMUTABLE;
        for (final var requirement : result.requirements()) {
            if (requirement.parameter() != null) {
                resolved = resolved.and(Result.conditional(List.of(requirement)));
            } else {
                resolved = resolved.and(resolveExternals(environment,
                        raw(environment, requirement.externalType(), visiting, false), visiting));
            }
        }
        return resolved;
    }

    private static Result classifyGeneric(final Environment environment,
                                          final GenericDescriptor generic,
                                          final List<String> visiting,
                                          final boolean pinExternals) {
        final var name = generic.baseType().name();
        if (environment.libraryTypes().contains(name)) {
            if (pinExternals) {
                return Result.conditional(List.of(Requirement.external(generic)));
            }
            final var pinned = environment.pinned().get(name);
            if (pinned == null) return Result.NOT_IMMUTABLE;
            return evaluatePinned(environment, name, pinned, generic.typeParameters(), visiting);
        }
        final var base = classifyNominal(environment, generic.baseType(), visiting, pinExternals);
        if (base.isNotImmutable()) return base;
        if (base.requirements().isEmpty()) return base;
        final var declared = declaredTypeParameters(environment, name);
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < declared.size() && i < generic.typeParameters().size(); i++) {
            substitutions.put(declared.get(i), generic.typeParameters().get(i));
        }
        var result = Result.IMMUTABLE;
        for (final var requirement : base.requirements()) {
            if (requirement.parameter() != null) {
                final var index = declared.indexOf(requirement.parameter());
                if (index < 0 || index >= generic.typeParameters().size()) {
                    return Result.NOT_IMMUTABLE;
                }
                result = result.and(raw(environment, generic.typeParameters().get(index), visiting,
                        pinExternals));
            } else {
                final var external = TypeSubstitution.substitute(requirement.externalType(),
                        substitutions);
                result = result.and(raw(environment, external, visiting, pinExternals));
            }
        }
        return result;
    }

    private static Result classifyNominal(final Environment environment,
                                          final NominalDescriptor nominal,
                                          final List<String> visiting,
                                          final boolean pinExternals) {
        final var name = nominal.name();
        if (environment.libraryTypes().contains(name)) {
            if (pinExternals) {
                return Result.conditional(List.of(Requirement.external(new NominalDescriptor(name))));
            }
            final var pinned = environment.pinned().get(name);
            if (pinned == null) return Result.NOT_IMMUTABLE;
            return evaluatePinned(environment, name, pinned, null, visiting);
        }
        if (visiting.contains(name)) return Result.IMMUTABLE;
        visiting.add(name);
        try {
            final var clazz = environment.classes().get(name);
            if (clazz != null) return classifyClass(environment, clazz, visiting, pinExternals);
            final var contract = environment.contracts().get(name);
            if (contract != null) return classifyContract(environment, contract, visiting, pinExternals);
            final var newtype = environment.newtypes().get(name);
            if (newtype != null) {
                return raw(environment, newtype.underlyingType(), visiting, pinExternals);
            }
            final var product = environment.products().get(name);
            if (product != null) {
                var result = Result.IMMUTABLE;
                for (final var component : product.components()) {
                    result = result.and(raw(environment, component.type(), visiting, pinExternals));
                }
                return result;
            }
            final var sum = environment.sums().get(name);
            if (sum != null) {
                var result = Result.IMMUTABLE;
                for (final var sumCase : sum.cases()) {
                    for (final var payload : sumCase.payloads()) {
                        result = result.and(raw(environment, payload.type(), visiting, pinExternals));
                    }
                }
                return result;
            }
            return pinExternals
                    ? Result.conditional(List.of(Requirement.external(nominal)))
                    : Result.NOT_IMMUTABLE;
        } finally {
            visiting.remove(name);
        }
    }

    /// Evaluates a pinned fact for a library type. A missing applied argument makes the fact
    /// conditional on the declaration parameter; an applied argument is classified directly.
    private static Result evaluatePinned(final Environment environment, final String name,
                                         final ZeronLibraryIndex.ImmutabilityFactExport fact,
                                         final List<TypeDescriptor> arguments,
                                         final List<String> visiting) {
        if (fact.state() == ZeronLibraryIndex.ImmutabilityState.IMMUTABLE) return Result.IMMUTABLE;
        if (fact.state() == ZeronLibraryIndex.ImmutabilityState.NOT_IMMUTABLE) {
            return Result.NOT_IMMUTABLE;
        }
        if (visiting.contains(name)) return Result.IMMUTABLE;
        visiting.add(name);
        try {
            final var declared = declaredTypeParameters(environment, name);
            var result = Result.IMMUTABLE;
            for (final var requirement : fact.requirements()) {
                if (requirement instanceof ZeronLibraryIndex.ParameterRequirementExport parameter) {
                    if (arguments == null) {
                        if (parameter.index() >= declared.size()) return Result.NOT_IMMUTABLE;
                        result = result.and(Result.conditional(List.of(
                                Requirement.parameter(declared.get(parameter.index())))));
                    } else {
                        if (parameter.index() >= arguments.size()) return Result.NOT_IMMUTABLE;
                        result = result.and(raw(environment, arguments.get(parameter.index()),
                                visiting, false));
                    }
                } else {
                    var external = ((ZeronLibraryIndex.ExternalRequirementExport) requirement).type();
                    if (arguments != null) external = substitute(external, declared, arguments);
                    result = result.and(raw(environment, external, visiting, false));
                }
            }
            return result;
        } finally {
            visiting.remove(name);
        }
    }

    private static TypeDescriptor substitute(final TypeDescriptor type,
                                             final List<TypeParameterDescriptor> declared,
                                             final List<TypeDescriptor> arguments) {
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < declared.size() && i < arguments.size(); i++) {
            substitutions.put(declared.get(i), arguments.get(i));
        }
        return TypeSubstitution.substitute(type, substitutions);
    }

    private static Result classifyClass(final Environment environment,
                                        final Stmt.ClassDecl declaration,
                                        final List<String> visiting,
                                        final boolean pinExternals) {
        var result = Result.IMMUTABLE;
        for (final var method : declaration.methods()) {
            if (method.isMutating()) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(method.typeDescriptor().returnType())) return Result.NOT_IMMUTABLE;
        }
        for (final var property : declaration.properties()) {
            if (property.isMutating() || property.setterBody() != null) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(property.type())) return Result.NOT_IMMUTABLE;
        }
        // The construction window needs no separate walk: a constructor receiver is a read-only
        // view, so no `&this` alias can be produced or stored before construction completes.
        for (final var field : declaration.fields()) {
            result = result.and(raw(environment, field.type(), visiting, pinExternals));
        }
        for (final var component : declaration.dataComponents()) {
            result = result.and(raw(environment, component.type(), visiting, pinExternals));
        }
        return result;
    }

    private static Result classifyContract(final Environment environment,
                                           final Stmt.ContractDecl declaration,
                                           final List<String> visiting,
                                           final boolean pinExternals) {
        if (!declaration.isSealed()) return Result.NOT_IMMUTABLE;
        for (final var method : declaration.methods()) {
            if (method.isMutating()) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(method.typeDescriptor().returnType())) return Result.NOT_IMMUTABLE;
        }
        for (final var property : declaration.properties()) {
            if (property.isMutating()) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(property.type())) return Result.NOT_IMMUTABLE;
        }
        var result = Result.IMMUTABLE;
        for (final var required : declaration.requiredContracts()) {
            result = result.and(classifyNominal(environment,
                    new NominalDescriptor(required.name().lexeme()), visiting, pinExternals));
        }
        for (final var permitted : declaration.permittedClasses()) {
            result = result.and(classifyNominal(environment,
                    new NominalDescriptor(permitted.name().lexeme()), visiting, pinExternals));
        }
        return result;
    }

    /// A short explanation of why `type` failed derivation, used by the `admits immutable`
    /// diagnostic. Returns {@code null} when the type is immutable or the reason is not localizable.
    static String describeRefutation(final ResolutionContext context, final TypeDescriptor type) {
        return describeRefutation(Environment.of(context), type);
    }

    private static String describeRefutation(final Environment environment,
                                             final TypeDescriptor type) {
        var base = type;
        while (true) {
            if (base instanceof NullableDescriptor nullable) {
                base = nullable.baseType();
                continue;
            }
            if (base instanceof ReferenceDescriptor reference) {
                base = reference.baseType();
                break;
            }
            break;
        }
        if (type instanceof ReferenceDescriptor) {
            return "a mutable reference view is never deeply immutable";
        }
        return switch (base) {
            case ArrayDescriptor ignored -> "an array exposes mutable slots through aliases";
            case ByteArrayDescriptor ignored -> "a byte array exposes mutable slots through aliases";
            case FunctionDescriptor ignored -> "a function value may capture mutable state";
            case TypeParameterDescriptor parameter -> "type parameter '" + parameter.name()
                    + "' is only immutable when its argument is";
            case GenericDescriptor generic -> describeGenericRefutation(environment, generic);
            case NominalDescriptor nominal -> describeNominalRefutation(environment, nominal.name());
            default -> null;
        };
    }

    private static String describeGenericRefutation(final Environment environment,
                                                    final GenericDescriptor generic) {
        final var name = generic.baseType().name();
        final var declared = declaredTypeParameters(environment, name);
        final var base = classifyNominal(environment, generic.baseType(), new ArrayList<>(), false);
        if (base.isNotImmutable()) return describeNominalRefutation(environment, name);
        for (final var requirement : base.requirements()) {
            if (requirement.parameter() != null) {
                final var index = declared.indexOf(requirement.parameter());
                if (index < 0 || index >= generic.typeParameters().size()) {
                    return "the applied type has no matching argument for type parameter '"
                            + requirement.parameter().name() + "'";
                }
                final var argument = generic.typeParameters().get(index);
                if (!classify(environment, argument).isImmutable()) {
                    return "type argument '" + TypeFormatter.format(argument)
                            + "' is not deeply immutable";
                }
            } else if (!classify(environment, requirement.externalType()).isImmutable()) {
                return "type '" + TypeFormatter.format(requirement.externalType())
                        + "' is not deeply immutable";
            }
        }
        return null;
    }

    private static String describeNominalRefutation(final Environment environment,
                                                    final String name) {
        if (environment.libraryTypes().contains(name)) {
            return environment.pinned().containsKey(name)
                    ? "type '" + name
                            + "' is not deeply immutable according to its library metadata"
                    : "type '" + name + "' has no verified deep-immutability metadata";
        }
        final var clazz = environment.classes().get(name);
        if (clazz != null) {
            for (final var method : clazz.methods()) {
                if (method.isMutating()) return "member '" + method.name().lexeme() + "' is mutating";
                if (exposesMutableView(method.typeDescriptor().returnType())) {
                    return "member '" + method.name().lexeme() + "' exposes a mutable view";
                }
            }
            for (final var property : clazz.properties()) {
                if (property.isMutating() || property.setterBody() != null) {
                    return "property '" + property.name().lexeme() + "' is writable";
                }
                if (exposesMutableView(property.type())) {
                    return "property '" + property.name().lexeme() + "' exposes a mutable view";
                }
            }
            for (final var field : clazz.fields()) {
                if (!classify(environment, field.type()).isImmutable()) {
                    return "field '" + field.name().lexeme() + "' has type '"
                            + TypeFormatter.format(field.type()) + "', which is not deeply immutable";
                }
            }
            for (final var component : clazz.dataComponents()) {
                if (!classify(environment, component.type()).isImmutable()) {
                    return "component '" + component.name().lexeme() + "' is not deeply immutable";
                }
            }
            return "the class declares no immutable construction";
        }
        final var contract = environment.contracts().get(name);
        if (contract != null) {
            return contract.isSealed()
                    ? "the sealed contract has an implementation that is not deeply immutable"
                    : "an open contract may have implementations outside the current compilation";
        }
        if (environment.newtypes().containsKey(name)) {
            return "a newtype component is not deeply immutable";
        }
        if (environment.products().containsKey(name)) {
            return "a product component is not deeply immutable";
        }
        if (environment.sums().containsKey(name)) {
            return "a sum payload is not deeply immutable";
        }
        return "type '" + name + "' has no verified deep-immutability metadata";
    }

    /// Whether a declared result type can hand out mutable state. Any `&` disqualifies, including a
    /// `&` nested inside a container, because the alias is still reachable through the result.
    static boolean exposesMutableView(final TypeDescriptor type) {
        return switch (type) {
            case null -> false;
            case ReferenceDescriptor ignored -> true;
            case NullableDescriptor nullable -> exposesMutableView(nullable.baseType());
            case ArrayDescriptor array -> exposesMutableView(array.elementType());
            case GenericDescriptor generic -> generic.typeParameters().stream()
                    .anyMatch(TypeImmutability::exposesMutableView);
            case FunctionDescriptor function -> exposesMutableView(function.returnType())
                    || function.parameters().stream().anyMatch(TypeImmutability::exposesMutableView);
            default -> false;
        };
    }
}
