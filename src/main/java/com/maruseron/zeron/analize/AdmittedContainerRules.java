package com.maruseron.zeron.analize;

import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;

import java.util.Set;

/// ZEP-0202 and ZEP-0223: an admitted container must keep a read-only shape the slice can preserve.
/// The single-slot affine shape and the read-only multi-element shape share one member boundary; the
/// difference is that an affine container may hold exactly one element, while a scoped-only container
/// may hold several elements and expose indexed and bounded element reads. The rules are structural:
/// they never infer provenance for an arbitrary body, and a member shape outside the supported
/// surface is rejected so a later container slice can widen it explicitly.
final class AdmittedContainerRules {
    private AdmittedContainerRules() {}

    /// Member shapes that would publish the element, duplicate it, or hand it to a callback.
    private static final Set<String> COLLECTION_TYPES = Set.of(
            "Array", "ByteArray", "Iterable", "Iterator", "Step", "List", "Set", "Map", "Option",
            "Stream", "Collection", "Sequence", "Result");

    static void validateClass(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var element = admittedParameter(declaration.typeParameters());
        if (element == null) return;
        final var container = declaration.name().lexeme();
        if (declaration.dataClass() || !declaration.initializerBlocks().isEmpty()) {
            reject(declaration.name(), container,
                    "data-class components and initializer blocks");
        }
        if (element.admitsOnceArguments()) {
            validateSingleSlot(declaration, container, element);
        } else {
            validateMultiElement(declaration, container, element);
        }
    }

    private static void validateSingleSlot(final Stmt.ClassDecl declaration,
                                           final String container,
                                           final TypeParameterDescriptor element) {
        final var slotCount = declaration.fields().size() + declaration.properties().size();
        if (slotCount != 1) {
            reject(declaration.name(), container,
                    slotCount == 0 ? "no element slot" : "more than one slot");
            return;
        }
        if (declaration.fields().size() == 1) {
            final var slot = declaration.fields().getFirst();
            if (!slot.type().equals(element) || slot.initializer() != null) {
                reject(slot.name(), container, "a slot that is not one immutable, "
                        + "constructor-initialized '" + element.name() + "'");
            }
        } else {
            final var slot = declaration.properties().getFirst();
            if (!slot.type().equals(element) || slot.isMutating() || !slot.canonicalConstructorParameter()) {
                reject(slot.name(), container, "a slot that is not one immutable, "
                        + "constructor-initialized '" + element.name() + "'");
            }
        }
        if (declaration.constructor() == null) {
            reject(declaration.name(), container, "no constructor");
            return;
        }
        final var constructorTypes = declaration.canonicalConstructorTypes();
        if (constructorTypes.size() != 1 || !constructorTypes.getFirst().equals(element)) {
            reject(declaration.constructor().name(), container,
                    "a constructor that takes exactly the element type");
        }
        for (final var constructor : declaration.namedConstructors()) {
            final var parameters = constructor.typeDescriptor().parameters();
            if (parameters.size() != 1 || !parameters.getFirst().equals(element)) {
                reject(constructor.name(), container,
                        "a factory that takes exactly the element type");
            }
        }
        for (final var method : declaration.methods()) {
            if (method.isMutating()) {
                reject(method.name(), container, "a mutating member");
            }
            checkSingleSlotMethod(container, element, method.name(), method.typeDescriptor());
        }
        for (final var function : declaration.staticFunctions()) {
            checkSingleSlotMethod(container, element, function.name(), function.typeDescriptor());
        }
    }

    private static void validateMultiElement(final Stmt.ClassDecl declaration,
                                             final String container,
                                             final TypeParameterDescriptor element) {
        for (final var property : declaration.properties()) {
            if (property.isMutating()) {
                reject(property.name(), container, "a mutating member");
            }
        }
        // Every public construction entry point must take at least one element directly. This is what
        // makes the fixture non-empty: a container without an element has no origin to give its reads.
        if (declaration.constructor().isPublic()
                && !takesElementDirectly(declaration.canonicalConstructorTypes(), element)) {
            reject(declaration.constructor().name(), container,
                    "an empty constructor; an admitted multi-element container requires at least one '"
                            + element.name() + "' element");
        }
        for (final var constructor : declaration.namedConstructors()) {
            if (!constructor.isPublic()) continue;
            if (constructor.typeDescriptor().parameters().stream()
                    .anyMatch(parameter -> parameter instanceof FunctionDescriptor)) {
                reject(constructor.name(), container, "a callback-taking member");
            }
            if (!takesElementDirectly(constructor.typeDescriptor().parameters(), element)) {
                reject(constructor.name(), container,
                        "an empty factory; an admitted multi-element container requires at least one '"
                                + element.name() + "' element");
            }
        }
        for (final var method : declaration.methods()) {
            if (method.isMutating()) {
                reject(method.name(), container, "a mutating member");
            }
            checkMultiElementMethod(container, element, method.name(), method.typeDescriptor());
        }
        for (final var function : declaration.staticFunctions()) {
            checkMultiElementMethod(container, element, function.name(), function.typeDescriptor());
        }
    }

    static void validateContract(final ResolutionContext context, final Stmt.ContractDecl contract) {
        final var element = admittedParameter(contract.typeParameters());
        if (element == null) return;
        final var container = contract.name().lexeme();
        if (!contract.properties().isEmpty()) {
            reject(contract.properties().getFirst().name(), container, "a property member");
        }
        final var affine = element.admitsOnceArguments();
        for (final var method : contract.methods()) {
            if (method.isMutating()) {
                reject(method.name(), container, "a mutating member");
            }
            if (affine) {
                checkSingleSlotMethod(container, element, method.name(), method.typeDescriptor());
            } else {
                checkMultiElementMethod(container, element, method.name(), method.typeDescriptor());
            }
        }
    }

    private static TypeParameterDescriptor admittedParameter(
            final java.util.List<TypeParameterDescriptor> parameters) {
        for (final var parameter : parameters) {
            if (parameter.admitsScopedArguments() || parameter.admitsOnceArguments()) return parameter;
            // A container may also carry a qualified argument as a non-element parameter in a later
            // slice; this version only admits the element parameter.
            if (mentionsQualifiedParameter(parameter)) return parameter;
        }
        return null;
    }

    private static boolean mentionsQualifiedParameter(final TypeParameterDescriptor parameter) {
        return parameter.admitsScopedArguments() || parameter.admitsOnceArguments();
    }

    private static boolean takesElementDirectly(final java.util.List<TypeDescriptor> parameters,
                                                final TypeParameterDescriptor element) {
        return parameters.stream().anyMatch(parameter -> parameter.equals(element));
    }

    private static void checkSingleSlotMethod(final String container,
                                              final TypeParameterDescriptor element,
                                              final Token name,
                                              final FunctionDescriptor descriptor) {
        final var parameters = Set.of(element);
        if (rejectUnsupportedInputs(container, element, name, descriptor, parameters)) return;
        final var scalar = scalarResult(container, name, descriptor);
        if (scalar == null) return;
        if (TypeSubstitution.containsAnyTypeParameter(scalar, parameters)
                && !(name.lexeme().equals("get") && descriptor.arity() == 0 && scalar.equals(element))) {
            reject(name, container, "an element-returning member other than 'get'");
        }
    }

    private static void checkMultiElementMethod(final String container,
                                                final TypeParameterDescriptor element,
                                                final Token name,
                                                final FunctionDescriptor descriptor) {
        final var parameters = Set.of(element);
        if (rejectUnsupportedInputs(container, element, name, descriptor, parameters)) return;
        final var scalar = scalarResult(container, name, descriptor);
        if (scalar == null) return;
        if (!TypeSubstitution.containsAnyTypeParameter(scalar, parameters)) return;
        // A read-only multi-element container may expose several element views, including an indexed
        // one. Anything that returns the element is an accessor; it must not also take the element,
        // because that would be a construction or transformation surface this slice does not own.
        if (!scalar.equals(element)) {
            reject(name, container, "a member that returns a derived element type");
        }
    }

    private static boolean rejectUnsupportedInputs(final String container,
                                                   final TypeParameterDescriptor element,
                                                   final Token name,
                                                   final FunctionDescriptor descriptor,
                                                   final Set<TypeParameterDescriptor> parameters) {
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor) {
                reject(name, container, "a callback-taking member");
                return true;
            }
            if (TypeSubstitution.containsAnyTypeParameter(parameter, parameters)) {
                reject(name, container, "a member that takes the element");
                return true;
            }
        }
        return false;
    }

    private static TypeDescriptor scalarResult(final String container,
                                               final Token name,
                                               final FunctionDescriptor descriptor) {
        final var result = descriptor.returnType();
        final var scalar = result instanceof ReferenceDescriptor reference
                ? reference.baseType() : result;
        if (scalar instanceof FunctionDescriptor) {
            reject(name, container, "a function-returning member");
            return null;
        }
        if (isCollection(scalar)) {
            reject(name, container, "a collection-returning member");
            return null;
        }
        return scalar;
    }

    private static boolean isCollection(final TypeDescriptor type) {
        if (type instanceof ArrayDescriptor) return true;
        if (type instanceof GenericDescriptor generic) {
            return COLLECTION_TYPES.contains(generic.baseType().name());
        }
        return false;
    }

    private static void reject(final Token where, final String container, final String shape) {
        Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.UNSUPPORTED_ADMITTED_CONTAINER_MEMBER,
                where, "Admitted container '" + container + "' may not declare " + shape
                        + ". A read-only admitted container supports immutable storage, non-empty "
                        + "construction, element-returning accessors, and independent 'borrow' "
                        + "observations; it cannot publish, transform, or consume several elements."));
    }
}
