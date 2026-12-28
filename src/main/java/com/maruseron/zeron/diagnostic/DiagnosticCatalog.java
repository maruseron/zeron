package com.maruseron.zeron.diagnostic;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class DiagnosticCatalog {
    public record Entry(DiagnosticCode code, String title, Severity severity, String explanationResource) {
        public Entry {
            Objects.requireNonNull(code);
            Objects.requireNonNull(title);
            Objects.requireNonNull(severity);
            Objects.requireNonNull(explanationResource);
        }
    }

    public static final Entry UNEXPECTED_CHARACTER =
            entry("ZR1001", "Unexpected character");
    public static final Entry UNTERMINATED_STRING =
            entry("ZR1002", "Unterminated string literal");
    public static final Entry UNTERMINATED_BLOCK_COMMENT =
            entry("ZR1003", "Unterminated block comment");
    public static final Entry INTEGER_LITERAL_OUT_OF_RANGE =
            entry("ZR1004", "Numeric literal out of range");
    public static final Entry INVALID_CHARACTER_LITERAL =
            entry("ZR1005", "Invalid character literal");
    public static final Entry INVALID_NUMERIC_LITERAL =
            entry("ZR1006", "Invalid numeric literal");
    public static final Entry INVALID_STRING_ESCAPE =
            entry("ZR1007", "Invalid string escape");

    public static final Entry EXPECTED_SYNTAX =
            entry("ZR1101", "Expected syntax");
    public static final Entry INVALID_DECLARATION =
            entry("ZR1102", "Invalid declaration");
    public static final Entry INVALID_VISIBILITY =
            entry("ZR1103", "Invalid visibility");
    public static final Entry INVALID_EXTERNAL_FUNCTION_DECLARATION =
            entry("ZR1104", "Invalid external function declaration");
    public static final Entry INVALID_GENERIC_DECLARATION =
            entry("ZR1105", "Invalid generic declaration");
    public static final Entry TOO_MANY_PARAMETERS_OR_ARGUMENTS =
            entry("ZR1106", "Too many parameters or arguments");
    public static final Entry DUPLICATE_DECLARATION_COMPONENT =
            entry("ZR1107", "Duplicate declaration component");
    public static final Entry INVALID_DECLARATION_STRUCTURE =
            entry("ZR1108", "Invalid declaration structure");
    public static final Entry INVALID_PROPERTY_DECLARATION =
            entry("ZR1109", "Invalid property declaration");
    public static final Entry INVALID_SEALED_CONTRACT_DECLARATION =
            entry("ZR1110", "Invalid sealed contract declaration");
    public static final Entry INVALID_ARRAY_TYPE_OR_LITERAL =
            entry("ZR1111", "Invalid array type or literal");
    public static final Entry CONTROL_STATEMENT_OUTSIDE_CONTEXT =
            entry("ZR1112", "Control statement outside its context");
    public static final Entry INVALID_ASSIGNMENT_FORM =
            entry("ZR1113", "Invalid assignment form");
    public static final Entry INVALID_MATCH_EXPRESSION =
            entry("ZR1114", "Invalid match expression");
    public static final Entry INVALID_PIPELINE_OPERATION = 
            entry("ZR1115", "Invalid for expression operation");
    public static final Entry INVALID_CONTRACT_MEMBER =
            entry("ZR1116", "Invalid contract member declaration");
    public static final Entry MATCH_EFFECT_ARM_ORDER =
            entry("ZR1117", "Value case follows effect case");
    public static final Entry MATCH_REQUIRES_VALUE_CASE =
            entry("ZR1118", "Match expression requires a value case");

    public static final Entry NAME_NOT_FOUND =
            entry("ZR2001", "Name not found");
    public static final Entry DUPLICATE_OR_CONFLICTING_NAME =
            entry("ZR2002", "Duplicate or conflicting name");
    public static final Entry INVALID_OR_CONFLICTING_IMPORT =
            entry("ZR2003", "Invalid or conflicting import");
    public static final Entry INACCESSIBLE_DECLARATION =
            entry("ZR2004", "Inaccessible declaration");
    public static final Entry INVALID_GENERIC_USE_OR_INFERENCE =
            entry("ZR2005", "Invalid generic use");
    public static final Entry ARGUMENT_OR_PARAMETER_COUNT_MISMATCH =
            entry("ZR2006", "Argument or parameter count mismatch");
    public static final Entry UNSUPPORTED_OR_INVALID_JAVA_INTEROP =
            entry("ZR2007", "Invalid Java interop binding");
    public static final Entry INVALID_SEALED_CONTRACT_OR_MATCH =
            entry("ZR2008", "Invalid match expression");
    public static final Entry INVALID_MEMBER_ACCESS =
            entry("ZR2009", "Invalid member access");
    public static final Entry INVALID_OPERATOR_CAST_OR_TYPE_TEST =
            entry("ZR2010", "Invalid operator, cast, or type test");
    public static final Entry INVALID_CONTROL_FLOW_OR_INITIALIZATION_FLOW =
            entry("ZR2011", "Invalid control flow or initialization flow");
    public static final Entry MUTATION_NOT_PERMITTED =
            entry("ZR2012", "Mutation is not permitted");
    public static final Entry NULLABLE_VALUE_REQUIRES_HANDLING =
            entry("ZR2013", "Nullable value requires handling");
    public static final Entry TYPE_MISMATCH_OR_FAILED_INFERENCE =
            entry("ZR2014", "Type mismatch");
    public static final Entry INVALID_DECLARATION_OR_PROGRAM_STRUCTURE =
            entry("ZR2015", "Invalid declaration shape");
    public static final Entry TOP_LEVEL_INITIALIZATION_CYCLE =
            entry("ZR2016", "Top-level initialization cycle");
    public static final Entry INVALID_INITIALIZER =
            entry("ZR2017", "Invalid initializer");
    public static final Entry INVALID_PATTERN_OUTPUT_ASSIGNMENT =
            entry("ZR2018", "Invalid pattern output assignment");
    public static final Entry INCOMPLETE_NAMED_CONSTRUCTOR =
            entry("ZR2019", "Named constructor does not return an instance");
    public static final Entry INVALID_ITERABLE =
            entry("ZR2020", "Invalid iteration source");
    public static final Entry INVALID_COLLECTOR =
            entry("ZR2021", "Invalid collection sink");
    public static final Entry GENERIC_INFERENCE_FAILURE =
            entry("ZR2022", "Generic type inference failed");
    public static final Entry TYPE_INFERENCE_FAILURE =
            entry("ZR2023", "Type inference failed");
    public static final Entry UNSUPPORTED_JAVA_INTEROP_FEATURE =
            entry("ZR2024", "Unsupported Java interop feature");
    public static final Entry NULLABLE_TYPE_PARAMETER_REQUIRES_NULL_CHECK =
            entry("ZR2025", "Nullable type-parameter value requires a null check");
    public static final Entry HASHABLE_HASH_RETURN_TYPE =
            entry("ZR2026", "Hashable.hash must return Long");
    public static final Entry UNSAFE_HOST_ACCESS_REQUIRED =
            entry("ZR2027", "Direct Java access requires unsafe");
    public static final Entry INTRINSIC_HELPER_OUTSIDE_STDLIB =
            entry("ZR2028", "Intrinsic helper declared outside the standard library");
    public static final Entry INVALID_EFFECT_DECLARATION =
            entry("ZR2029", "Invalid effect declaration");
    public static final Entry INVALID_NUMERIC_LITERAL_SUFFIX =
            entry("ZR2030", "Invalid numeric literal suffix");
    public static final Entry STDLIB_PROTOCOL_CONTRACT_UNSATISFIED =
            entry("ZR2031", "Standard-library protocol contract not satisfied");
    public static final Entry INCOMPLETE_CONTRACT_IMPLEMENTATION =
            entry("ZR2032", "Incomplete contract implementation");
    public static final Entry INVALID_DERIVED_WITNESS =
            entry("ZR2033", "Invalid derived contract witness");
    public static final Entry INVALID_TOP_LEVEL_VALUE =
            entry("ZR2034", "Invalid top-level value declaration");
    public static final Entry INVALID_OPENING_PATTERN =
            entry("ZR2035", "Invalid opening pattern or existential type");
    public static final Entry INVALID_REIFIED_TYPE_USE =
            entry("ZR2036", "Invalid reified type use");
    public static final Entry INVALID_WITNESS_DECLARATION =
            entry("ZR2037", "Invalid contract witness declaration");
    public static final Entry MISSING_OR_AMBIGUOUS_WITNESS =
            entry("ZR2038", "Missing or ambiguous contract witness");
    public static final Entry INVALID_EFFECT_HANDLER_FORM =
            entry("ZR2039", "Invalid effect handler form");
    public static final Entry INVALID_ANNOTATION =
            entry("ZR2040", "Invalid annotation");
    public static final Entry INVALID_SCOPED_VALUE_USE =
            entry("ZR2041", "Invalid scoped-value use");
    public static final Entry INVALID_PATTERN =
            entry("ZR2042", "Invalid pattern");
    public static final Entry GUARDED_CONSTRUCTION_PREDICATE_FALSE =
            entry("ZR2043", "Guarded construction predicate is false");
    public static final Entry GUARDED_CONSTRUCTION_PREDICATE_MISSING =
            entry("ZR2044", "Guarded construction predicate is not exported");
    public static final Entry INVALID_ONCE_VALUE_USE =
            entry("ZR2045", "Invalid once-value use");
    public static final Entry INADMISSIBLE_QUALIFIED_ARGUMENT =
            entry("ZR2046", "Qualified type argument is not admitted");
    public static final Entry UNSUPPORTED_ADMITTED_CONTAINER_MEMBER =
            entry("ZR2047", "Unsupported admitted-container member");
    public static final Entry INVALID_SCOPED_RELATIONSHIP =
            entry("ZR2048", "Invalid scoped relationship");
    public static final Entry AFFINE_CONTAINER_OBSERVATION =
            entry("ZR2049", "Structural equality or hashing on an affine container");
    public static final Entry INVALID_PREDICATE_DECLARATION =
            entry("ZR2050", "Invalid predicate function declaration");
    public static final Entry INVALID_PREDICATE_BODY =
            entry("ZR2051", "Invalid predicate function body");
    public static final Entry PREDICATE_CYCLE =
            entry("ZR2052", "Recursive predicate function call");
    public static final Entry PREDICATE_ARITHMETIC_OVERFLOW =
            entry("ZR2053", "Predicate arithmetic lacks an overflow-safety proof");
    public static final Entry PARAMETER_REFINEMENT_NOT_PROVABLE =
            entry("ZR2054", "Parameter refinement is not provable");
    public static final Entry PARAMETER_REFINEMENT_FALSE =
            entry("ZR2055", "Parameter refinement is false");
    public static final Entry PARAMETER_REFINEMENT_OBSERVATION =
            entry("ZR2056", "Parameter refinement observes mutable state");
    public static final Entry PARAMETER_REFINEMENT_THIS =
            entry("ZR2057", "Parameter refinement references this");
    public static final Entry REFINED_FUNCTION_AS_VALUE =
            entry("ZR2058", "Refined function used as a value");
    public static final Entry UNSUPPORTED_PARAMETER_REFINEMENT_TARGET =
            entry("ZR2059", "Unsupported parameter refinement target");
    public static final Entry INVALID_PARAMETER_REFINEMENT =
            entry("ZR2060", "Invalid parameter refinement");
    public static final Entry INVALID_AGGREGATE_LITERAL =
            entry("ZR2061", "Invalid aggregate literal");
    public static final Entry RETURN_REFINEMENT_NOT_PROVABLE =
            entry("ZR2062", "Return refinement is not provable");
    public static final Entry RETURN_REFINEMENT_FALSE =
            entry("ZR2063", "Return refinement is false");
    public static final Entry UNSUPPORTED_RETURN_REFINEMENT_TARGET =
            entry("ZR2064", "Unsupported return refinement target");
    public static final Entry INVALID_RETURN_REFINEMENT =
            entry("ZR2065", "Invalid return refinement");
    public static final Entry RETURN_REFINEMENT_OBSERVATION =
            entry("ZR2066", "Return refinement observes mutable state");
    public static final Entry RETURN_REFINEMENT_THIS =
            entry("ZR2067", "Return refinement references this");
    public static final Entry CHECKED_IMMUTABILITY_NOT_SATISFIED =
            entry("ZR2068", "Checked immutable class does not satisfy deep immutability");
    public static final Entry INVALID_IMMUTABLE_DECLARATION =
            entry("ZR2069", "Invalid immutable class declaration");
    public static final Entry SHADOWED_EFFECT_CASE =
            entry("ZR2070", "Shadowed effect case");

    public static final Entry GENERATED_PROGRAM_NAME_CONFLICT =
            entry("ZR3001", "Generated program name conflicts with a declared type");
    public static final Entry ANONYMOUS_WITNESS_DEPRECATED =
            warning("ZR3010", "Anonymous witness declarations are deprecated");
    public static final Entry UNUSED_LOCAL_VARIABLE =
            warning("ZR3011", "Unused local variable");
    public static final Entry UNUSED_IMPORT =
            warning("ZR3012", "Unused import");
    public static final Entry UNUSED_FUNCTION =
            warning("ZR3013", "Unused function");
    public static final Entry UNREACHABLE_STATEMENT =
            warning("ZR3014", "Unreachable statement");
    public static final Entry UNNECESSARY_MUTABLE_PROJECTION =
            warning("ZR3015", "Unnecessary mutable projection");
    public static final Entry WHILE_TRUE_LOOP =
            warning("ZR3016", "'while (true)' can be written as 'loop'");
    public static final Entry SHADOWED_LOCAL =
            warning("ZR3017", "Local declaration shadows an outer declaration");
    public static final Entry NULLABLE_RETURN_TYPE =
            warning("ZR3018", "Nullable return type");
    public static final Entry DIRECT_TASK_VALUE =
            warning("ZR3019", "Direct Task.value() bypasses the Await policy");
    public static final Entry CONSTANT_TRY_NEW_ALWAYS_NONE =
            warning("ZR3021", "Guarded construction always returns None");
    public static final Entry DO_OVER_STREAM =
            warning("ZR3020", "`do` over `Stream` duplicates a for-expression");
    public static final Entry NEVER_REASSIGNED_MUT =
            warning("ZR3022", "Mutable local is never reassigned");
    public static final Entry UNUSED_PARAMETER =
            warning("ZR3023", "Unused parameter");
    public static final Entry UNUSED_PRIVATE_TYPE =
            warning("ZR3024", "Unused private type");
    public static final Entry UNUSED_PRIVATE_MEMBER =
            warning("ZR3025", "Unused private member");
    public static final Entry REDUNDANT_CONDITION =
            warning("ZR3026", "Redundant condition");
    public static final Entry SELF_COMPARISON =
            warning("ZR3027", "Suspicious self-comparison");
    public static final Entry REDUNDANT_OPERATION =
            warning("ZR3028", "Redundant operation");
    public static final Entry SUSPICIOUS_INTEGER_OPERATION =
            warning("ZR3029", "Suspicious integer operation");
    public static final Entry NAN_COMPARISON =
            warning("ZR3030", "NaN comparison");
    public static final Entry FLOAT_EQUALITY =
            warning("ZR3031", "Floating-point equality");
    public static final Entry ORPHAN_EXPRESSION_STATEMENT =
            warning("ZR3032", "Orphan expression statement");
    public static final Entry UNRELEASED_DISPOSABLE =
            warning("ZR3033", "Unreleased disposable");
    public static final Entry POINTLESS_ASSIGNMENT =
            warning("ZR3034", "Pointless assignment");
    public static final Entry DEAD_STORE =
            warning("ZR3035", "Dead store");
    public static final Entry UNUSED_TYPE_PARAMETER =
            warning("ZR3036", "Unused type parameter");
    public static final Entry REDUNDANT_NULL_CHECK =
            warning("ZR3037", "Redundant null check");
    public static final Entry NULLABLE_LOCAL_ALWAYS_NONNULL =
            warning("ZR3038", "Nullable local is always non-null");
    public static final Entry NULLABLE_LOCAL_NEVER_NONNULL =
            warning("ZR3039", "Nullable local is never non-null");
    public static final Entry UNCONDITIONAL_DIRECT_RECURSION =
            warning("ZR3040", "Unconditional direct recursion");
    public static final Entry DUPLICATE_IF_CONDITION =
            warning("ZR3041", "Duplicate if condition");
    public static final Entry DUPLICATE_IF_BRANCH =
            warning("ZR3042", "Duplicate if branch");
    public static final Entry EMPTY_LOOP_BODY =
            warning("ZR3044", "Empty loop body");
    public static final Entry EMPTY_STATEMENT =
            warning("ZR3045", "Empty statement");
    public static final Entry IMPOSSIBLE_LENGTH_COMPARISON =
            warning("ZR3046", "Impossible length comparison");
    public static final Entry UNNECESSARY_EFFECT_HANDLER =
            warning("ZR3047", "Unnecessary effect handler");
    public static final Entry EMPTY_EFFECT_CASE =
            warning("ZR3048", "Empty effect case");
    public static final Entry PRIVATE_TYPE_LEAK =
            warning("ZR3049", "Private type leak");
    public static final Entry UNUSED_SUM_CASE =
            warning("ZR3050", "Unused sum case");
    public static final Entry UNUSED_CONSTANT =
            warning("ZR3051", "Unused constant");
    public static final Entry UNUSED_EFFECT_ROW_ALIAS =
            warning("ZR3052", "Unused effect-row alias");
    public static final Entry UNUSED_PERFORMS_CLAUSE =
            warning("ZR3053", "Unused performs clause");
    public static final Entry USED_UNDERSCORE_BINDING =
            warning("ZR3054", "Used underscore binding");
    public static final Entry EMPTY_BLOCK =
            warning("ZR3056", "Empty block");
    public static final Entry REDUNDANT_PARENTHSES =
            warning("ZR3057", "Redundant parentheses");
    public static final Entry REDUNDANT_ELSE_AFTER_RETURN =
            warning("ZR3058", "Redundant else after return");
    public static final Entry REDUNDANT_TYPE_ANNOTATION =
            warning("ZR3060", "Redundant type annotation");
    public static final Entry LENGTH_COMPARISON_STYLE =
            warning("ZR3061", "Length comparison style");
    public static final Entry BOOLEAN_IF =
            warning("ZR3062", "Boolean if expression");
    public static final Entry REDUNDANT_UNIT_RETURN =
            warning("ZR3063", "Redundant Unit return");
    public static final Entry DISCARDED_TASK_HANDLE =
            warning("ZR3064", "Discarded Task handle");
    public static final Entry PARAMETER_REFINEMENT_METADATA_MISSING =
            warning("ZR3065", "Parameter refinement metadata is missing");
    public static final Entry DEAD_EFFECT_CASE =
            warning("ZR3066", "Dead effect case");
    public static final Entry PACKAGE_SOURCE_DIRECTORY_MISMATCH =
            entry("ZR4001", "Package does not match source directory");
    public static final Entry JAVA_COMPILATION_ERROR =
            entry("ZR4002", "Java source compilation error");

    private static final List<Entry> ENTRIES = List.of(
            UNEXPECTED_CHARACTER,
            UNTERMINATED_STRING,
            UNTERMINATED_BLOCK_COMMENT,
            INTEGER_LITERAL_OUT_OF_RANGE,
            INVALID_CHARACTER_LITERAL,
            INVALID_NUMERIC_LITERAL,
            INVALID_STRING_ESCAPE,
            EXPECTED_SYNTAX,
            INVALID_DECLARATION,
            INVALID_VISIBILITY,
            INVALID_EXTERNAL_FUNCTION_DECLARATION,
            INVALID_GENERIC_DECLARATION,
            TOO_MANY_PARAMETERS_OR_ARGUMENTS,
            DUPLICATE_DECLARATION_COMPONENT,
            INVALID_DECLARATION_STRUCTURE,
            INVALID_PROPERTY_DECLARATION,
            INVALID_SEALED_CONTRACT_DECLARATION,
            INVALID_ARRAY_TYPE_OR_LITERAL,
            CONTROL_STATEMENT_OUTSIDE_CONTEXT,
            INVALID_ASSIGNMENT_FORM,
            INVALID_MATCH_EXPRESSION,
            INVALID_PIPELINE_OPERATION,
            INVALID_CONTRACT_MEMBER,
            MATCH_EFFECT_ARM_ORDER,
            MATCH_REQUIRES_VALUE_CASE,
            NAME_NOT_FOUND,
            DUPLICATE_OR_CONFLICTING_NAME,
            INVALID_OR_CONFLICTING_IMPORT,
            INACCESSIBLE_DECLARATION,
            INVALID_GENERIC_USE_OR_INFERENCE,
            ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
            UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
            INVALID_SEALED_CONTRACT_OR_MATCH,
            INVALID_MEMBER_ACCESS,
            INVALID_OPERATOR_CAST_OR_TYPE_TEST,
            INVALID_CONTROL_FLOW_OR_INITIALIZATION_FLOW,
            MUTATION_NOT_PERMITTED,
            NULLABLE_VALUE_REQUIRES_HANDLING,
            TYPE_MISMATCH_OR_FAILED_INFERENCE,
            INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
            TOP_LEVEL_INITIALIZATION_CYCLE,
            INVALID_INITIALIZER,
            INVALID_PATTERN_OUTPUT_ASSIGNMENT,
            INCOMPLETE_NAMED_CONSTRUCTOR,
            INVALID_ITERABLE,
            INVALID_COLLECTOR,
            GENERIC_INFERENCE_FAILURE,
            TYPE_INFERENCE_FAILURE,
            UNSUPPORTED_JAVA_INTEROP_FEATURE,
            NULLABLE_TYPE_PARAMETER_REQUIRES_NULL_CHECK,
            HASHABLE_HASH_RETURN_TYPE,
            UNSAFE_HOST_ACCESS_REQUIRED,
            INTRINSIC_HELPER_OUTSIDE_STDLIB,
            INVALID_EFFECT_DECLARATION,
            INVALID_NUMERIC_LITERAL_SUFFIX,
            STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
            INCOMPLETE_CONTRACT_IMPLEMENTATION,
            INVALID_DERIVED_WITNESS,
            INVALID_TOP_LEVEL_VALUE,
            INVALID_OPENING_PATTERN,
            INVALID_REIFIED_TYPE_USE,
            INVALID_WITNESS_DECLARATION,
            MISSING_OR_AMBIGUOUS_WITNESS,
            INVALID_EFFECT_HANDLER_FORM,
            INVALID_ANNOTATION,
            INVALID_SCOPED_VALUE_USE,
            INVALID_PATTERN,
            GUARDED_CONSTRUCTION_PREDICATE_FALSE,
            GUARDED_CONSTRUCTION_PREDICATE_MISSING,
            INVALID_ONCE_VALUE_USE,
            INADMISSIBLE_QUALIFIED_ARGUMENT,
            UNSUPPORTED_ADMITTED_CONTAINER_MEMBER,
            INVALID_SCOPED_RELATIONSHIP,
            AFFINE_CONTAINER_OBSERVATION,
            INVALID_PREDICATE_DECLARATION,
            INVALID_PREDICATE_BODY,
            PREDICATE_CYCLE,
            PREDICATE_ARITHMETIC_OVERFLOW,
            PARAMETER_REFINEMENT_NOT_PROVABLE,
            PARAMETER_REFINEMENT_FALSE,
            PARAMETER_REFINEMENT_OBSERVATION,
            PARAMETER_REFINEMENT_THIS,
            REFINED_FUNCTION_AS_VALUE,
            UNSUPPORTED_PARAMETER_REFINEMENT_TARGET,
            INVALID_PARAMETER_REFINEMENT,
            RETURN_REFINEMENT_NOT_PROVABLE,
            RETURN_REFINEMENT_FALSE,
            UNSUPPORTED_RETURN_REFINEMENT_TARGET,
            INVALID_RETURN_REFINEMENT,
            RETURN_REFINEMENT_OBSERVATION,
            RETURN_REFINEMENT_THIS,
            CHECKED_IMMUTABILITY_NOT_SATISFIED,
            INVALID_IMMUTABLE_DECLARATION,
            SHADOWED_EFFECT_CASE,
            GENERATED_PROGRAM_NAME_CONFLICT,
            ANONYMOUS_WITNESS_DEPRECATED,
            UNUSED_LOCAL_VARIABLE,
            UNUSED_IMPORT,
            UNUSED_FUNCTION,
            UNREACHABLE_STATEMENT,
            UNNECESSARY_MUTABLE_PROJECTION,
            WHILE_TRUE_LOOP,
            SHADOWED_LOCAL,
            NULLABLE_RETURN_TYPE,
            DIRECT_TASK_VALUE,
            CONSTANT_TRY_NEW_ALWAYS_NONE,
            DO_OVER_STREAM,
            NEVER_REASSIGNED_MUT,
            UNUSED_PARAMETER,
            UNUSED_PRIVATE_TYPE,
            UNUSED_PRIVATE_MEMBER,
            REDUNDANT_CONDITION,
            SELF_COMPARISON,
            REDUNDANT_OPERATION,
            SUSPICIOUS_INTEGER_OPERATION,
            NAN_COMPARISON,
            FLOAT_EQUALITY,
            ORPHAN_EXPRESSION_STATEMENT,
            UNRELEASED_DISPOSABLE,
            POINTLESS_ASSIGNMENT,
            DEAD_STORE,
            UNUSED_TYPE_PARAMETER,
            REDUNDANT_NULL_CHECK,
            NULLABLE_LOCAL_ALWAYS_NONNULL,
            NULLABLE_LOCAL_NEVER_NONNULL,
            UNCONDITIONAL_DIRECT_RECURSION,
            DUPLICATE_IF_CONDITION,
            DUPLICATE_IF_BRANCH,
            EMPTY_LOOP_BODY,
            EMPTY_STATEMENT,
            IMPOSSIBLE_LENGTH_COMPARISON,
            UNNECESSARY_EFFECT_HANDLER,
            EMPTY_EFFECT_CASE,
            PRIVATE_TYPE_LEAK,
            UNUSED_SUM_CASE,
            UNUSED_CONSTANT,
            UNUSED_EFFECT_ROW_ALIAS,
            UNUSED_PERFORMS_CLAUSE,
            USED_UNDERSCORE_BINDING,
            EMPTY_BLOCK,
            REDUNDANT_PARENTHSES,
            REDUNDANT_ELSE_AFTER_RETURN,
            REDUNDANT_TYPE_ANNOTATION,
            LENGTH_COMPARISON_STYLE,
            BOOLEAN_IF,
            REDUNDANT_UNIT_RETURN,
            DISCARDED_TASK_HANDLE,
            PARAMETER_REFINEMENT_METADATA_MISSING,
            DEAD_EFFECT_CASE,
            INVALID_AGGREGATE_LITERAL,
            PACKAGE_SOURCE_DIRECTORY_MISMATCH,
            JAVA_COMPILATION_ERROR);

    private static final Map<DiagnosticCode, Entry> ENTRIES_BY_CODE;

    static {
        final var entriesByCode = new LinkedHashMap<DiagnosticCode, Entry>();
        for (final var entry : ENTRIES) {
            if (entriesByCode.putIfAbsent(entry.code(), entry) != null) {
                throw new ExceptionInInitializerError("Duplicate diagnostic code: " + entry.code());
            }
        }
        ENTRIES_BY_CODE = Collections.unmodifiableMap(entriesByCode);
    }

    private DiagnosticCatalog() {}

    public static List<Entry> entries() {
        return ENTRIES;
    }

    public static Optional<Entry> find(final DiagnosticCode code) {
        return Optional.ofNullable(ENTRIES_BY_CODE.get(Objects.requireNonNull(code)));
    }

    private static Entry entry(final String code, final String title) {
        final var diagnosticCode = new DiagnosticCode(code);
        return new Entry(diagnosticCode, title, Severity.ERROR,
                "errorcode/" + diagnosticCode + ".md");
    }

    private static Entry warning(final String code, final String title) {
        final var diagnosticCode = new DiagnosticCode(code);
        return new Entry(diagnosticCode, title, Severity.WARNING,
                "errorcode/" + diagnosticCode + ".md");
    }
}
