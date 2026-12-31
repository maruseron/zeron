package com.maruseron.zeron.analize;

import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.WitnessBinder;
import com.maruseron.zeron.domain.WitnessReference;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// ZEP-0232 source-level witness indexes. The support code normalizes applied witness references
/// against the declaration's binders and validates each reference. Runtime evidence selection and
/// emission stay on the existing bound machinery.
final class WitnessSupport {
    private WitnessSupport() {}

    /// Binds witness variables from a generic function's formal parameter type to the witness
    /// indexes carried by the concrete argument type. The first binding for a variable wins so a
    /// later argument with a different witness fails ordinary type compatibility.
    static void bindArgumentWitnesses(
            final TypeDescriptor formal,
            final TypeDescriptor actual,
            final Map<TypeParameterDescriptor, List<WitnessReference>> witnessIndexes) {
        final var left = unwrap(formal);
        final var right = unwrap(actual);
        if (left instanceof GenericDescriptor leftGeneric
                && right instanceof GenericDescriptor rightGeneric
                && leftGeneric.baseType().name().equals(rightGeneric.baseType().name())) {
            final var count = Math.min(
                    leftGeneric.typeParameters().size(),
                    rightGeneric.typeParameters().size());
            for (int index = 0; index < count; index++) {
                bindArgumentWitnesses(
                        leftGeneric.typeParameters().get(index),
                        rightGeneric.typeParameters().get(index),
                        witnessIndexes);
            }
            for (int index = 0; index < count; index++) {
                final var formals = leftGeneric.witnessesFor(index);
                final var actuals = rightGeneric.witnessesFor(index);
                for (int binderIndex = 0; binderIndex < formals.size(); binderIndex++) {
                    final var formalWitness = formals.get(binderIndex);
                    if (formalWitness.kind() != WitnessReference.Kind.VARIABLE) continue;
                    if (binderIndex >= actuals.size()) continue;
                    final var actualWitness = actuals.get(binderIndex);
                    if (!actualWitness.isResolved()) continue;
                    final var owner = formalWitness.variableOwner();
                    if (owner == null) continue;
                    final var bindings = witnessIndexes.computeIfAbsent(
                            owner,
                            ignored -> new ArrayList<>(java.util.Collections.nCopies(
                                    owner.witnessBinders().size(), (WitnessReference) null)));
                    while (bindings.size() < owner.witnessBinders().size()) bindings.add(null);
                    if (binderIndex < bindings.size() && bindings.get(binderIndex) == null) {
                        bindings.set(binderIndex, actualWitness);
                    }
                }
            }
        }
    }

    private static TypeDescriptor unwrap(final TypeDescriptor type) {
        var current = type;
        while (current instanceof ReferenceDescriptor reference) current = reference.baseType();
        return current;
    }

    static boolean isBinderBound(final TypeParameterDescriptor parameter, final int boundIndex) {
        for (final var binder : parameter.witnessBinders()) {
            if (binder.boundIndex() == boundIndex) return true;
        }
        return false;
    }

    static Map<TypeParameterDescriptor, List<WitnessReference>> byParameter(
            final List<TypeParameterDescriptor> parameters, final List<List<WitnessReference>> witnessArguments) {
        if (parameters.isEmpty() || witnessArguments == null || witnessArguments.isEmpty()) return Map.of();
        final var result = new LinkedHashMap<TypeParameterDescriptor, List<WitnessReference>>();
        for (int index = 0; index < parameters.size(); index++) {
            if (index >= witnessArguments.size()) break;
            final var witnesses = witnessArguments.get(index);
            if (!witnesses.isEmpty()) result.put(parameters.get(index), witnesses);
        }
        return result;
    }

    static List<List<WitnessReference>> resolveApplication(
            final ResolutionContext context,
            final String declarationName,
            final List<TypeParameterDescriptor> parameters,
            final List<TypeDescriptor> arguments,
            final List<List<WitnessReference>> rawWitnesses,
            Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where) {
        if (substitutions == null) substitutions = Map.of();
        final var substitutionMap = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>(substitutions);
        if (substitutionMap.isEmpty() && arguments != null) {
            for (int index = 0; index < parameters.size() && index < arguments.size(); index++) {
                substitutionMap.put(parameters.get(index), arguments.get(index));
            }
        }
        final var resolved = new ArrayList<List<WitnessReference>>(parameters.size());
        for (int position = 0; position < parameters.size(); position++) {
            final var parameter = parameters.get(position);
            final var binders = parameter.witnessBinders();
            final var raw = rawWitnesses != null && position < rawWitnesses.size()
                    ? rawWitnesses.get(position)
                    : List.<WitnessReference>of();
            final TypeDescriptor actual;
            if (position < arguments.size()) {
                actual = arguments.get(position) instanceof TypeProjectionDescriptor projection
                        ? projection.bound()
                        : arguments.get(position);
            } else if (substitutionMap.containsKey(parameter)) {
                actual = substitutionMap.get(parameter);
            } else {
                actual = parameter;
            }
            if (binders.isEmpty()) {
                if (!raw.isEmpty()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "Type parameter '" + parameter.name() + "' of '" + declarationName
                                    + "' does not declare a witness binder."));
                }
                resolved.add(List.of());
                continue;
            }
            if (!raw.isEmpty() && raw.size() < binders.size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        where,
                        "A partial witness list is not allowed for type parameter '"
                                + parameter.name() + "' of '" + declarationName
                                + "': supply all " + binders.size()
                                + " binders in order, or omit all of them."));
            }
            final var normalized = new ArrayList<WitnessReference>(binders.size());
            for (int binderIndex = 0; binderIndex < binders.size(); binderIndex++) {
                final var binder = binders.get(binderIndex);
                final var expectedContract = TypeSubstitution.substitute(binder.contract(), substitutionMap);
                final var expectedTarget = actual;
                if (raw.isEmpty() || binderIndex >= raw.size()) {
                    final var canonical = WitnessReference.canonical(null, expectedContract, expectedTarget);
                    requireCanonical(context, expectedContract, expectedTarget, where);
                    normalized.add(canonical);
                    continue;
                }
                final var reference = raw.get(binderIndex);
                final var resolvedReference = resolveBinderReference(
                        context,
                        declarationName,
                        parameter,
                        binder,
                        binderIndex,
                        reference,
                        expectedContract,
                        expectedTarget,
                        where);
                normalized.add(resolvedReference);
            }
            resolved.add(List.copyOf(normalized));
        }
        return List.copyOf(resolved);
    }

    private static WitnessReference resolveBinderReference(
            final ResolutionContext context,
            final String declarationName,
            final TypeParameterDescriptor parameter,
            final WitnessBinder binder,
            final int binderIndex,
            final WitnessReference reference,
            final TypeDescriptor expectedContract,
            final TypeDescriptor expectedTarget,
            final Token where) {
        switch (reference.kind()) {
            case CANONICAL -> {
                if (!TypeClassEvidence.sameContract(reference.contract(), expectedContract)
                        || !sameTarget(reference.target(), expectedTarget)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                            where,
                            "The canonical witness index for type parameter '" + parameter.name() + "' of '"
                                    + declarationName + "' does not match the binder contract."));
                }
                if (!binder.isCanonical()) {
                    // Parser-produced canonical indexes are only created by defaulting or by a
                    // canonical binder. A non-canonical binder only appears here if revalidation
                    // sees a canonical default; accept defaulting for any binder.
                }
                requireCanonical(context, expectedContract, expectedTarget, where);
                return WitnessReference.canonical(reference.sourceName(), expectedContract, expectedTarget);
            }
            case NAMED -> {
                if (binder.isCanonical()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                            where,
                            "Witness reference '" + reference.sourceName()
                                    + "' cannot satisfy canonical binder '" + binder.name()
                                    + "' of type parameter '" + parameter.name() + "'."));
                    return reference;
                }
                if (reference.contract() != null && reference.stableKey() != null) {
                    if (!TypeClassEvidence.sameContract(reference.contract(), expectedContract)
                            || !sameTarget(reference.target(), expectedTarget)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                                where,
                                "Witness reference '" + reference.sourceName()
                                        + "' does not match the contract and target of binder '"
                                        + binder.name() + "'."));
                    }
                    return WitnessReference.namedResolved(
                            reference.sourceName(), reference.stableKey(), expectedContract, expectedTarget);
                }
                final var entry = TypeClassEvidence.resolveNamedWitness(context, reference.sourceName(), where);
                if (entry == null) return reference;
                final var key = TypeClassEvidence.witnessDeclarationKey(entry);
                if (!TypeClassEvidence.namedWitnessMatches(context, entry, expectedContract, expectedTarget)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                            where,
                            "Witness '" + reference.sourceName() + "' does not provide '"
                                    + TypeFormatter.format(expectedContract) + "' for '"
                                    + TypeFormatter.format(expectedTarget)
                                    + "' required by binder '" + binder.name() + "'."));
                }
                return WitnessReference.namedResolved(reference.sourceName(), key, expectedContract, expectedTarget);
            }
            case VARIABLE -> {
                final var owner = reference.variableOwner();
                if (owner == null
                        || reference.binderIndex() < 0
                        || reference.binderIndex() >= owner.witnessBinders().size()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                            where,
                            "Witness variable '" + reference.sourceName()
                                    + "' does not name a bound witness in scope."));
                    return reference;
                }
                final var sourceBinder = owner.witnessBinders().get(reference.binderIndex());
                final var sourceContract =
                        reference.contract() != null ? reference.contract() : sourceBinder.contract();
                final var sourceTarget = reference.target() != null ? reference.target() : owner;
                if (!TypeClassEvidence.sameContract(sourceContract, expectedContract)
                        || !sameTarget(sourceTarget, expectedTarget)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                            where,
                            "Witness variable '" + reference.sourceName()
                                    + "' has contract '" + TypeFormatter.format(sourceContract)
                                    + "' for '" + TypeFormatter.format(sourceTarget)
                                    + "', but binder '" + binder.name() + "' expects '"
                                    + TypeFormatter.format(expectedContract) + "' for '"
                                    + TypeFormatter.format(expectedTarget) + "'."));
                    return reference;
                }
                if (sourceBinder.isCanonical()) {
                    requireCanonical(context, expectedContract, expectedTarget, where);
                    return WitnessReference.canonical(reference.sourceName(), expectedContract, expectedTarget);
                }
                if (binder.isCanonical()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                            where,
                            "Arbitrary witness variable '" + reference.sourceName()
                                    + "' cannot forward to canonical binder '" + binder.name()
                                    + "' of '" + declarationName + "'."));
                }
                return WitnessReference.boundVariable(
                        owner, reference.binderIndex(), reference.sourceName(), expectedContract, expectedTarget);
            }
            default -> {
                return reference;
            }
        }
    }

    private static boolean sameTarget(final TypeDescriptor left, final TypeDescriptor right) {
        if (left == null || right == null) return left == right;
        return left.equals(right) || TypeClassEvidence.sameContract(left, right);
    }

    private static void requireCanonical(
            final ResolutionContext context,
            final TypeDescriptor contract,
            final TypeDescriptor target,
            final Token where) {
        TypeClassEvidence.requireEvidence(context, contract, target, where, true);
    }
}
