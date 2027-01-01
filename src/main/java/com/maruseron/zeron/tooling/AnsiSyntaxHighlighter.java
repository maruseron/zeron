package com.maruseron.zeron.tooling;

import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.List;

public final class AnsiSyntaxHighlighter {
    private AnsiSyntaxHighlighter() {}

    public static String highlight(final String source) {
        final var scanResult = Scanner.from(source).scanWithDiagnostics();
        final var parser = Parser.of(scanResult);
        parser.parseCompilationUnitWithDiagnostics(null);
        final var parsedContextualKeywords = new java.util.HashSet<Token>();
        parsedContextualKeywords.addAll(parser.forExpressionResultKeywords());
        parsedContextualKeywords.addAll(parser.doYieldKeywords());
        parsedContextualKeywords.addAll(parser.collectIntoKeywords());
        parsedContextualKeywords.addAll(parser.contractRequiresKeywords());
        final var dataClassInitializerNames = java.util.Set.copyOf(parser.dataClassInitializerNames());
        final var tokens = scanResult.tokens();
        final var output = new StringBuilder();
        var copiedThrough = 0;
        for (var index = 0; index < tokens.size(); index++) {
            final var token = tokens.get(index);
            if (token.type() == TokenType.EOF) continue;
            final var start = token.span().start().offset();
            final var end = token.span().end().offset();
            if (start == null || end == null || start < copiedThrough || end > source.length()) continue;

            output.append(source, copiedThrough, start);
            var color = colorFor(token.type());
            if (color == null
                    && token.type() == TokenType.IDENTIFIER
                    && previousSignificantIndex(tokens, index) >= 0
                    && tokens.get(previousSignificantIndex(tokens, index)).type() == TokenType.SUFFIXABLE_NUMBER) {
                color = "36";
            }
            if (color == null
                    && token.type() == TokenType.IDENTIFIER
                    && previousSignificantIndex(tokens, index) >= 0
                    && tokens.get(previousSignificantIndex(tokens, index)).type() == TokenType.AT) {
                color = "35";
            }
            if (color == null && token.type() == TokenType.IDENTIFIER && isCodeModelType(token.lexeme())) {
                color = "36";
            }
            if (color == null && dataClassInitializerNames.contains(token)) color = "36";
            if (color == null && (parsedContextualKeywords.contains(token) || isContextualKeyword(tokens, index)))
                color = "35";
            final var text = source.substring(start, end);
            output.append(color == null ? text : AnsiColor.apply(text, color));
            copiedThrough = end;
        }
        output.append(source, copiedThrough, source.length());
        return output.toString();
    }

    private static boolean isContextualKeyword(final List<Token> tokens, final int index) {
        final var token = tokens.get(index);
        if (token.type() != TokenType.IDENTIFIER) return false;
        return switch (token.lexeme()) {
            case "data" -> followsDataClassDeclaration(tokens, index);
            case "predicate" -> followsPredicateDeclaration(tokens, index);
            case "deriving" -> followsDerivingClause(tokens, index);
            case "with" -> followsHandleExpression(tokens, index) || followsSuppressedArm(tokens, index);
            case "handler" -> followsHandlerSyntax(tokens, index);
            case "get" -> followsPropertyBody(tokens, index);
            case "suffix" -> followsSuffixImport(tokens, index) || followsSuffixDeclaration(tokens, index);
            case "integer", "decimal" -> followsSuffixCategory(tokens, index);
            case "string" -> followsSuffixStringInput(tokens, index);
            case "out" -> isTypeProjection(tokens, index);
            case "admits" -> followsAdmissibilityClause(tokens, index);
            case "responds" -> followsEffectResponseClause(tokens, index);
            case "alias" -> followsEffectAliasDeclaration(tokens, index);
            case "reified" -> isLeadingReifiedCapability(tokens, index);
            case "canonical" -> isCanonicalBoundQualifier(tokens, index);
            case "immutable" ->
                isGenericAdmissibilityMarker(tokens, index) || followsImmutableClassModifier(tokens, index);
            case "nullable", "mutable" -> isGenericAdmissibilityMarker(tokens, index);
            case "where" -> followsRefinementType(tokens, index);
            case "matches" -> isMatchesOperator(tokens, index);
            case "implementation" -> followsHigherKindedImplementation(tokens, index);
            case "delegating" -> followsDelegatingDeclaration(tokens, index);
            case "scoped" -> followsScopedMarker(tokens, index) || isGenericAdmissibilityMarker(tokens, index);
            case "once" -> followsAffinityMarker(tokens, index, true) || isGenericAdmissibilityMarker(tokens, index);
            case "borrow" -> followsAffinityMarker(tokens, index, true);
            default -> false;
        };
    }

    /// `scoped` is a soft keyword: a method modifier (`scoped fn`, `scoped mut fn`), a parameter or
    /// receiver marker in a function type (`(scoped &File) -> T`, `(scoped &File).() -> T`), or a
    /// scoped result (`scoped Self`). A binding or call that happens to be named `scoped` is not.
    /// ZEP-0260: contextual `immutable` before a class declaration or its canonical class
    /// modifiers. A binding or call named `immutable` is not highlighted as a modifier.
    private static boolean followsImmutableClassModifier(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        if (next < 0) return false;
        final var nextType = tokens.get(next).type();
        if (nextType == TokenType.CLASS
                || nextType == TokenType.EFFECT
                || nextType == TokenType.EXTERNAL
                || nextType == TokenType.CONTRACT
                || nextType == TokenType.TYPE
                || nextType == TokenType.SEALED) return true;
        return nextType == TokenType.IDENTIFIER
                && switch (tokens.get(next).lexeme()) {
                    case "once", "scoped", "data", "newtype", "model", "handler" -> true;
                    default -> false;
                };
    }

    private static boolean followsScopedMarker(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        if (next < 0) return false;
        return switch (tokens.get(next).type()) {
            case FN, MUT, AMPERSAND, CONSTRUCTOR, CLASS -> true;
            case IDENTIFIER ->
                describeScopedTypeName(tokens.get(next).lexeme())
                        || tokens.get(next).lexeme().equals("once")
                        || tokens.get(next).lexeme().equals("immutable");
            default -> false;
        };
    }

    private static boolean describeScopedTypeName(final String lexeme) {
        return !lexeme.isEmpty() && Character.isUpperCase(lexeme.charAt(0));
    }

    /// `once` and `borrow` are soft keywords: method modifiers (`once fn`, `borrow fn`, `scoped once
    /// fn`), or parameter, receiver, or result markers before a type name (`once Stream`, `borrow
    /// Box`). A binding or call that happens to be named `once` or `borrow` is not.
    private static boolean followsAffinityMarker(
            final List<Token> tokens, final int index, final boolean bindingMarker) {
        final var next = nextSignificantIndex(tokens, index);
        if (next < 0) return false;
        return switch (tokens.get(next).type()) {
            case FN, MUT, CONSTRUCTOR, CLASS -> true;
            case IDENTIFIER ->
                bindingMarker && describeScopedTypeName(tokens.get(next).lexeme())
                        || bindingMarker && tokens.get(next).lexeme().equals("scoped")
                        || bindingMarker
                                && !tokens.get(index).lexeme().equals("borrow")
                                && tokens.get(next).lexeme().equals("immutable");
            default -> false;
        };
    }

    private static boolean followsDelegatingDeclaration(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        if (next < 0) return false;
        if (tokens.get(next).type() == TokenType.WITNESS) return true;
        return tokens.get(next).type() == TokenType.IDENTIFIER
                && tokens.get(next).lexeme().equals("implementation")
                && followsHigherKindedImplementation(tokens, next);
    }

    private static boolean followsDataClassDeclaration(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        return next >= 0 && tokens.get(next).type() == TokenType.CLASS;
    }

    private static boolean followsPredicateDeclaration(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        return next >= 0 && tokens.get(next).type() == TokenType.FN;
    }

    private static boolean followsHigherKindedImplementation(final List<Token> tokens, final int index) {
        var cursor = nextSignificantIndex(tokens, index);
        if (cursor < 0 || tokens.get(cursor).type() != TokenType.IDENTIFIER) return false;
        cursor = nextSignificantIndex(tokens, cursor);
        if (cursor < 0 || tokens.get(cursor).type() != TokenType.LESS) return false;

        var genericDepth = 0;
        var hasConstructorPattern = false;
        for (; cursor >= 0; cursor = nextSignificantIndex(tokens, cursor)) {
            final var token = tokens.get(cursor);
            if (token.type() == TokenType.IDENTIFIER && token.lexeme().equals("_")) {
                hasConstructorPattern = true;
            }
            switch (token.type()) {
                case LESS -> genericDepth++;
                case GREATER -> genericDepth--;
                case SHIFT_RIGHT -> genericDepth -= 2;
                case UNSIGNED_SHIFT_RIGHT -> genericDepth -= 3;
                default -> {}
            }
            if (genericDepth <= 0) {
                final var body = nextSignificantIndex(tokens, cursor);
                return genericDepth == 0
                        && hasConstructorPattern
                        && body >= 0
                        && tokens.get(body).type() == TokenType.LEFT_BRACE;
            }
        }
        return false;
    }

    private static boolean followsAdmissibilityClause(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        if (next < 0) return false;
        if (tokens.get(next).type() == TokenType.EFFECT) return true;
        return tokens.get(next).type() == TokenType.IDENTIFIER
                && (tokens.get(next).lexeme().equals("nullable")
                        || tokens.get(next).lexeme().equals("mutable"));
    }

    /// `alias` is a soft keyword only directly after `effect`. A value or member named `alias`
    /// stays an ordinary identifier.
    private static boolean followsEffectAliasDeclaration(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        return previous >= 0 && tokens.get(previous).type() == TokenType.EFFECT;
    }

    private static boolean followsEffectResponseClause(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        if (next < 0) return false;
        final var nextType = tokens.get(next).type();
        if (nextType != TokenType.IDENTIFIER && nextType != TokenType.LEFT_PAREN) return false;
        for (var cursor = next; cursor >= 0; cursor = nextSignificantIndex(tokens, cursor)) {
            final var token = tokens.get(cursor);
            if (token.type() == TokenType.LEFT_BRACE) return true;
            if (token.type() == TokenType.SEMICOLON || token.type() == TokenType.EQUAL) return false;
            if (token.type() == TokenType.IDENTIFIER && token.lexeme().equals("deriving")) return true;
        }
        return false;
    }

    private static boolean isLeadingReifiedCapability(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        if (previous < 0) return false;
        return tokens.get(previous).type() == TokenType.LESS
                || tokens.get(previous).type() == TokenType.COMMA;
    }

    private static boolean isCanonicalBoundQualifier(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        final var next = nextSignificantIndex(tokens, index);
        if (previous < 0 || next < 0) return false;
        final var previousType = tokens.get(previous).type();
        if (previousType != TokenType.COLON
                && previousType != TokenType.PLUS
                && previousType != TokenType.COMMA
                && previousType != TokenType.LESS) {
            return false;
        }
        final var nextToken = tokens.get(next);
        return nextToken.type() == TokenType.IDENTIFIER
                && !nextToken.lexeme().isEmpty()
                && Character.isUpperCase(nextToken.lexeme().charAt(0));
    }

    private static boolean isGenericAdmissibilityMarker(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        final var next = nextSignificantIndex(tokens, index);
        if (previous < 0 || next < 0) return false;
        final var nextType = tokens.get(next).type();
        if (nextType != TokenType.PLUS && nextType != TokenType.COMMA && nextType != TokenType.GREATER) {
            return false;
        }

        var cursor = previous;
        while (cursor >= 0) {
            final var token = tokens.get(cursor);
            if (token.type() == TokenType.IDENTIFIER && token.lexeme().equals("admits")) {
                return insideTypeParameterList(tokens, cursor);
            }
            if (token.type() != TokenType.PLUS
                    && !(token.type() == TokenType.IDENTIFIER
                            && (token.lexeme().equals("nullable")
                                    || token.lexeme().equals("mutable")
                                    || token.lexeme().equals("immutable")
                                    || token.lexeme().equals("scoped")
                                    || token.lexeme().equals("once")))) {
                return false;
            }
            cursor = previousSignificantIndex(tokens, cursor);
        }
        return false;
    }

    private static boolean insideTypeParameterList(final List<Token> tokens, final int index) {
        var nestedTypes = 0;
        for (var cursor = previousSignificantIndex(tokens, index);
                cursor >= 0;
                cursor = previousSignificantIndex(tokens, cursor)) {
            final var type = tokens.get(cursor).type();
            if (type == TokenType.GREATER) {
                nestedTypes++;
            } else if (type == TokenType.SHIFT_RIGHT) {
                nestedTypes += 2;
            } else if (type == TokenType.UNSIGNED_SHIFT_RIGHT) {
                nestedTypes += 3;
            } else if (type == TokenType.LESS) {
                if (nestedTypes > 0) {
                    nestedTypes--;
                } else {
                    return beginsTypeParameterList(tokens, cursor);
                }
            }
        }
        return false;
    }

    private static boolean beginsTypeParameterList(final List<Token> tokens, final int lessThanIndex) {
        final var previous = previousSignificantIndex(tokens, lessThanIndex);
        if (previous < 0) return false;
        if (tokens.get(previous).type() == TokenType.EXTENSION) return true;
        if (tokens.get(previous).type() != TokenType.IDENTIFIER) return false;
        final var declaration = previousSignificantIndex(tokens, previous);
        if (declaration < 0) return false;
        return switch (tokens.get(declaration).type()) {
            case CLASS, CONTRACT, EFFECT, FN, TYPE, WITNESS -> true;
            default -> false;
        };
    }

    private static boolean followsRefinementType(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        if (previous < 0) return false;
        return switch (tokens.get(previous).type()) {
            case IDENTIFIER, RIGHT_PAREN, GREATER, HUH -> true;
            default -> false;
        };
    }

    private static boolean isMatchesOperator(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        final var next = nextSignificantIndex(tokens, index);
        if (previous < 0 || next < 0) return false;
        final var previousType = tokens.get(previous).type();
        final var previousEndsExpression = previousType == TokenType.IDENTIFIER
                || previousType == TokenType.THIS
                || previousType == TokenType.RIGHT_PAREN
                || previousType == TokenType.RIGHT_BRACKET
                || previousType == TokenType.INT
                || previousType == TokenType.LONG
                || previousType == TokenType.DOUBLE
                || previousType == TokenType.SUFFIXABLE_NUMBER
                || previousType == TokenType.STRING
                || previousType == TokenType.CHAR
                || previousType == TokenType.TRUE
                || previousType == TokenType.FALSE
                || previousType == TokenType.NULL;
        if (!previousEndsExpression) return false;
        final var nextType = tokens.get(next).type();
        return nextType == TokenType.IDENTIFIER
                || nextType == TokenType.MINUS
                || nextType == TokenType.INT
                || nextType == TokenType.LONG
                || nextType == TokenType.DOUBLE
                || nextType == TokenType.STRING
                || nextType == TokenType.CHAR
                || nextType == TokenType.TRUE
                || nextType == TokenType.FALSE;
    }

    private static boolean isTypeProjection(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        final var next = nextSignificantIndex(tokens, index);
        return previous >= 0
                && next >= 0
                && (tokens.get(previous).type() == TokenType.LESS
                        || tokens.get(previous).type() == TokenType.COMMA)
                && tokens.get(next).type() != TokenType.COMMA
                && tokens.get(next).type() != TokenType.GREATER;
    }

    private static boolean followsSuffixImport(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        return previous >= 0 && tokens.get(previous).type() == TokenType.IMPORT;
    }

    private static boolean followsSuffixDeclaration(final List<Token> tokens, final int index) {
        final var name = nextSignificantIndex(tokens, index);
        if (name < 0 || tokens.get(name).type() != TokenType.IDENTIFIER) return false;
        final var body = nextSignificantIndex(tokens, name);
        return body >= 0 && tokens.get(body).type() == TokenType.LEFT_BRACE;
    }

    private static boolean followsSuffixCategory(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        return next >= 0 && tokens.get(next).type() == TokenType.COLON && insideSuffixDeclaration(tokens, index);
    }

    private static boolean followsSuffixStringInput(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        final var next = nextSignificantIndex(tokens, index);
        return previous >= 0
                && next >= 0
                && tokens.get(previous).type() == TokenType.COLON
                && tokens.get(next).type() == TokenType.IDENTIFIER
                && insideSuffixDeclaration(tokens, index);
    }

    private static boolean insideSuffixDeclaration(final List<Token> tokens, final int index) {
        var nestedBraces = 0;
        for (var cursor = previousSignificantIndex(tokens, index);
                cursor >= 0;
                cursor = previousSignificantIndex(tokens, cursor)) {
            final var type = tokens.get(cursor).type();
            if (type == TokenType.RIGHT_BRACE) {
                nestedBraces++;
            } else if (type == TokenType.LEFT_BRACE) {
                if (nestedBraces > 0) {
                    nestedBraces--;
                    continue;
                }
                final var name = previousSignificantIndex(tokens, cursor);
                final var keyword = name < 0 ? -1 : previousSignificantIndex(tokens, name);
                return name >= 0
                        && keyword >= 0
                        && tokens.get(name).type() == TokenType.IDENTIFIER
                        && tokens.get(keyword).type() == TokenType.IDENTIFIER
                        && tokens.get(keyword).lexeme().equals("suffix");
            }
        }
        return false;
    }

    private static boolean followsDerivingClause(final List<Token> tokens, final int index) {
        var next = nextSignificantIndex(tokens, index);
        if (next < 0 || tokens.get(next).type() != TokenType.IDENTIFIER) return false;
        next = nextSignificantIndex(tokens, next);
        while (next >= 0 && tokens.get(next).type() == TokenType.COMMA) {
            next = nextSignificantIndex(tokens, next);
            if (next < 0 || tokens.get(next).type() != TokenType.IDENTIFIER) return false;
            next = nextSignificantIndex(tokens, next);
        }
        return next >= 0
                && (tokens.get(next).type() == TokenType.EQUAL
                        || tokens.get(next).type() == TokenType.LEFT_BRACE);
    }

    private static boolean followsHandleExpression(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        final var next = nextSignificantIndex(tokens, index);
        if (previous < 0 || next < 0 || tokens.get(previous).type() != TokenType.RIGHT_PAREN) {
            return false;
        }

        var depth = 0;
        for (var cursor = previous; cursor >= 0; cursor = previousSignificantIndex(tokens, cursor)) {
            final var type = tokens.get(cursor).type();
            if (type == TokenType.RIGHT_PAREN) {
                depth++;
            } else if (type == TokenType.LEFT_PAREN) {
                depth--;
                if (depth == 0) {
                    final var beforeOpeningParen = previousSignificantIndex(tokens, cursor);
                    return beforeOpeningParen >= 0
                            && tokens.get(beforeOpeningParen).type() == TokenType.HANDLE;
                }
            }
        }
        return false;
    }

    private static boolean followsHandlerSyntax(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        if (next < 0) return false;
        if (tokens.get(next).type() == TokenType.LEFT_BRACE) return true;
        if (tokens.get(next).type() != TokenType.IDENTIFIER) return false;
        final var body = nextSignificantIndex(tokens, next);
        return body >= 0 && tokens.get(body).type() == TokenType.LEFT_BRACE;
    }

    private static boolean followsSuppressedArm(final List<Token> tokens, final int index) {
        final var next = nextSignificantIndex(tokens, index);
        return next >= 0
                && tokens.get(next).type() == TokenType.IDENTIFIER
                && tokens.get(next).lexeme().equals("suppressed");
    }

    private static boolean followsPropertyBody(final List<Token> tokens, final int index) {
        final var previous = previousSignificantIndex(tokens, index);
        final var next = nextSignificantIndex(tokens, index);
        if (previous < 0 || next < 0 || tokens.get(previous).type() != TokenType.LEFT_BRACE) {
            return false;
        }
        final var nextType = tokens.get(next).type();
        return nextType == TokenType.EQUAL || nextType == TokenType.LEFT_BRACE;
    }

    private static int previousSignificantIndex(final List<Token> tokens, final int index) {
        for (var cursor = index - 1; cursor >= 0; cursor--) {
            if (!tokens.get(cursor).type().isComment()) return cursor;
        }
        return -1;
    }

    private static int nextSignificantIndex(final List<Token> tokens, final int index) {
        for (var cursor = index + 1; cursor < tokens.size(); cursor++) {
            if (!tokens.get(cursor).type().isComment() && tokens.get(cursor).type() != TokenType.EOF) {
                return cursor;
            }
        }
        return -1;
    }

    private static String colorFor(final TokenType type) {
        return switch (type) {
            case STRING, CHAR, TRUE, FALSE, NULL -> "32";
            case INT, LONG, DOUBLE, SUFFIXABLE_NUMBER -> "36";
            case LINE_COMMENT, BLOCK_COMMENT -> "90";
            case AND,
                    ANNOTATION,
                    AS,
                    BREAK,
                    CASE,
                    CLASS,
                    CONTRACT,
                    CONSTRUCTOR,
                    CONTINUE,
                    DEFAULT,
                    ELSE,
                    EFFECT,
                    EXTENSION,
                    EXTERNAL,
                    FN,
                    FOR,
                    HANDLE,
                    IF,
                    IMPLEMENT,
                    IMPORT,
                    IN,
                    IS,
                    LET,
                    LOOP,
                    MATCH,
                    MUT,
                    NOT,
                    NAMESPACE,
                    OR,
                    PACKAGE,
                    PATTERN,
                    OBJECT,
                    PRIVATE,
                    PROPERTY,
                    PUBLIC,
                    PERFORM,
                    PERFORMS,
                    RETURN,
                    SEALED,
                    STATIC,
                    THEN,
                    THIS,
                    THROWS,
                    TYPE,
                    TYPEOF,
                    UNTIL,
                    UNDER,
                    UNSAFE,
                    USING,
                    WITNESS,
                    WHILE -> "35";
            case LEFT_PAREN,
                    RIGHT_PAREN,
                    LEFT_BRACE,
                    RIGHT_BRACE,
                    LEFT_BRACKET,
                    RIGHT_BRACKET,
                    COMMA,
                    SEMICOLON,
                    TILDE,
                    DOT,
                    DOT_DOT,
                    DOT_DOT_LT,
                    ELLIPSIS,
                    COLON,
                    COLON_COLON,
                    MINUS,
                    MINUS_EQUAL,
                    ARROW,
                    PLUS,
                    PLUS_EQUAL,
                    PERCENT,
                    PERCENT_EQUAL,
                    SLASH,
                    SLASH_EQUAL,
                    STAR,
                    STAR_EQUAL,
                    PIPE,
                    PIPE_EQUAL,
                    AMPERSAND,
                    AMPERSAND_EQUAL,
                    CARET,
                    CARET_EQUAL,
                    SHIFT_LEFT,
                    SHIFT_LEFT_EQUAL,
                    SHIFT_RIGHT,
                    SHIFT_RIGHT_EQUAL,
                    UNSIGNED_SHIFT_RIGHT,
                    UNSIGNED_SHIFT_RIGHT_EQUAL,
                    BANG,
                    BANG_EQUAL,
                    HUH,
                    HUH_DOT,
                    HUH_HUH,
                    HUH_HUH_EQUAL,
                    EQUAL,
                    EQUAL_EQUAL,
                    EQUAL_EQUAL_EQUAL,
                    GREATER,
                    GREATER_EQUAL,
                    LESS,
                    LESS_EQUAL,
                    PIPE_APPLY,
                    PIPE_MAP,
                    PIPE_FILTER,
                    PIPE_BIND -> "33";
            default -> null;
        };
    }

    private static boolean isCodeModelType(final String name) {
        return switch (name) {
            case "SourceLocation",
                    "CodeType",
                    "CodeLiteral",
                    "ComparisonOperator",
                    "CodeShape",
                    "CodeParameter",
                    "CaptureValue",
                    "CodeCapture",
                    "CodeNode",
                    "CodeModel" -> true;
            default -> false;
        };
    }
}
