package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.ParameterMode;
import com.maruseron.zeron.domain.ReceiverContext;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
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
            "Array",
            "ByteArray",
            "Iterable",
            "Iterator",
            "Step",
            "List",
            "Set",
            "Map",
            "Option",
            "Stream",
            "Collection",
            "Sequence",
            "Result");

    static void validateClass(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var elements = admittedParameters(declaration.typeParameters());
        if (elements.isEmpty()) return;
        // ZEP-0227: generated sum case classes are validated by the sum payload-variance rules.
        // The empty cases (`None`, `Done`) carry the sum's type parameter without an element slot.
        if (isGeneratedSumCase(context, declaration.name().lexeme())) return;
        // ZEP-0238: product types keep their own component shape; a scoped Pair projection is
        // checked by the flow rules, not by the container member boundary.
        if (context.products.containsKey(declaration.name().lexeme())) return;
        // ZEP-0238: a view class is the scoped implementer of a collection contract. Its read
        // surface is fixed by that contract; the view itself stores a receiver-tied reference and
        // never publishes or mutates an element. Handle it before the container shape rules.
        if (isScopedView(context, declaration)) {
            validateScopedView(context, declaration);
            return;
        }
        final var container = declaration.name().lexeme();
        if (declaration.dataClass() || !declaration.initializerBlocks().isEmpty()) {
            reject(context, declaration.name(), container, "data-class components and initializer blocks");
        }
        // ZEP-0237: a declared multi-parameter container keeps one independent origin per position.
        // The mutable write shape and the affine shapes stay single-parameter in this slice.
        if (elements.size() > 1) {
            if (elements.stream().anyMatch(TypeParameterDescriptor::admitsOnceArguments)) {
                reject(context, declaration.name(), container, "a multi-parameter affine container");
                return;
            }
            if (isMutableScoped(declaration, elements.getFirst())) {
                reject(context, declaration.name(), container, "more than one element type parameter");
                return;
            }
            validateMultiParameter(context, declaration, container, elements);
            return;
        }
        final var element = elements.getFirst();
        // ZEP-0227: a concrete cursor implementation adopts the cursor shape instead of the
        // read-only container shape. Its fields are cursor state and its constructors take a source.
        if (implementsContract(declaration, "Iterator") || implementsContract(declaration, "Generator")) {
            validateCursorClass(context, container, element, declaration);
            return;
        }
        // ZEP-0225: an affine element is transferred at most once, so a mutable container would let
        // an observation read it without consuming it. The rejection is permanent in this design.
        if (element.admitsOnceArguments() && hasMutatingMember(declaration)) {
            reject(
                    context,
                    declaration.name(),
                    container,
                    "a mutable affine container; an affine element cannot be read and written in place");
            return;
        }
        // ZEP-0225: a mutable scoped container is a separate admitted shape with its own rules.
        if (element.admitsScopedArguments() && isMutableScoped(declaration, element)) {
            validateMutable(context, declaration, container, element);
            return;
        }
        if (element.admitsOnceArguments() && !holdsSeveralAffineElements(declaration, element)) {
            validateSingleSlot(context, declaration, container, element);
        } else {
            validateMultiElement(context, declaration, container, element);
        }
    }

    /// ZEP-0235: an affine container is multi-element when a public variadic factory takes the
    /// element and expands the call into scalar arguments. Its storage is a chain of cells, so the
    /// `Array<T>` test that identifies the scoped fixture does not apply here.
    /// ZEP-0235: whether the declaration is a multi-element container of affine elements. Such a
    /// container cannot use structural equality or hashing, because reading every element is not a
    /// consuming transformation.
    static boolean isMultiElementAffine(final Stmt.ClassDecl declaration) {
        final var element = admittedParameter(declaration.typeParameters());
        return element != null && element.admitsOnceArguments() && holdsSeveralAffineElements(declaration, element);
    }

    private static boolean holdsSeveralAffineElements(
            final Stmt.ClassDecl declaration, final TypeParameterDescriptor element) {
        for (final var constructor : declaration.namedConstructors()) {
            if (!constructor.isPublic() || !constructor.variadic()) continue;
            final var parameters = constructor.typeDescriptor().parameters();
            if (!parameters.isEmpty()
                    && parameters.getLast() instanceof ArrayDescriptor array
                    && array.elementType().equals(element)) {
                return true;
            }
        }
        return false;
    }

    private static void validateSingleSlot(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final String container,
            final TypeParameterDescriptor element) {
        final var slotCount =
                declaration.fields().size() + declaration.properties().size();
        if (slotCount != 1) {
            reject(context, declaration.name(), container, slotCount == 0 ? "no element slot" : "more than one slot");
            return;
        }
        if (declaration.fields().size() == 1) {
            final var slot = declaration.fields().getFirst();
            if (!slot.type().equals(element) || slot.initializer() != null) {
                reject(
                        context,
                        slot.name(),
                        container,
                        "a slot that is not one immutable, " + "constructor-initialized '" + element.name() + "'");
            }
        } else {
            final var slot = declaration.properties().getFirst();
            if (!slot.type().equals(element) || slot.isMutating() || !slot.canonicalConstructorParameter()) {
                reject(
                        context,
                        slot.name(),
                        container,
                        "a slot that is not one immutable, " + "constructor-initialized '" + element.name() + "'");
            }
        }
        if (declaration.constructor() == null) {
            reject(context, declaration.name(), container, "no constructor");
            return;
        }
        final var constructorTypes = declaration.canonicalConstructorTypes();
        if (constructorTypes.size() != 1 || !constructorTypes.getFirst().equals(element)) {
            reject(
                    context,
                    declaration.constructor().name(),
                    container,
                    "a constructor that takes exactly the element type");
        }
        for (final var constructor : declaration.namedConstructors()) {
            final var parameters = constructor.typeDescriptor().parameters();
            if (parameters.size() != 1 || !parameters.getFirst().equals(element)) {
                reject(context, constructor.name(), container, "a factory that takes exactly the element type");
            }
        }
        for (final var property : declaration.properties()) {
            validateObservationProperty(
                    context,
                    container,
                    element,
                    property.name(),
                    property.type(),
                    property.isMutating(),
                    property.isPublic());
        }
        for (final var method : declaration.methods()) {
            if (method.isMutating()) {
                reject(context, method.name(), container, "a mutating member");
                continue;
            }
            if (admitsCursorMember(declaration, element, method.name(), method.typeDescriptor())
                    || admitsCarrierMember(element, method.name(), method.typeDescriptor())
                    || admitsCallbackMember(declaration, element, method.name(), method.typeDescriptor())) {
                continue;
            }
            checkSingleSlotMethod(context, container, element, method.name(), method.typeDescriptor());
        }
        for (final var function : declaration.staticFunctions()) {
            checkSingleSlotMethod(context, container, element, function.name(), function.typeDescriptor());
        }
    }

    /// ZEP-0225: whether the declaration is a mutable scoped container. The identifying shape is
    /// the single element write `mut fn put(value: T): Unit`; a declaration without that member is
    /// still checked as a read-only container, so its `mut` members stay rejected.
    private static boolean isMutableScoped(final Stmt.ClassDecl declaration, final TypeParameterDescriptor element) {
        for (final var method : declaration.methods()) {
            if (!method.isMutating()) continue;
            final var descriptor = method.typeDescriptor();
            if (descriptor.arity() == 1
                    && descriptor.parameters().getFirst().equals(element)
                    && descriptor.returnType().equals(TypeDescriptor.ofUnit())) {
                return true;
            }
        }
        return false;
    }

    /// ZEP-0226: a zero-argument factory named `empty` is origin-polymorphic. It carries no element
    /// and no origin until a use site supplies one.
    private static boolean isEmptyFactory(final Stmt.NamedConstructor constructor) {
        return constructor.name().lexeme().equals("empty")
                && constructor.typeDescriptor().parameters().isEmpty();
    }

    private static boolean hasMutatingMember(final Stmt.ClassDecl declaration) {
        return declaration.methods().stream().anyMatch(Stmt.Method::isMutating)
                || declaration.properties().stream().anyMatch(Stmt.Property::isMutating);
    }

    /// ZEP-0225: the mutable shape. It exposes exactly one element write, reads the element only
    /// through `borrow` members, and has no path that reintroduces an element or removes one.
    private static void validateMutable(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final String container,
            final TypeParameterDescriptor element) {
        final var qualifiedParameters = declaration.typeParameters().stream()
                .filter(parameter -> parameter.admitsScopedArguments() || parameter.admitsOnceArguments())
                .count();
        if (qualifiedParameters != 1) {
            reject(context, declaration.name(), container, "more than one element type parameter");
        }
        for (final var property : declaration.properties()) {
            if (property.isMutating()) {
                reject(
                        context,
                        property.name(),
                        container,
                        "a mutable field or property; writes go through the element write member");
                continue;
            }
            validateObservationProperty(
                    context, container, element, property.name(), property.type(), false, property.isPublic());
        }
        if (declaration.constructor().isPublic()
                && !takesElementDirectly(declaration.canonicalConstructorTypes(), element)) {
            reject(
                    context,
                    declaration.constructor().name(),
                    container,
                    "an empty constructor; a mutable container requires at least one '" + element.name() + "' element");
        }
        for (final var constructor : declaration.namedConstructors()) {
            if (!constructor.isPublic()) continue;
            if (constructor.typeDescriptor().parameters().stream()
                    .anyMatch(parameter -> parameter instanceof FunctionDescriptor)) {
                reject(context, constructor.name(), container, "a callback-taking member");
            }
            if (isEmptyFactory(constructor)) continue;
            if (!takesElementDirectly(constructor.typeDescriptor().parameters(), element)) {
                reject(
                        context,
                        constructor.name(),
                        container,
                        "an empty factory; a mutable container requires at least one '" + element.name() + "' element");
            }
        }
        var writes = 0;
        for (final var method : declaration.methods()) {
            final var descriptor = method.typeDescriptor();
            if (method.isMutating()) {
                // ZEP-0226: emptying in place and removal keep the receiver's origin, so they add
                // no new origin and are not element writes.
                if (isClearingMember(descriptor) || removesElement(descriptor, element)) continue;
                writes++;
                if (descriptor.arity() != 1
                        || !descriptor.parameters().getFirst().equals(element)
                        || !descriptor.returnType().equals(TypeDescriptor.ofUnit())) {
                    reject(
                            context,
                            method.name(),
                            container,
                            "a mutating member that is not the element write " + "'put(value: " + element.name()
                                    + "): Unit'");
                }
                continue;
            }
            if (admitsViewFactory(context, method.name(), descriptor)) continue;
            checkMutableMember(context, container, element, method.name(), descriptor);
        }
        if (writes > 1) {
            reject(context, declaration.name(), container, "a second element write member");
        }
        for (final var function : declaration.staticFunctions()) {
            checkMutableMember(context, container, element, function.name(), function.typeDescriptor());
        }
    }

    /// ZEP-0238: the receiver-tied view factory is an ordinary zero-argument scoped method
    /// returning a view class that implements a scoped refinement contract.
    private static boolean admitsViewFactory(
            final ResolutionContext context, final Token name, final FunctionDescriptor descriptor) {
        if (!name.lexeme().equals("view")
                || descriptor.arity() != 0
                || !descriptor.scopedReceiver()
                || !descriptor.scopedResult()) return false;
        var result = descriptor.returnType();
        while (result instanceof ReferenceDescriptor reference) result = reference.baseType();
        if (!(result instanceof GenericDescriptor generic)) return false;
        final var declaration = context.classes.get(generic.baseType().name());
        return declaration != null && isScopedView(context, declaration);
    }

    /// ZEP-0226: `mut fn clear(): Unit` empties the container in place.
    private static boolean isClearingMember(final FunctionDescriptor descriptor) {
        return descriptor.arity() == 0 && descriptor.returnType().equals(TypeDescriptor.ofUnit());
    }

    /// ZEP-0226: removal returns the empty form of the element, never a bare element, so the
    /// result carries the receiver's origin instead of inventing one.
    private static boolean removesElement(final FunctionDescriptor descriptor, final TypeParameterDescriptor element) {
        return descriptor.arity() == 0
                && descriptor.returnType().isNullable()
                && TypeSubstitution.containsAnyTypeParameter(descriptor.returnType(), Set.of(element));
    }

    private static void checkMutableMember(
            final ResolutionContext context,
            final String container,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor) {
        final var parameters = Set.of(element);
        if (rejectUnsupportedInputs(context, container, element, name, descriptor, parameters)) return;
        final var result = descriptor.returnType();
        if (result instanceof FunctionDescriptor) {
            reject(context, name, container, "a function-returning member");
            return;
        }
        if (isCollection(result)) {
            reject(context, name, container, "a collection-returning member");
            return;
        }
        if (result instanceof ReferenceDescriptor reference
                && TypeSubstitution.containsAnyTypeParameter(reference.baseType(), parameters)) {
            reject(context, name, container, "a mutable reference to the element");
            return;
        }
        if (!TypeSubstitution.containsAnyTypeParameter(result, parameters)) return;
        if (!result.equals(element)) {
            reject(context, name, container, "a member that returns a derived element type");
            return;
        }
        // A read of the element must not let the caller write it back through a non-borrow receiver.
        if (!descriptor.borrowReceiver()) {
            reject(context, name, container, "an element-returning member that is not 'borrow'");
        }
    }

    private static void validateMultiElement(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final String container,
            final TypeParameterDescriptor element) {
        // Transformations target a container that actually holds several elements. A scoped-only
        // single-slot fixture such as `Box` still runs this branch, so the array-slot test keeps its
        // callback members rejected until the single-slot transformation question is settled.
        final var several = holdsSeveralElements(declaration, element)
                || element.admitsOnceArguments() && holdsSeveralAffineElements(declaration, element);
        for (final var property : declaration.properties()) {
            validateObservationProperty(
                    context,
                    container,
                    element,
                    property.name(),
                    property.type(),
                    property.isMutating(),
                    property.isPublic());
        }
        // Every public construction entry point must take at least one element directly. This is what
        // makes the fixture non-empty: a container without an element has no origin to give its reads.
        if (declaration.constructor().isPublic()
                && !takesElementDirectly(declaration.canonicalConstructorTypes(), element)) {
            reject(
                    context,
                    declaration.constructor().name(),
                    container,
                    "an empty constructor; an admitted multi-element container requires at least one '" + element.name()
                            + "' element");
        }
        for (final var constructor : declaration.namedConstructors()) {
            if (!constructor.isPublic()) continue;
            if (constructor.typeDescriptor().parameters().stream()
                    .anyMatch(parameter -> parameter instanceof FunctionDescriptor)) {
                reject(context, constructor.name(), container, "a callback-taking member");
            }
            // ZEP-0226: an empty factory named `empty` carries no element and no origin. Its value
            // adopts an origin at the use site, so the non-empty construction rule does not apply.
            if (isEmptyFactory(constructor)) continue;
            if (!takesElementDirectly(constructor.typeDescriptor().parameters(), element)) {
                reject(
                        context,
                        constructor.name(),
                        container,
                        "an empty factory; an admitted multi-element container requires at least one '" + element.name()
                                + "' element");
            }
        }
        for (final var method : declaration.methods()) {
            if (method.isMutating()) {
                if (admitsCursorMutation(method.name(), method.typeDescriptor(), element)) continue;
                reject(context, method.name(), container, "a mutating member");
                continue;
            }
            if (admitsViewFactory(context, method.name(), method.typeDescriptor())
                    || admitsCursorMember(declaration, element, method.name(), method.typeDescriptor())
                    || admitsCarrierMember(element, method.name(), method.typeDescriptor())
                    || admitsCallbackMember(declaration, element, method.name(), method.typeDescriptor())
                    || admitsCombinationMember(declaration, element, method.name(), method.typeDescriptor())) {
                continue;
            }
            if (element.admitsOnceArguments() && method.name().lexeme().equals("contains")) {
                reject(
                        context,
                        method.name(),
                        container,
                        "an equality observation; an affine element cannot be read for equality");
                continue;
            }
            if (several
                    && method.name().lexeme().equals("filter")
                    && element.admitsOnceArguments()
                    && takesElementCallback(method.typeDescriptor(), element)) {
                rejectAffineFilter(context, method.name());
                continue;
            }
            checkMultiElementMethod(context, container, element, method.name(), method.typeDescriptor());
        }
        for (final var function : declaration.staticFunctions()) {
            if (admitsCursorMember(declaration, element, function.name(), function.typeDescriptor())
                    || admitsCarrierMember(element, function.name(), function.typeDescriptor())
                    || admitsCallbackMember(declaration, element, function.name(), function.typeDescriptor())
                    || admitsCombinationMember(declaration, element, function.name(), function.typeDescriptor())) {
                continue;
            }
            if (several
                    && function.name().lexeme().equals("filter")
                    && element.admitsOnceArguments()
                    && takesElementCallback(function.typeDescriptor(), element)) {
                rejectAffineFilter(context, function.name());
                continue;
            }
            checkMultiElementMethod(context, container, element, function.name(), function.typeDescriptor());
        }
    }

    /// ZEP-0237: the read-only multi-parameter shape. Every admitted position is element-bearing, so
    /// a member may take one admitted position and return another, which is the `Map.get(key)`
    /// lookup. A callback, a collection result, or a derived element type stays rejected, because it
    /// would publish or transform several positions at once.
    private static void validateMultiParameter(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final String container,
            final java.util.List<TypeParameterDescriptor> elements) {
        for (final var property : declaration.properties()) {
            if (property.isMutating()) {
                reject(context, property.name(), container, "a mutating member");
                continue;
            }
            if (property.isPublic()
                    && TypeSubstitution.containsAnyTypeParameter(property.type(), Set.copyOf(elements))) {
                reject(context, property.name(), container, "an element-publishing property");
            }
        }
        // Every public construction entry point must fill every position. A container without an
        // element in one position has no origin to give that position's reads.
        if (declaration.constructor().isPublic()
                && !takesElementsDirectly(declaration.canonicalConstructorTypes(), elements)) {
            reject(
                    context,
                    declaration.constructor().name(),
                    container,
                    "an empty constructor; an admitted multi-parameter container requires "
                            + describeElements(elements));
        }
        for (final var constructor : declaration.namedConstructors()) {
            if (!constructor.isPublic()) continue;
            if (constructor.typeDescriptor().parameters().stream()
                    .anyMatch(parameter -> parameter instanceof FunctionDescriptor)) {
                reject(context, constructor.name(), container, "a callback-taking member");
            }
            // ZEP-0226: an empty factory named `empty` adopts an origin at its use site.
            if (isEmptyFactory(constructor)) continue;
            if (!takesElementsDirectly(constructor.typeDescriptor().parameters(), elements)) {
                reject(
                        context,
                        constructor.name(),
                        container,
                        "an empty factory; an admitted multi-parameter container requires "
                                + describeElements(elements));
            }
        }
        for (final var method : declaration.methods()) {
            if (method.isMutating()) {
                reject(context, method.name(), container, "a mutating member");
                continue;
            }
            checkMultiParameterMember(context, container, elements, method.name(), method.typeDescriptor());
        }
        for (final var function : declaration.staticFunctions()) {
            checkMultiParameterMember(context, container, elements, function.name(), function.typeDescriptor());
        }
    }

    /// ZEP-0237: one lookup per position. A member either returns one admitted position and takes a
    /// different one, or returns an ordinary value and takes no admitted position at all.
    private static void checkMultiParameterMember(
            final ResolutionContext context,
            final String container,
            final java.util.List<TypeParameterDescriptor> elements,
            final Token name,
            final FunctionDescriptor descriptor) {
        final var set = java.util.Set.copyOf(elements);
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor) {
                reject(context, name, container, "a callback-taking member");
                return;
            }
            if (elements.contains(parameter)) continue;
            if (TypeSubstitution.containsAnyTypeParameter(parameter, set)) {
                reject(context, name, container, "a member that takes a derived element type");
                return;
            }
        }
        final var result = descriptor.returnType();
        final var resultPosition = elements.indexOf(result);
        if (resultPosition >= 0) {
            final var taken = admittedArgumentPositions(descriptor, elements);
            if (taken.size() > 1 || taken.contains(resultPosition)) {
                reject(
                        context,
                        name,
                        container,
                        "a member that takes more than one element position " + "or returns the position it takes");
            }
            return;
        }
        if (isCollection(result) || TypeSubstitution.containsAnyTypeParameter(result, set)) {
            reject(
                    context,
                    name,
                    container,
                    isCollection(result)
                            ? "a collection-returning member"
                            : "a member that returns a derived element type");
            return;
        }
        if (!admittedArgumentPositions(descriptor, elements).isEmpty()) {
            reject(context, name, container, "a member that takes an element without returning one");
        }
    }

    private static boolean takesElementsDirectly(
            final java.util.List<TypeDescriptor> parameters, final java.util.List<TypeParameterDescriptor> elements) {
        return elements.stream().allMatch(parameters::contains);
    }

    private static java.util.List<Integer> admittedArgumentPositions(
            final FunctionDescriptor descriptor, final java.util.List<TypeParameterDescriptor> elements) {
        final var positions = new java.util.ArrayList<Integer>();
        for (var index = 0; index < descriptor.arity(); index++) {
            final var position = elements.indexOf(descriptor.parameters().get(index));
            if (position >= 0) positions.add(position);
        }
        return positions;
    }

    private static String describeElements(final java.util.List<TypeParameterDescriptor> elements) {
        return "at least one '"
                + elements.stream()
                        .map(TypeParameterDescriptor::name)
                        .collect(java.util.stream.Collectors.joining("' and '"))
                + "' element";
    }

    private static boolean isGeneratedSumCase(final ResolutionContext context, final String className) {
        return context.sums.values().stream()
                .anyMatch(sum -> sum.cases().stream()
                        .anyMatch(sumCase -> sum.generatedCaseName(sumCase).equals(className)));
    }

    /// A scoped view admits scoped element arguments and implements a contract whose closure
    /// declares a scoped-receiver member. Cursor implementations also admit scoped arguments, so
    /// they are excluded explicitly.
    static boolean isScopedView(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var admitsScoped =
                declaration.typeParameters().stream().anyMatch(TypeParameterDescriptor::admitsScopedArguments);
        if (!admitsScoped) return false;
        if (implementsContract(declaration, "Iterator") || implementsContract(declaration, "Generator")) {
            return false;
        }
        for (final var use : declaration.contractUses()) {
            for (final var applied : ContractComposition.closure(context, use)) {
                if (applied.declaration().methods().stream()
                        .anyMatch(method -> !method.isStatic()
                                && method.typeDescriptor().receiverContext() == ReceiverContext.SCOPED)) {
                    return true;
                }
            }
        }
        return false;
    }

    /// ZEP-0238: a view may store only receiver references and expose scoped reads. It declares no
    /// mutating member and publishes no element-valued field or property.
    private static void validateScopedView(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var container = declaration.name().lexeme();
        final var elements = declaration.typeParameters().stream()
                .filter(AdmittedContainerRules::mentionsQualifiedParameter)
                .toList();
        if (elements.isEmpty()) return;
        final var elementSet = Set.copyOf(elements);
        for (final var property : declaration.properties()) {
            if (property.isMutating()) {
                reject(context, property.name(), container, "a mutating member");
                continue;
            }
            if (property.isPublic() && !admitsScopedObservation(property.type(), elementSet)) {
                reject(
                        context,
                        property.name(),
                        container,
                        TypeSubstitution.containsAnyTypeParameter(property.type(), elementSet)
                                ? "an element-publishing property"
                                : "a collection- or function-valued property");
            }
        }
        for (final var method : declaration.methods()) {
            if (method.isMutating()) {
                reject(context, method.name(), container, "a mutating member");
                continue;
            }
            final var descriptor = method.typeDescriptor();
            if (admitsScopedRefinementMethod(context, elements, method.name(), descriptor)
                    || admitsLookupMember(elements, descriptor)
                    || !elements.isEmpty() && admitsCursorReference(elements.getFirst(), method.name(), descriptor)
                    || admitsOrdinaryCallbackMember(context, descriptor, elements)
                    || admitsStreamResult(descriptor, Set.copyOf(elements))) continue;
            reject(
                    context,
                    method.name(),
                    container,
                    TypeSubstitution.containsAnyTypeParameter(descriptor.returnType(), elementSet)
                            ? "a member that publishes the element"
                            : "a member outside the scoped read surface");
        }
        for (final var function : declaration.staticFunctions()) {
            final var descriptor = function.typeDescriptor();
            if (admitsScopedRefinementMethod(context, elements, function.name(), descriptor)
                    || admitsLookupMember(elements, descriptor)
                    || !elements.isEmpty() && admitsCursorReference(elements.getFirst(), function.name(), descriptor)
                    || admitsOrdinaryCallbackMember(context, descriptor, elements)
                    || admitsStreamResult(descriptor, Set.copyOf(elements))) {
                continue;
            }
            reject(context, function.name(), container, "a static member outside the scoped read surface");
        }
    }

    private static boolean implementsContract(final Stmt.ClassDecl declaration, final String simpleName) {
        return declaration.contractUses().stream()
                .anyMatch(use -> simpleName(use.name().lexeme()).equals(simpleName));
    }

    private static String simpleName(final String name) {
        if (name == null) return "";
        final var dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(dot + 1);
    }

    /// ZEP-0227: a property observation may not publish the element, return a reference to it, or
    /// expose a setter. A scalar `borrow` property on a sealed receiver is the observation form.
    private static void validateObservationProperty(
            final ResolutionContext context,
            final String container,
            final TypeParameterDescriptor element,
            final Token name,
            final TypeDescriptor type,
            final boolean mutating,
            final boolean isPublic) {
        if (!isPublic) return;
        if (mutating) {
            reject(context, name, container, "a mutating member");
            return;
        }
        final var parameters = Set.of(element);
        if (TypeSubstitution.containsAnyTypeParameter(type, parameters)) {
            reject(context, name, container, "an element-publishing property");
        }
    }

    private static boolean isCarrier(
            final String simpleName, final TypeDescriptor type, final TypeParameterDescriptor element) {
        var base = type;
        while (true) {
            if (base instanceof ReferenceDescriptor reference) {
                base = reference.baseType();
            } else if (base instanceof com.maruseron.zeron.domain.NullableDescriptor nullable) {
                base = nullable.baseType();
            } else {
                break;
            }
        }
        if (!(base instanceof GenericDescriptor generic)) return false;
        if (!simpleName(generic.baseType().name()).equals(simpleName)) return false;
        if (generic.typeParameters().size() != 1) return false;
        return TypeSubstitution.containsAnyTypeParameter(
                generic.typeParameters().getFirst(), Set.of(element));
    }

    /// ZEP-0227: carrier returns are the closed set `Option<T>` and `Step<T>` at the element.
    private static boolean admitsCarrierMember(
            final TypeParameterDescriptor element, final Token name, final FunctionDescriptor descriptor) {
        if (rejectElementInputsSilently(descriptor, element)) return false;
        return isCarrier("Option", descriptor.returnType(), element)
                || isCarrier("Step", descriptor.returnType(), element);
    }

    /// ZEP-0227: a cursor-returning member returns a receiver-tied reference to `Iterator<T>` or
    /// `Generator<T>`. An unqualified cursor or arbitrary collection stays rejected.
    private static boolean admitsCursorReference(
            final TypeParameterDescriptor element, final Token name, final FunctionDescriptor descriptor) {
        if (rejectElementInputsSilently(descriptor, element)) return false;
        return isCursorReturnType(element, descriptor.returnType());
    }

    private static boolean isCursorReturnType(final TypeParameterDescriptor element, final TypeDescriptor type) {
        if (!(type instanceof ReferenceDescriptor reference)) return false;
        final var base = reference.baseType();
        if (!(base instanceof GenericDescriptor generic)) return false;
        final var carrier = simpleName(generic.baseType().name());
        if (!carrier.equals("Iterator") && !carrier.equals("Generator")) return false;
        return generic.typeParameters().size() == 1
                && TypeSubstitution.containsAnyTypeParameter(
                        generic.typeParameters().getFirst(), Set.of(element));
    }

    private static boolean admitsCursorMember(
            final Stmt.ClassDecl declaration,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor) {
        if (!isCursorReturnType(element, descriptor.returnType())) return false;
        return descriptor.scopedReceiver() || descriptor.scopedResult();
    }

    /// ZEP-0227: callbacks use a ZEP-0224 transformation mode or a ZEP-0236 borrow mode and may not
    /// retain the element. The callbacks cannot return the element or a function holding it.
    private static boolean admitsCallbackMember(
            final Stmt.ClassDecl declaration,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor) {
        if (!name.lexeme().equals("contains")
                && descriptor.parameters().stream().noneMatch(FunctionDescriptor.class::isInstance)) return false;
        return admitsTransformationMember(declaration, element, name, descriptor);
    }

    /// ZEP-0227: `next`, `close`, and `cancel` may mutate cursor state only. `next` returns a
    /// carrier, `close` is effect-free, and `cancel` raises at most `DisposeFailure`.
    private static boolean admitsCursorMutation(
            final Token name, final FunctionDescriptor descriptor, final TypeParameterDescriptor element) {
        if (descriptor.arity() != 0) return false;
        final var method = name.lexeme();
        if (method.equals("next")) {
            return isCarrier("Step", descriptor.returnType(), element)
                    || isCarrier("Option", descriptor.returnType(), element);
        }
        if (!descriptor.returnType().equals(TypeDescriptor.ofUnit())) return false;
        if (method.equals("close")) return descriptor.raisedEffects().isEmpty();
        if (method.equals("cancel")) {
            return descriptor.raisedEffects().stream()
                    .allMatch(effect -> simpleName(effect.name()).equals("DisposeFailure"));
        }
        return false;
    }

    /// The element parameter of a carrier result is recovered from its single type argument for
    /// cursor-state checks, where the method descriptor alone carries it.
    private static TypeParameterDescriptor elementOf(final FunctionDescriptor descriptor) {
        var type = descriptor.returnType();
        while (type instanceof ReferenceDescriptor reference
                || type instanceof com.maruseron.zeron.domain.NullableDescriptor) {
            type = type instanceof ReferenceDescriptor reference
                    ? reference.baseType()
                    : ((com.maruseron.zeron.domain.NullableDescriptor) type).baseType();
        }
        if (type instanceof GenericDescriptor generic
                && generic.typeParameters().size() == 1
                && generic.typeParameters().getFirst() instanceof TypeParameterDescriptor parameter) {
            return parameter;
        }
        return null;
    }

    private static boolean rejectElementInputsSilently(
            final FunctionDescriptor descriptor, final TypeParameterDescriptor element) {
        if (element == null) return true;
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor) return true;
            if (TypeSubstitution.containsAnyTypeParameter(parameter, Set.of(element))) return true;
        }
        return false;
    }

    /// ZEP-0227: concrete cursor implementations hold cursor state and expose the cursor-state
    /// mutators, observations, carrier/cursor returns, and construction from their source.
    private static void validateCursorClass(
            final ResolutionContext context,
            final String container,
            final TypeParameterDescriptor element,
            final Stmt.ClassDecl declaration) {
        for (final var property : declaration.properties()) {
            validateObservationProperty(
                    context,
                    container,
                    element,
                    property.name(),
                    property.type(),
                    property.isMutating(),
                    property.isPublic());
        }
        for (final var method : declaration.methods()) {
            final var descriptor = method.typeDescriptor();
            if (method.isMutating()) {
                if (admitsCursorMutation(method.name(), descriptor, element)) {
                    continue;
                }
                reject(context, method.name(), container, "a mutating member other than a cursor-state mutator");
                continue;
            }
            if (admitsCursorMember(declaration, element, method.name(), descriptor)
                    || admitsCarrierMember(element, method.name(), descriptor)
                    || admitsCallbackMember(declaration, element, method.name(), descriptor)) {
                continue;
            }
            checkMultiElementMethod(context, container, element, method.name(), descriptor);
        }
        for (final var function : declaration.staticFunctions()) {
            if (admitsCursorMember(declaration, element, function.name(), function.typeDescriptor())
                    || admitsCarrierMember(element, function.name(), function.typeDescriptor())
                    || admitsCallbackMember(declaration, element, function.name(), function.typeDescriptor())) {
                continue;
            }
            checkMultiElementMethod(context, container, element, function.name(), function.typeDescriptor());
        }
    }

    private static boolean isCursorName(final Token name) {
        final var text = name.lexeme();
        return text.equals("next") || text.equals("close") || text.equals("cancel");
    }

    private static boolean admitsCarrierOrEmpty(
            final Token name, final FunctionDescriptor descriptor, final TypeParameterDescriptor element) {
        if (admitsCursorMutation(name, descriptor, element)) return true;
        if (descriptor.arity() != 0) return false;
        final var text = name.lexeme();
        if (text.equals("next")) {
            return isCarrier("Step", descriptor.returnType(), element)
                    || isCarrier("Option", descriptor.returnType(), element);
        }
        if (!descriptor.returnType().equals(TypeDescriptor.ofUnit())) return false;
        if (text.equals("close")) return descriptor.raisedEffects().isEmpty();
        if (text.equals("cancel")) {
            return descriptor.raisedEffects().stream()
                    .allMatch(effect -> simpleName(effect.name()).equals("DisposeFailure"));
        }
        return false;
    }

    static void validateContract(final ResolutionContext context, final Stmt.ContractDecl contract) {
        final var element = admittedParameter(contract.typeParameters());
        if (element == null) return;
        final var elements = admittedParameters(contract.typeParameters());
        final var container = contract.name().lexeme();
        if (hasScopedSurface(contract)) {
            validateScopedSurfaceContract(context, contract, elements);
            return;
        }
        for (final var property : contract.properties()) {
            validateObservationProperty(
                    context, container, element, property.name(), property.type(), property.isMutating(), true);
        }
        final var affine = element.admitsOnceArguments();
        for (final var method : contract.methods()) {
            if (method.isMutating()) {
                if (admitsCursorMutation(method.name(), method.typeDescriptor(), element)) continue;
                reject(context, method.name(), container, "a mutating member");
                continue;
            }
            final var descriptor = method.typeDescriptor();
            if (admitsLookupMember(elements, descriptor)) continue;
            if (admitsCarrierMember(element, method.name(), descriptor)
                    || admitsCursorReference(element, method.name(), descriptor)) {
                continue;
            }
            if (affine) {
                checkSingleSlotMethod(context, container, element, method.name(), descriptor);
            } else {
                checkMultiElementMethod(context, container, element, method.name(), descriptor);
            }
        }
    }

    private static boolean hasScopedSurface(final Stmt.ContractDecl contract) {
        for (final var method : contract.methods()) {
            final var descriptor = method.typeDescriptor();
            if (descriptor.receiverContext() == ReceiverContext.SCOPED || descriptor.scopedResult()) return true;
            for (var index = 0; index < descriptor.arity(); index++) {
                if (descriptor.isScopedParameter(index)) return true;
            }
            for (final var parameter : descriptor.parameters()) {
                if (!(parameter instanceof FunctionDescriptor callback)) continue;
                for (var index = 0; index < callback.arity(); index++) {
                    if (callback.isScopedParameter(index)) return true;
                }
            }
        }
        return false;
    }

    /// A contract with scoped receiver or callback variants still accepts its ordinary variants:
    /// ordinary callbacks and streams, carrier and cursor reads, lookups, and scalar observations.
    /// Bare element publication and unclassified members stay rejected on the scoped read surface.
    private static void validateScopedSurfaceContract(
            final ResolutionContext context,
            final Stmt.ContractDecl contract,
            final java.util.List<TypeParameterDescriptor> elements) {
        final var container = contract.name().lexeme();
        final var elementSet = Set.copyOf(elements);
        for (final var property : contract.properties()) {
            if (property.isMutating()) {
                reject(context, property.name(), container, "a mutating member");
                continue;
            }
            if (!admitsScopedObservation(property.type(), elementSet)) {
                reject(
                        context,
                        property.name(),
                        container,
                        TypeSubstitution.containsAnyTypeParameter(property.type(), elementSet)
                                ? "an element-publishing property"
                                : "a collection- or function-valued property");
            }
        }
        for (final var method : contract.methods()) {
            final var descriptor = method.typeDescriptor();
            if (method.isMutating()) {
                if (!elements.isEmpty() && admitsCursorMutation(method.name(), descriptor, elements.getFirst()))
                    continue;
                reject(context, method.name(), container, "a mutating member");
                continue;
            }
            if (admitsScopedRefinementMethod(context, elements, method.name(), descriptor)
                    || admitsLookupMember(elements, descriptor)
                    || !elements.isEmpty() && admitsCursorReference(elements.getFirst(), method.name(), descriptor)
                    || admitsOrdinaryCallbackMember(context, descriptor, elements)
                    || admitsStreamResult(descriptor, elementSet)) {
                continue;
            }
            reject(
                    context,
                    method.name(),
                    container,
                    "a member outside the scoped read surface; a collection contract may declare "
                            + "observations, carriers, cursor references, lookups, streams, and "
                            + "non-retaining callbacks");
        }
    }

    private static boolean admitsLookupMember(
            final java.util.List<TypeParameterDescriptor> elements, final FunctionDescriptor descriptor) {
        if (descriptor.arity() != 1 || elements.isEmpty()) return false;
        final var parameter = descriptor.parameters().getFirst();
        if (!elements.contains(parameter)) return false;
        final var result = descriptor.returnType();
        if (result.equals(TypeDescriptor.ofBoolean())) return true;
        if (!(result instanceof GenericDescriptor generic)) return false;
        final var carrier = simpleName(generic.baseType().name());
        return (carrier.equals("Option") || carrier.equals("Step"))
                && generic.typeParameters().size() == 1
                && TypeSubstitution.containsAnyTypeParameter(
                        generic.typeParameters().getFirst(), Set.copyOf(elements));
    }

    private static boolean admitsStreamResult(
            final FunctionDescriptor descriptor, final Set<TypeParameterDescriptor> elements) {
        if (!(descriptor.returnType() instanceof GenericDescriptor generic)) return false;
        return simpleName(generic.baseType().name()).equals("Stream")
                && generic.typeParameters().size() == 1
                && TypeSubstitution.containsAnyTypeParameter(
                        generic.typeParameters().getFirst(), elements);
    }

    private static boolean admitsOrdinaryCallbackMember(
            final ResolutionContext context,
            final FunctionDescriptor descriptor,
            final java.util.List<TypeParameterDescriptor> elements) {
        if (elements.isEmpty()) return false;
        final var elementSet = Set.copyOf(elements);
        final var callbacks = new java.util.ArrayList<FunctionDescriptor>();
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor callback) {
                callbacks.add(callback);
                continue;
            }
            if (TypeSubstitution.containsAnyTypeParameter(parameter, elementSet)) return false;
        }
        if (callbacks.size() != 1) return false;
        final var callback = callbacks.getFirst();
        for (var index = 0; index < callback.arity(); index++) {
            final var parameter = callback.parameters().get(index);
            if (!TypeSubstitution.containsAnyTypeParameter(parameter, elementSet)) continue;
            if (!elements.contains(parameter)) return false;
        }
        if (TypeSubstitution.containsAnyTypeParameter(callback.returnType(), elementSet)) return false;
        if (callback.returnType() instanceof FunctionDescriptor) return false;
        if (isCollection(callback.returnType())) return false;
        return admitsScopedReadResult(context, descriptor, elementSet);
    }

    /// ZEP-0238: a scoped refinement member is a scalar observation, a `Option`/`Step` carrier, a
    /// receiver-tied cursor reference, a membership test, or a transformation with one non-retaining
    /// scoped callback. A parameter that mentions an admitted element is rejected except in
    /// `contains` and inside the callback.
    private static boolean admitsScopedRefinementMethod(
            final ResolutionContext context,
            final java.util.List<TypeParameterDescriptor> elements,
            final Token name,
            final FunctionDescriptor descriptor) {
        final var elementSet = Set.copyOf(elements);
        // A lookup takes one admitted position and returns a scalar (`contains`/`containsKey`) or a
        // carrier at another position (`get`). It never stores the argument.
        if (descriptor.arity() == 1 && elements.contains(descriptor.parameters().getFirst())) {
            return admitsScopedReadResult(context, descriptor, elementSet);
        }
        final var callbacks = new java.util.ArrayList<FunctionDescriptor>();
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor callback) {
                callbacks.add(callback);
                continue;
            }
            if (TypeSubstitution.containsAnyTypeParameter(parameter, elementSet)) return false;
        }
        if (callbacks.size() > 1) return false;
        if (!callbacks.isEmpty()) {
            return admitsScopedCallback(context, descriptor, callbacks.getFirst(), elements);
        }
        return admitsScopedReadResult(context, descriptor, elementSet);
    }

    private static boolean admitsScopedReadResult(
            final ResolutionContext context,
            final FunctionDescriptor descriptor,
            final Set<TypeParameterDescriptor> elements) {
        final var result = descriptor.returnType();
        // Cursor reference: scoped &Iterator<T> or scoped &Generator<T> at one admitted position.
        if (result instanceof ReferenceDescriptor reference) {
            final var base = reference.baseType();
            if (base instanceof GenericDescriptor generic) {
                final var carrier = simpleName(generic.baseType().name());
                if ((carrier.equals("Iterator") || carrier.equals("Generator"))
                        && generic.typeParameters().size() == 1
                        && TypeSubstitution.containsAnyTypeParameter(
                                generic.typeParameters().getFirst(), elements)
                        && (descriptor.scopedReceiver() || descriptor.scopedResult())) {
                    return true;
                }
            }
            return false;
        }
        // Carriers: Option<T> or Step<T> at one admitted position.
        if (result instanceof GenericDescriptor resultGeneric) {
            final var carrier = simpleName(resultGeneric.baseType().name());
            if (carrier.equals("Option") || carrier.equals("Step")) {
                return resultGeneric.typeParameters().size() == 1
                        && TypeSubstitution.containsAnyTypeParameter(
                                resultGeneric.typeParameters().getFirst(), elements);
            }
            // ZEP-0238: a view-returning member must return another admitted view; an arbitrary
            // collection result stays rejected.
            var declaration = context.classes.get(resultGeneric.baseType().name());
            if (declaration == null) {
                declaration =
                        context.classes.get(simpleName(resultGeneric.baseType().name()));
            }
            if (declaration != null && isScopedView(context, declaration)) return true;
            return !isCollection(resultGeneric) && !TypeSubstitution.containsAnyTypeParameter(result, elements);
        }
        if (result instanceof FunctionDescriptor) return false;
        if (isCollection(result)) return false;
        return !TypeSubstitution.containsAnyTypeParameter(result, elements);
    }

    private static boolean admitsScopedObservation(
            final TypeDescriptor type, final Set<TypeParameterDescriptor> elements) {
        if (type instanceof FunctionDescriptor) return false;
        if (isCollection(type)) return false;
        return !TypeSubstitution.containsAnyTypeParameter(type, elements);
    }

    private static boolean admitsScopedCallback(
            final ResolutionContext context,
            final FunctionDescriptor descriptor,
            final FunctionDescriptor callback,
            final java.util.List<TypeParameterDescriptor> elements) {
        final var elementSet = Set.copyOf(elements);
        for (var index = 0; index < callback.arity(); index++) {
            final var parameter = callback.parameters().get(index);
            if (TypeSubstitution.containsAnyTypeParameter(parameter, elementSet)) {
                // ZEP-0224/0236: the callback observes a scoped element and may not retain it.
                if (!callback.isScopedParameter(index)) return false;
                if (!elements.contains(parameter)) return false;
            }
        }
        if (TypeSubstitution.containsAnyTypeParameter(callback.returnType(), elementSet)) return false;
        if (callback.returnType() instanceof FunctionDescriptor) return false;
        if (isCollection(callback.returnType())) return false;
        return admitsScopedReadResult(context, descriptor, elementSet);
    }

    /// ZEP-0237: every declared parameter that opted in. A multi-parameter container treats each
    /// admitted parameter as one element position instead of naming a single element type.
    private static java.util.List<TypeParameterDescriptor> admittedParameters(
            final java.util.List<TypeParameterDescriptor> parameters) {
        final var admitted = new java.util.ArrayList<TypeParameterDescriptor>();
        for (final var parameter : parameters) {
            if (!mentionsQualifiedParameter(parameter)) continue;
            admitted.add(parameter);
        }
        return admitted;
    }

    private static TypeParameterDescriptor admittedParameter(final java.util.List<TypeParameterDescriptor> parameters) {
        final var admitted = admittedParameters(parameters);
        return admitted.isEmpty() ? null : admitted.getFirst();
    }

    private static boolean mentionsQualifiedParameter(final TypeParameterDescriptor parameter) {
        return parameter.admitsScopedArguments() || parameter.admitsOnceArguments();
    }

    private static boolean takesElementDirectly(
            final java.util.List<TypeDescriptor> parameters, final TypeParameterDescriptor element) {
        return parameters.stream().anyMatch(parameter -> parameter.equals(element));
    }

    private static void checkSingleSlotMethod(
            final ResolutionContext context,
            final String container,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor) {
        final var parameters = Set.of(element);
        if (rejectUnsupportedInputs(context, container, element, name, descriptor, parameters)) return;
        final var scalar = scalarResult(context, container, name, descriptor);
        if (scalar == null) return;
        if (TypeSubstitution.containsAnyTypeParameter(scalar, parameters)
                && !(name.lexeme().equals("get") && descriptor.arity() == 0 && scalar.equals(element))) {
            reject(context, name, container, "an element-returning member other than 'get'");
        }
    }

    private static void checkMultiElementMethod(
            final ResolutionContext context,
            final String container,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor) {
        final var parameters = Set.of(element);
        if (rejectUnsupportedInputs(context, container, element, name, descriptor, parameters)) return;
        final var scalar = scalarResult(context, container, name, descriptor);
        if (scalar == null) return;
        if (!TypeSubstitution.containsAnyTypeParameter(scalar, parameters)) return;
        // A read-only multi-element container may expose several element views, including an indexed
        // one. Anything that returns the element is an accessor; it must not also take the element,
        // because that would be a construction or transformation surface this slice does not own.
        if (!scalar.equals(element)) {
            reject(context, name, container, "a member that returns a derived element type");
        }
    }

    /// Whether the container stores several elements, which is what makes the transformation
    /// surface meaningful. The read-only multi-element fixture stores its tail in `Array<T>`.
    private static boolean holdsSeveralElements(
            final Stmt.ClassDecl declaration, final TypeParameterDescriptor element) {
        for (final var field : declaration.fields()) {
            if (field.type() instanceof ArrayDescriptor array
                    && array.elementType().equals(element)) {
                return true;
            }
        }
        for (final var property : declaration.properties()) {
            if (property.type() instanceof ArrayDescriptor array
                    && array.elementType().equals(element)) {
                return true;
            }
        }
        return false;
    }

    /// ZEP-0224 stage 1: the transformation and equality members a read-only multi-element container
    /// may expose now that callback positions and callback result qualifiers are checked. This slice
    /// admits the independent shape, where the callback observes the element and returns an ordinary
    /// value; the derived relative shape (`scoped T`/`scoped U`) waits on the parser's relative
    /// `scoped` parameter and the expected-type selection stage. A callback may see the element
    /// directly but never a derived element type, so the boundary still forbids publishing, packing,
    /// or escaping the element.
    private static boolean admitsTransformationMember(
            final Stmt.ClassDecl declaration,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor) {
        // ZEP-0235: every affine transformation consumes the receiver and hands each element to a
        // callback that owns it, so a plain reusable callback is not sound.
        if (element.admitsOnceArguments() && !descriptor.onceReceiver()) return false;
        if (name.lexeme().equals("contains")) {
            if (element.admitsOnceArguments()) return false;
            return descriptor.arity() == 1
                    && descriptor.parameters().getFirst().equals(element)
                    && descriptor.returnType().equals(TypeDescriptor.ofBoolean());
        }
        final var elementSet = Set.of(element);
        final var callbacks = new java.util.ArrayList<FunctionDescriptor>();
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor function) {
                callbacks.add(function);
                continue;
            }
            if (TypeSubstitution.containsAnyTypeParameter(parameter, elementSet)) return false;
        }
        if (callbacks.size() != 1) return false;
        final var callback = callbacks.getFirst();
        final var isFilter = name.lexeme().equals("filter");
        if (isFilter && (!callback.returnType().equals(TypeDescriptor.ofBoolean()) || callback.arity() != 1)) {
            return false;
        }
        for (var index = 0; index < callback.parameters().size(); index++) {
            final var parameter = callback.parameters().get(index);
            if (parameter.equals(element)) {
                if (element.admitsOnceArguments()) {
                    if (isFilter) {
                        // ZEP-0236: the affine predicate borrows the at-most-once element view.
                        if (callback.parameterMode(index) != ParameterMode.BORROW
                                || !callback.isBorrowOnceParameter(index)) return false;
                    } else if (!callback.isOnceParameter(index)) {
                        return false;
                    }
                }
                continue;
            }
            if (TypeSubstitution.containsAnyTypeParameter(parameter, elementSet)) return false;
        }
        // A callback that returns the raw element would republish it through an unqualified result.
        if (TypeSubstitution.containsAnyTypeParameter(callback.returnType(), elementSet)) return false;
        if (isFilter) {
            // ZEP-0236: `filter` returns a derived container of the receiver's own elements.
            return isOwnContainerOf(declaration, descriptor.returnType(), elementSet);
        }
        return isOwnContainerResult(declaration, element, descriptor.returnType())
                || isNonElementScalarResult(element, descriptor.returnType());
    }

    /// ZEP-0237 stage 5: whether a method is one of the two multi-source combinators. A combinator
    /// body may build a fresh instance of the container from the receiver and its one container
    /// argument; the call site owns the joined or equal origin.
    static boolean isCombinationMember(
            final Stmt.ClassDecl declaration, final Token name, final FunctionDescriptor descriptor) {
        final var element = admittedParameter(declaration.typeParameters());
        return element != null && admitsCombinationMember(declaration, element, name, descriptor);
    }

    /// ZEP-0237 stage 5: the two multi-source combinators. `concat` joins the two input origins and
    /// `zip` requires them to be equal, so each takes one container of the same element and returns
    /// the container itself. The affine shapes stay out of this slice, because combining affine
    /// inputs needs a transfer rule they do not have.
    private static boolean admitsCombinationMember(
            final Stmt.ClassDecl declaration,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor) {
        final var combinator = name.lexeme();
        if (!combinator.equals("concat") && !combinator.equals("zip")) return false;
        if (element.admitsOnceArguments()) return false;
        if (descriptor.arity() != 1) return false;
        final var sameElement = Set.of(element);
        final var argument = descriptor.parameters().getFirst();
        if (!isOwnContainerOf(declaration, argument, sameElement)) return false;
        return isOwnContainerOf(declaration, descriptor.returnType(), sameElement);
    }

    /// Whether the type is the declaration's own application whose argument mentions only the given
    /// parameters, so a `concat` emits the same container shape it takes in.
    private static boolean isOwnContainerOf(
            final Stmt.ClassDecl declaration, final TypeDescriptor type, final Set<TypeParameterDescriptor> admitted) {
        var target = type;
        while (true) {
            if (target instanceof com.maruseron.zeron.domain.NullableDescriptor nullable) {
                target = nullable.baseType();
            } else if (target instanceof ReferenceDescriptor reference) {
                target = reference.baseType();
            } else {
                break;
            }
        }
        if (!(target instanceof GenericDescriptor generic)) return false;
        if (!generic.baseType().name().equals(declaration.name().lexeme())) return false;
        if (generic.typeParameters().size() != 1) return false;
        final var argument = generic.typeParameters().getFirst();
        return admitted.stream()
                .anyMatch(parameter -> TypeSubstitution.containsAnyTypeParameter(argument, Set.of(parameter)));
    }

    /// Whether the result is the container's own type parameterized only by member type parameters,
    /// which is the `map`/`flatMap` result shape.
    private static boolean isOwnContainerResult(
            final Stmt.ClassDecl declaration, final TypeParameterDescriptor element, final TypeDescriptor result) {
        final var target = result instanceof ReferenceDescriptor reference ? reference.baseType() : result;
        if (!(target instanceof GenericDescriptor generic)) return false;
        if (!generic.baseType().name().equals(declaration.name().lexeme())) return false;
        return generic.typeParameters().stream()
                .noneMatch(argument -> TypeSubstitution.containsAnyTypeParameter(argument, Set.of(element)));
    }

    /// Whether the result is an ordinary scalar such as `fold`'s accumulator or `Unit`.
    private static boolean isNonElementScalarResult(
            final TypeParameterDescriptor element, final TypeDescriptor result) {
        if (result instanceof FunctionDescriptor) return false;
        if (isCollection(result)) return false;
        return !TypeSubstitution.containsAnyTypeParameter(result, Set.of(element));
    }

    private static boolean takesElementCallback(
            final FunctionDescriptor descriptor, final TypeParameterDescriptor element) {
        for (final var parameter : descriptor.parameters()) {
            if (!(parameter instanceof FunctionDescriptor callback)) continue;
            for (int index = 0; index < callback.arity(); index++) {
                if (callback.parameters().get(index).equals(element)) return true;
            }
        }
        return false;
    }

    private static void rejectAffineFilter(final ResolutionContext context, final Token where) {
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.UNSUPPORTED_ADMITTED_CONTAINER_MEMBER,
                where,
                "'filter' on an affine container requires a 'borrow' predicate because a reusable "
                        + "predicate may retain an element that is kept or dropped."));
    }

    private static boolean rejectUnsupportedInputs(
            final ResolutionContext context,
            final String container,
            final TypeParameterDescriptor element,
            final Token name,
            final FunctionDescriptor descriptor,
            final Set<TypeParameterDescriptor> parameters) {
        for (final var parameter : descriptor.parameters()) {
            if (parameter instanceof FunctionDescriptor) {
                reject(context, name, container, "a callback-taking member");
                return true;
            }
            if (TypeSubstitution.containsAnyTypeParameter(parameter, parameters)) {
                reject(context, name, container, "a member that takes the element");
                return true;
            }
        }
        return false;
    }

    private static TypeDescriptor scalarResult(
            final ResolutionContext context,
            final String container,
            final Token name,
            final FunctionDescriptor descriptor) {
        final var result = descriptor.returnType();
        final var scalar = result instanceof ReferenceDescriptor reference ? reference.baseType() : result;
        if (scalar instanceof FunctionDescriptor) {
            reject(context, name, container, "a function-returning member");
            return null;
        }
        if (isCollection(scalar)) {
            reject(context, name, container, "a collection-returning member");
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

    private static void reject(
            final ResolutionContext context, final Token where, final String container, final String shape) {
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.UNSUPPORTED_ADMITTED_CONTAINER_MEMBER,
                where,
                "Admitted container '" + container + "' may not declare " + shape
                        + ". A read-only admitted container supports immutable storage, non-empty "
                        + "construction, element-returning accessors, and independent 'borrow' "
                        + "observations; it cannot publish, transform, or consume several elements."));
    }
}
