package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.ReceiverContext;
import com.maruseron.zeron.domain.TypeDescriptor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/// ZEP-0253: receiver-context variant keys, applicability, and exact-context-first selection.
public final class ReceiverVariants {
    private static final List<ReceiverContext> FALLBACK_ORDER = List.of(
            ReceiverContext.BORROW, ReceiverContext.ORDINARY, ReceiverContext.SCOPED,
            ReceiverContext.ONCE, ReceiverContext.SCOPED_ONCE);

    private ReceiverVariants() {}

    /// Packs a bound-local method slot into the per-parameter evidence slot key, so two bounds
    /// whose contract closures number methods independently cannot alias each other.
    public static int evidenceSlotKey(final int boundIndex, final int slotIndex) {
        return boundIndex * 65_536 + slotIndex;
    }

    public record Selection<T>(T selected, boolean ambiguous, ReceiverContext receiver,
                               List<ReceiverContext> available,
                               List<ReceiverContext> applicable) {
        public boolean found() {
            return selected != null;
        }
    }

    /// The receiver context of an expression from its declared binding mode. The exact-context
    /// selection uses the receiver's declared qualification, not the variant being called.
    public static ReceiverContext receiverContext(final ResolutionContext context,
                                                  final Expr receiver,
                                                  final TypeDescriptor receiverType) {
        final var scoped = context.scopedFlow.originOf(receiver) != null
                || ContainerQualifiers.isScoped(receiverType);
        final var once = context.affinityFlow.isAffine(receiver)
                || ContainerQualifiers.isOnce(receiverType);
        final var borrow = context.affinityFlow.isBorrowed(receiver);
        return ReceiverContext.of(scoped, once, borrow);
    }

    /// Whether a variant with `variant` context can be called on a receiver in `receiver` context
    /// under the existing sealing and borrowing rules. Exact-context matching is handled before
    /// this fallback test.
    public static boolean applicable(final ReceiverContext receiver,
                                     final ReceiverContext variant) {
        return switch (receiver) {
            case ORDINARY, SCOPED -> true;
            case BORROW -> !variant.consuming();
            case ONCE, SCOPED_ONCE -> variant.borrow() || variant.consuming();
        };
    }

    /// Selects one candidate by exact context first, then by the deterministic least-restrictive
    /// fallback order. Ties are reported as ambiguous rather than resolved by declaration order.
    public static <T> Selection<T> select(final List<T> candidates,
                                          final ReceiverContext receiver,
                                          final Function<T, FunctionDescriptor> descriptorOf,
                                          final Function<T, String> nameOf) {
        final var available = new ArrayList<ReceiverContext>();
        final var applicable = new ArrayList<T>();
        for (final var candidate : candidates) {
            final var context = descriptorOf.apply(candidate).receiverContext();
            if (!available.contains(context)) available.add(context);
            if (applicable(receiver, context)) applicable.add(candidate);
        }
        final var exact = candidates.stream()
                .filter(candidate -> descriptorOf.apply(candidate).receiverContext() == receiver)
                .toList();
        if (exact.size() > 1) {
            return new Selection<>(null, true, receiver, List.copyOf(available),
                    contexts(applicable, descriptorOf));
        }
        if (exact.size() == 1) {
            return new Selection<>(exact.getFirst(), false, receiver, List.copyOf(available),
                    contexts(applicable, descriptorOf));
        }
        if (applicable.isEmpty()) {
            return new Selection<>(null, false, receiver, List.copyOf(available), List.of());
        }
        final var ranked = applicable.stream()
                .sorted(Comparator.comparingInt(candidate ->
                        FALLBACK_ORDER.indexOf(descriptorOf.apply(candidate).receiverContext())))
                .toList();
        final var bestContext = descriptorOf.apply(ranked.getFirst()).receiverContext();
        final var best = ranked.stream()
                .filter(candidate -> descriptorOf.apply(candidate).receiverContext() == bestContext)
                .toList();
        if (best.size() > 1) {
            return new Selection<>(null, true, receiver, List.copyOf(available),
                    contexts(applicable, descriptorOf));
        }
        return new Selection<>(best.getFirst(), false, receiver, List.copyOf(available),
                contexts(applicable, descriptorOf));
    }

    private static <T> List<ReceiverContext> contexts(
            final List<T> candidates, final Function<T, FunctionDescriptor> descriptorOf) {
        final var result = new ArrayList<ReceiverContext>();
        for (final var candidate : candidates) {
            final var context = descriptorOf.apply(candidate).receiverContext();
            if (!result.contains(context)) result.add(context);
        }
        return List.copyOf(result);
    }

    /// The stable JVM method name for a contract or class method. Only members that belong to a
    /// receiver-context family or satisfy a contract family use context suffixes; standalone
    /// qualified methods keep their existing name (ZEP-0253 compatibility rule).
    public static String jvmName(final ResolutionContext context, final Stmt.ContractDecl owner,
                                 final String sourceName, final ReceiverContext receiverContext) {
        return jvmName(context.contracts, context.classes, owner, sourceName, receiverContext);
    }

    public static String jvmName(final ResolutionContext context, final Stmt.ClassDecl owner,
                                 final String sourceName, final ReceiverContext receiverContext) {
        return jvmName(context.contracts, context.classes, owner, sourceName, receiverContext);
    }

    public static String jvmName(final ResolutionContext context, final String ownerName,
                                 final String sourceName, final ReceiverContext receiverContext) {
        return jvmName(context.contracts, context.classes, ownerName, sourceName, receiverContext);
    }

    public static String jvmName(final ResolutionResult resolution, final Stmt.ContractDecl owner,
                                 final String sourceName, final ReceiverContext receiverContext) {
        return jvmName(resolution.contracts(), resolution.classes(), owner, sourceName,
                receiverContext);
    }

    public static String jvmName(final ResolutionResult resolution, final Stmt.ClassDecl owner,
                                 final String sourceName, final ReceiverContext receiverContext) {
        return jvmName(resolution.contracts(), resolution.classes(), owner, sourceName,
                receiverContext);
    }

    public static String jvmName(final ResolutionResult resolution, final String ownerName,
                                 final String sourceName, final ReceiverContext receiverContext) {
        return jvmName(resolution.contracts(), resolution.classes(), ownerName, sourceName,
                receiverContext);
    }

    private static String jvmName(final java.util.Map<String, Stmt.ContractDecl> contracts,
                                  final java.util.Map<String, Stmt.ClassDecl> classes,
                                  final Stmt.ContractDecl owner, final String sourceName,
                                  final ReceiverContext receiverContext) {
        if (receiverContext.ordinary()) return sourceName;
        final var root = new Stmt.ContractUse(owner.name(), owner.typeParameters().stream()
                .map(argument -> (TypeDescriptor) argument).toList());
        final var family = ContractComposition.closure(contracts, root).stream()
                .flatMap(applied -> applied.declaration().methods().stream())
                .filter(method -> method.name().lexeme().equals(sourceName))
                .map(method -> method.typeDescriptor().receiverContext())
                .distinct()
                .count() > 1;
        return family ? receiverContext.jvmName(sourceName) : sourceName;
    }

    private static String jvmName(final java.util.Map<String, Stmt.ContractDecl> contracts,
                                  final java.util.Map<String, Stmt.ClassDecl> classes,
                                  final Stmt.ClassDecl owner, final String sourceName,
                                  final ReceiverContext receiverContext) {
        if (receiverContext.ordinary()) return sourceName;
        final var classFamily = owner.methods().stream()
                .filter(method -> method.name().lexeme().equals(sourceName))
                .map(method -> method.typeDescriptor().receiverContext())
                .distinct()
                .count() > 1;
        final var contractClosure = ContractComposition.forClass(contracts, owner);
        final var contractFamily = contractClosure.stream()
                .flatMap(applied -> applied.declaration().methods().stream())
                .filter(method -> method.name().lexeme().equals(sourceName))
                .map(method -> method.typeDescriptor().receiverContext())
                .distinct()
                .count() > 1;
        return classFamily || contractFamily ? receiverContext.jvmName(sourceName) : sourceName;
    }

    private static String jvmName(final java.util.Map<String, Stmt.ContractDecl> contracts,
                                  final java.util.Map<String, Stmt.ClassDecl> classes,
                                  final String ownerName, final String sourceName,
                                  final ReceiverContext receiverContext) {
        if (receiverContext.ordinary()) return sourceName;
        final var contract = contracts.get(ownerName);
        if (contract != null) return jvmName(contracts, classes, contract, sourceName,
                receiverContext);
        final var declaration = classes.get(ownerName);
        if (declaration != null) return jvmName(contracts, classes, declaration, sourceName,
                receiverContext);
        return sourceName;
    }

    public static String contextList(final List<ReceiverContext> contexts) {
        if (contexts.isEmpty()) return "none";
        return String.join(", ", contexts.stream().map(ReceiverContext::displayName).toList());
    }

    public static <T> String noVariantMessage(final String operation, final ReceiverContext receiver,
                                              final List<ReceiverContext> available) {
        return "No applicable receiver-context variant of '" + operation + "' for a '"
                + receiver.displayName() + "' receiver. Available variants: "
                + contextList(available) + ".";
    }

    public static <T> String ambiguousMessage(final String operation, final ReceiverContext receiver) {
        return "Ambiguous receiver-context variants of '" + operation + "' for a '"
                + receiver.displayName() + "' receiver.";
    }
}
