package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;

/// ZEP-0198 result-form policy. One place decides whether a surface emits `void` for an exactly
/// non-nullable `Unit` result, so a stage flips the predicate instead of chasing declaration and
/// invocation sites separately.
///
/// Stages 0 and 1 wired every site to this policy without lowering anything. Stage 3 flips
/// [#lowersSurface] for `FUNCTION` and `ENTRY` together, since `main` is a top-level function.
/// Stage 4 adds `METHOD` for class methods, setters, and extension methods. Stage 5 adds
/// `CONTRACT` and lets a class method or property that satisfies a contract flip with the
/// contract interface and its dispatch sites.
final class UnitAbi {
    private UnitAbi() {
    }

    /// The declaration surfaces that can be switched to a `void` result, in the order the recorded
    /// stages enable them.
    enum Surface {
        /// A launchable `main` and the runner that invokes it.
        ENTRY,
        /// An ordinary top-level function, including its default-argument and HKT wrappers.
        FUNCTION,
        /// A class method or extension method, including a property setter and its wrappers.
        METHOD,
        /// A contract method, its default body, and an implementing class bridge.
        CONTRACT,
        /// An external declaration whose host binding returns Java `void`.
        EXTERNAL
    }

    /// Whether exact-`Unit` results of this surface are emitted as `void`. Stage 3 flips the
    /// top-level function surface and the entry together, because `main` is a top-level function.
    /// Stage 4 flips class methods, setters, and extensions.
    static boolean lowersSurface(final Surface surface) {
        return switch (surface) {
            case ENTRY, FUNCTION, METHOD, CONTRACT, EXTERNAL -> true;
        };
    }

    /// Whether this declaration is eligible for the result flip on its own shape. A generic or
    /// evidenced function erases its result, so its descriptor and erased call sites must keep the
    /// reference (the ZEP lists this under §1). Default-argument wrappers and variadic call sites
    /// follow the same result decision as their declaration, so they flip with it.
    static boolean isLowerableFunction(final FunctionDescriptor function) {
        return TypeDescriptor.isVoidResult(function.returnType())
                && !function.isGeneric()
                && function.hiddenEvidenceCount() == 0
                && function.hiddenDescriptorCount() == 0;
    }

    /// The declaration's emitted result form. A source `main` is the entry surface, which flips
    /// with its runner rather than through the ordinary declaration predicate. Stage 3 covers
    /// ordinary top-level functions. Stage 4 adds extensions; class methods go through
    /// [#emitsVoidMethod] so an implementing class method flips with its contract interface.
    static boolean emitsVoidResult(final Stmt.FunctionDeclaration declaration,
                                   final FunctionDescriptor function) {
        if (declaration.name().lexeme().equals("main")) return false;
        return switch (declaration) {
            case Stmt.Function source -> !source.name().lexeme().startsWith("$zeron$witness$")
                    && isLowerableFunction(function) && lowersSurface(Surface.FUNCTION);
            case Stmt.ExtensionMethod extension -> isLowerableFunction(function)
                    && lowersSurface(Surface.METHOD);
            case Stmt.ExternalFunction external -> false;
            case Stmt.Method _ -> false;
        };
    }

    /// Context-aware form used by a site that can see the resolved host binding. An external
    /// declaration flips only when its Java target returns `void`; a host method whose signature
    /// literally returns `zeron.lang.Unit` keeps the reference form (ZEP-0198 §6).
    static boolean emitsVoidResult(final CompilationContext context,
                                   final Stmt.FunctionDeclaration declaration,
                                   final FunctionDescriptor function) {
        return declaration instanceof Stmt.ExternalFunction external
                ? emitsVoidExternal(context, external, function)
                : emitsVoidResult(declaration, function);
    }

    /// Whether an external declaration's wrapper emits `void`. Intrinsic bindings keep the
    /// reference form, because their emitted result comes from the intrinsic path rather than a
    /// host method descriptor.
    static boolean emitsVoidExternal(final CompilationContext context,
                                     final Stmt.ExternalFunction declaration,
                                     final FunctionDescriptor function) {
        if (!lowersSurface(Surface.EXTERNAL) || !isLowerableFunction(function)) return false;
        final var binding = context.resolution.externalFunctionBinding(declaration);
        final var descriptor = switch (binding.target()) {
            case FunctionBindingRegistry.StaticMethod target -> target.descriptor();
            case FunctionBindingRegistry.InstanceMethod target -> target.descriptor();
            case FunctionBindingRegistry.StaticFieldInstanceMethod target ->
                    target.methodDescriptor();
            case FunctionBindingRegistry.IntrinsicBinding _ -> null;
        };
        return descriptor != null && descriptor.returnType().equals(ConstantDescs.CD_void);
    }

    /// Whether a class method emits a `void` result. Stage 5 makes a method that implements a
    /// contract method flip together with the contract interface and its dispatch sites.
    static boolean emitsVoidMethod(final CompilationContext context,
                                   final Stmt.ClassDecl owner,
                                   final Stmt.Method method,
                                   final FunctionDescriptor function) {
        return lowersSurface(Surface.METHOD) && isLowerableFunction(function);
    }

    /// Whether a property setter emits a `void` result. Stage 5 flips a property that satisfies a
    /// contract property together with the contract interface.
    static boolean emitsVoidSetter(final CompilationContext context,
                                   final Stmt.ClassDecl owner,
                                   final Stmt.Property property) {
        final var setterType = TypeDescriptor.functionOf(
                Stmt.propertySetterName(property.name().lexeme()), TypeDescriptor.ofUnit(),
                property.type());
        return lowersSurface(Surface.METHOD) && isLowerableFunction((FunctionDescriptor) setterType);
    }

    /// Call-site form of [#emitsVoidSetter] for a named property. A contract property is decided
    /// by the contract surface, and an unknown property keeps the reference form.
    static boolean emitsVoidSetter(final CompilationContext context,
                                   final String ownerName,
                                   final String propertyName) {
        final var owner = context.resolution.classes().get(ownerName);
        if (owner != null) {
            final var property = owner.properties().stream()
                    .filter(candidate -> candidate.name().lexeme().equals(propertyName))
                    .findFirst()
                    .orElse(null);
            return property != null && emitsVoidSetter(context, owner, property);
        }
        final var contract = context.resolution.contracts().get(ownerName);
        if (contract == null) return false;
        return contract.properties().stream()
                .filter(candidate -> candidate.name().lexeme().equals(propertyName))
                .findFirst()
                .map(UnitAbi::emitsVoidContractProperty)
                .orElse(false);
    }

    /// Whether a contract method declares a `void` result. A generic contract method erases its
    /// invocation shape, so it keeps the reference form like a generic function.
    static boolean emitsVoidContractMethod(final Stmt.ContractMethod method) {
        final var type = method.typeDescriptor();
        return lowersSurface(Surface.CONTRACT)
                && TypeDescriptor.isVoidResult(type.returnType())
                && !type.isGeneric()
                && type.hiddenEvidenceCount() == 0
                && type.hiddenDescriptorCount() == 0;
    }

    /// Whether a contract property declares a `void` setter. A mutating contract property has the
    /// exact `Unit` setter result, so it flips with the contract surface.
    static boolean emitsVoidContractProperty(final Stmt.ContractProperty property) {
        return lowersSurface(Surface.CONTRACT) && property.isMutating();
    }

    /// The result descriptor of a launchable `main`. The declaration and the generated runner both
    /// read this, so they cannot disagree.
    static ClassDesc entryResultDescriptor() {
        return lowersSurface(Surface.ENTRY)
                ? ConstantDescs.CD_void
                : ClassDesc.of("zeron.lang.Unit");
    }
}
