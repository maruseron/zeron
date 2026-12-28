package com.maruseron.zeron.diagnostic;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/// The authoritative lint registry (ZEP-0221). A code is the only stable configuration identity;
/// names are documentation and message metadata. The catalog owns severity and the explanation
/// resource, while this registry owns the group and default lint level.
public final class LintRegistry {
    private static final List<LintRule> RULES = List.of(
            rule(DiagnosticCatalog.ANONYMOUS_WITNESS_DEPRECATED, "anonymous-witness-deprecated",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_LOCAL_VARIABLE, "unused-local-variable",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_IMPORT, "unused-import",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_FUNCTION, "unused-function",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNREACHABLE_STATEMENT, "unreachable-statement",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNNECESSARY_MUTABLE_PROJECTION, "unnecessary-mutable-projection",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.WHILE_TRUE_LOOP, "while-true-loop",
                    LintGroup.STYLISTIC, LintLevel.WARN),
            rule(DiagnosticCatalog.SHADOWED_LOCAL, "shadowed-local",
                    LintGroup.STYLISTIC, LintLevel.WARN),
            rule(DiagnosticCatalog.NULLABLE_RETURN_TYPE, "nullable-return-type",
                    LintGroup.STYLISTIC, LintLevel.WARN),
            rule(DiagnosticCatalog.DIRECT_TASK_VALUE, "direct-task-value",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.DO_OVER_STREAM, "do-over-stream",
                    LintGroup.STYLISTIC, LintLevel.WARN),
            rule(DiagnosticCatalog.CONSTANT_TRY_NEW_ALWAYS_NONE, "constant-try-new-always-none",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.NEVER_REASSIGNED_MUT, "never-reassigned-mut",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_PARAMETER, "unused-parameter",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_PRIVATE_TYPE, "unused-private-type",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_PRIVATE_MEMBER, "unused-private-member",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.REDUNDANT_CONDITION, "redundant-condition",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.SELF_COMPARISON, "self-comparison",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.REDUNDANT_OPERATION, "redundant-operation",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.SUSPICIOUS_INTEGER_OPERATION, "suspicious-integer-operation",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.NAN_COMPARISON, "nan-comparison",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.FLOAT_EQUALITY, "float-equality",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.ORPHAN_EXPRESSION_STATEMENT, "orphan-expression-statement",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNRELEASED_DISPOSABLE, "unreleased-disposable",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.POINTLESS_ASSIGNMENT, "pointless-assignment",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.DEAD_STORE, "dead-store",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_TYPE_PARAMETER, "unused-type-parameter",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.REDUNDANT_NULL_CHECK, "redundant-null-check",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.NULLABLE_LOCAL_ALWAYS_NONNULL, "nullable-local-always-nonnull",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.NULLABLE_LOCAL_NEVER_NONNULL, "nullable-local-never-nonnull",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNCONDITIONAL_DIRECT_RECURSION, "unconditional-direct-recursion",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.DUPLICATE_IF_CONDITION, "duplicate-if-condition",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.DUPLICATE_IF_BRANCH, "duplicate-if-branch",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.EMPTY_LOOP_BODY, "empty-loop-body",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.EMPTY_STATEMENT, "empty-statement",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.IMPOSSIBLE_LENGTH_COMPARISON, "impossible-length-comparison",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNNECESSARY_EFFECT_HANDLER, "unnecessary-effect-handler",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.EMPTY_EFFECT_CASE, "empty-effect-case",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.PRIVATE_TYPE_LEAK, "private-type-leak",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_SUM_CASE, "unused-sum-case",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_CONSTANT, "unused-constant",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_EFFECT_ROW_ALIAS, "unused-effect-row-alias",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.UNUSED_PERFORMS_CLAUSE, "unused-performs-clause",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.USED_UNDERSCORE_BINDING, "used-underscore-binding",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.EMPTY_BLOCK, "empty-block",
                    LintGroup.STYLISTIC, LintLevel.ALLOW),
            rule(DiagnosticCatalog.REDUNDANT_PARENTHSES, "redundant-parentheses",
                    LintGroup.STYLISTIC, LintLevel.WARN),
            rule(DiagnosticCatalog.REDUNDANT_ELSE_AFTER_RETURN, "redundant-else-after-return",
                    LintGroup.STYLISTIC, LintLevel.WARN),
            rule(DiagnosticCatalog.REDUNDANT_TYPE_ANNOTATION, "redundant-type-annotation",
                    LintGroup.STYLISTIC, LintLevel.ALLOW),
            rule(DiagnosticCatalog.LENGTH_COMPARISON_STYLE, "length-comparison-style",
                    LintGroup.STYLISTIC, LintLevel.ALLOW),
            rule(DiagnosticCatalog.BOOLEAN_IF, "boolean-if",
                    LintGroup.PEDANTIC, LintLevel.ALLOW),
            rule(DiagnosticCatalog.REDUNDANT_UNIT_RETURN, "redundant-unit-return",
                    LintGroup.PEDANTIC, LintLevel.ALLOW),
            rule(DiagnosticCatalog.DEAD_EFFECT_CASE, "dead-effect-case",
                    LintGroup.CORRECTNESS, LintLevel.WARN),
            rule(DiagnosticCatalog.DISCARDED_TASK_HANDLE, "discarded-task-handle",
                    LintGroup.CORRECTNESS, LintLevel.WARN));

    private static final Map<DiagnosticCode, LintRule> RULES_BY_CODE;
    private static final Map<String, LintRule> RULES_BY_NAME;

    static {
        final var byCode = new LinkedHashMap<DiagnosticCode, LintRule>();
        final var byName = new LinkedHashMap<String, LintRule>();
        for (final var rule : RULES) {
            if (byCode.putIfAbsent(rule.code(), rule) != null) {
                throw new ExceptionInInitializerError("Duplicate lint code: " + rule.code());
            }
            if (byName.putIfAbsent(rule.name(), rule) != null) {
                throw new ExceptionInInitializerError("Duplicate lint name: " + rule.name());
            }
        }
        RULES_BY_CODE = Map.copyOf(byCode);
        RULES_BY_NAME = Map.copyOf(byName);
    }

    private LintRegistry() {}

    public static List<LintRule> rules() {
        return RULES;
    }

    public static Optional<LintRule> find(final DiagnosticCode code) {
        return Optional.ofNullable(RULES_BY_CODE.get(code));
    }

    public static Optional<LintRule> find(final String code) {
        if (code == null || !code.matches("ZR[0-9]{4}")) return Optional.empty();
        return find(new DiagnosticCode(code));
    }

    public static Optional<LintRule> findByName(final String name) {
        return Optional.ofNullable(RULES_BY_NAME.get(name));
    }

    public static boolean isLint(final DiagnosticCode code) {
        return RULES_BY_CODE.containsKey(code);
    }

    public static Optional<LintGroup> group(final String name) {
        return LintGroup.fromManifestName(name);
    }

    private static LintRule rule(final DiagnosticCatalog.Entry entry,
                                 final String name,
                                 final LintGroup group,
                                 final LintLevel defaultLevel) {
        return new LintRule(entry.code(), name, group, defaultLevel);
    }
}
