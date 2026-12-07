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

/// ZEP-0202: an admitted container must keep the read-only single-slot shape the first slice can
/// preserve. The rules are deliberately structural. They do not try to infer provenance for an
/// arbitrary method body: a member shape outside the supported surface is rejected, and the later
/// container slices widen it.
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
            checkMethod(container, element, method.name(), method.typeDescriptor());
        }
        for (final var function : declaration.staticFunctions()) {
            checkMethod(container, element, function.name(), function.typeDescriptor());
        }
    }

    static void validateContract(final ResolutionContext context, final Stmt.ContractDecl contract) {
        final var element = admittedParameter(contract.typeParameters());
        if (element == null) return;
        final var container = contract.name().lexeme();
        if (!contract.properties().isEmpty()) {
            reject(contract.properties().getFirst().name(), container, "a property member");
        }
        for (final var method : contract.methods()) {
            if (method.isMutating()) {
                reject(method.name(), container, "a mutating member");
            }
            checkMethod(container, element, method.name(), method.typeDescriptor());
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

    private static void checkMethod(final String container,
                                    final TypeParameterDescriptor element,
                                    final Token name,
                                    final FunctionDescriptor descriptor) {
        final var parameters = Set.of(element);
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor) {
                reject(name, container, "a callback-taking member");
                return;
            }
            if (TypeSubstitution.containsAnyTypeParameter(parameter, parameters)) {
                reject(name, container, "a member that takes the element");
                return;
            }
        }
        final var result = descriptor.returnType();
        final var scalar = result instanceof ReferenceDescriptor reference
                ? reference.baseType() : result;
        if (scalar instanceof FunctionDescriptor) {
            reject(name, container, "a function-returning member");
            return;
        }
        if (isCollection(scalar)) {
            reject(name, container, "a collection-returning member");
            return;
        }
        if (TypeSubstitution.containsAnyTypeParameter(scalar, parameters)
                && !(name.lexeme().equals("get") && descriptor.arity() == 0 && scalar.equals(element))) {
            reject(name, container, "an element-returning member other than 'get'");
        }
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
                        + ". A single-slot admitted container supports one immutable slot, a "
                        + "constructor, 'get', and independent 'borrow' observations."));
    }
}
