package com.maruseron.zeron.scan;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.maruseron.zeron.scan.TokenType.AMPERSAND;
import static com.maruseron.zeron.scan.TokenType.AMPERSAND_EQUAL;
import static com.maruseron.zeron.scan.TokenType.AND;
import static com.maruseron.zeron.scan.TokenType.ANNOTATION;
import static com.maruseron.zeron.scan.TokenType.ARROW;
import static com.maruseron.zeron.scan.TokenType.AS;
import static com.maruseron.zeron.scan.TokenType.AT;
import static com.maruseron.zeron.scan.TokenType.BANG;
import static com.maruseron.zeron.scan.TokenType.BANG_BANG;
import static com.maruseron.zeron.scan.TokenType.BANG_EQUAL;
import static com.maruseron.zeron.scan.TokenType.BLOCK_COMMENT;
import static com.maruseron.zeron.scan.TokenType.BREAK;
import static com.maruseron.zeron.scan.TokenType.CARET;
import static com.maruseron.zeron.scan.TokenType.CARET_EQUAL;
import static com.maruseron.zeron.scan.TokenType.CASE;
import static com.maruseron.zeron.scan.TokenType.CHAR;
import static com.maruseron.zeron.scan.TokenType.CLASS;
import static com.maruseron.zeron.scan.TokenType.COLON;
import static com.maruseron.zeron.scan.TokenType.COLON_COLON;
import static com.maruseron.zeron.scan.TokenType.COMMA;
import static com.maruseron.zeron.scan.TokenType.CONSTRUCTOR;
import static com.maruseron.zeron.scan.TokenType.CONTINUE;
import static com.maruseron.zeron.scan.TokenType.CONTRACT;
import static com.maruseron.zeron.scan.TokenType.DEFAULT;
import static com.maruseron.zeron.scan.TokenType.DOC_COMMENT;
import static com.maruseron.zeron.scan.TokenType.DOT;
import static com.maruseron.zeron.scan.TokenType.DOT_DOT;
import static com.maruseron.zeron.scan.TokenType.DOT_DOT_LT;
import static com.maruseron.zeron.scan.TokenType.DOUBLE;
import static com.maruseron.zeron.scan.TokenType.EFFECT;
import static com.maruseron.zeron.scan.TokenType.ELLIPSIS;
import static com.maruseron.zeron.scan.TokenType.ELSE;
import static com.maruseron.zeron.scan.TokenType.EOF;
import static com.maruseron.zeron.scan.TokenType.EQUAL;
import static com.maruseron.zeron.scan.TokenType.EQUAL_EQUAL;
import static com.maruseron.zeron.scan.TokenType.EQUAL_EQUAL_EQUAL;
import static com.maruseron.zeron.scan.TokenType.EXTENSION;
import static com.maruseron.zeron.scan.TokenType.EXTERNAL;
import static com.maruseron.zeron.scan.TokenType.FALSE;
import static com.maruseron.zeron.scan.TokenType.FN;
import static com.maruseron.zeron.scan.TokenType.FOR;
import static com.maruseron.zeron.scan.TokenType.GREATER;
import static com.maruseron.zeron.scan.TokenType.GREATER_EQUAL;
import static com.maruseron.zeron.scan.TokenType.HANDLE;
import static com.maruseron.zeron.scan.TokenType.HUH;
import static com.maruseron.zeron.scan.TokenType.HUH_DOT;
import static com.maruseron.zeron.scan.TokenType.HUH_HUH;
import static com.maruseron.zeron.scan.TokenType.HUH_HUH_EQUAL;
import static com.maruseron.zeron.scan.TokenType.IDENTIFIER;
import static com.maruseron.zeron.scan.TokenType.IF;
import static com.maruseron.zeron.scan.TokenType.IMPLEMENT;
import static com.maruseron.zeron.scan.TokenType.IMPORT;
import static com.maruseron.zeron.scan.TokenType.IN;
import static com.maruseron.zeron.scan.TokenType.INT;
import static com.maruseron.zeron.scan.TokenType.IS;
import static com.maruseron.zeron.scan.TokenType.LEFT_ARROW;
import static com.maruseron.zeron.scan.TokenType.LEFT_BRACE;
import static com.maruseron.zeron.scan.TokenType.LEFT_BRACKET;
import static com.maruseron.zeron.scan.TokenType.LEFT_PAREN;
import static com.maruseron.zeron.scan.TokenType.LESS;
import static com.maruseron.zeron.scan.TokenType.LESS_EQUAL;
import static com.maruseron.zeron.scan.TokenType.LET;
import static com.maruseron.zeron.scan.TokenType.LINE_COMMENT;
import static com.maruseron.zeron.scan.TokenType.LONG;
import static com.maruseron.zeron.scan.TokenType.LOOP;
import static com.maruseron.zeron.scan.TokenType.MATCH;
import static com.maruseron.zeron.scan.TokenType.MINUS;
import static com.maruseron.zeron.scan.TokenType.MINUS_EQUAL;
import static com.maruseron.zeron.scan.TokenType.MUT;
import static com.maruseron.zeron.scan.TokenType.NAMESPACE;
import static com.maruseron.zeron.scan.TokenType.NOT;
import static com.maruseron.zeron.scan.TokenType.NULL;
import static com.maruseron.zeron.scan.TokenType.OBJECT;
import static com.maruseron.zeron.scan.TokenType.OR;
import static com.maruseron.zeron.scan.TokenType.PACKAGE;
import static com.maruseron.zeron.scan.TokenType.PATTERN;
import static com.maruseron.zeron.scan.TokenType.PERCENT;
import static com.maruseron.zeron.scan.TokenType.PERCENT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.PERFORM;
import static com.maruseron.zeron.scan.TokenType.PERFORMS;
import static com.maruseron.zeron.scan.TokenType.PIPE;
import static com.maruseron.zeron.scan.TokenType.PIPE_APPLY;
import static com.maruseron.zeron.scan.TokenType.PIPE_BIND;
import static com.maruseron.zeron.scan.TokenType.PIPE_EQUAL;
import static com.maruseron.zeron.scan.TokenType.PIPE_FILTER;
import static com.maruseron.zeron.scan.TokenType.PIPE_MAP;
import static com.maruseron.zeron.scan.TokenType.PLUS;
import static com.maruseron.zeron.scan.TokenType.PLUS_EQUAL;
import static com.maruseron.zeron.scan.TokenType.PRIVATE;
import static com.maruseron.zeron.scan.TokenType.PROPERTY;
import static com.maruseron.zeron.scan.TokenType.PUBLIC;
import static com.maruseron.zeron.scan.TokenType.RETURN;
import static com.maruseron.zeron.scan.TokenType.RIGHT_BRACE;
import static com.maruseron.zeron.scan.TokenType.RIGHT_BRACKET;
import static com.maruseron.zeron.scan.TokenType.RIGHT_PAREN;
import static com.maruseron.zeron.scan.TokenType.SEALED;
import static com.maruseron.zeron.scan.TokenType.SEMICOLON;
import static com.maruseron.zeron.scan.TokenType.SHIFT_LEFT;
import static com.maruseron.zeron.scan.TokenType.SHIFT_LEFT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.SHIFT_RIGHT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.SLASH;
import static com.maruseron.zeron.scan.TokenType.SLASH_EQUAL;
import static com.maruseron.zeron.scan.TokenType.STAR;
import static com.maruseron.zeron.scan.TokenType.STAR_EQUAL;
import static com.maruseron.zeron.scan.TokenType.STATIC;
import static com.maruseron.zeron.scan.TokenType.STRING;
import static com.maruseron.zeron.scan.TokenType.SUFFIXABLE_NUMBER;
import static com.maruseron.zeron.scan.TokenType.THEN;
import static com.maruseron.zeron.scan.TokenType.THIS;
import static com.maruseron.zeron.scan.TokenType.THROWS;
import static com.maruseron.zeron.scan.TokenType.TILDE;
import static com.maruseron.zeron.scan.TokenType.TRUE;
import static com.maruseron.zeron.scan.TokenType.TYPE;
import static com.maruseron.zeron.scan.TokenType.TYPEOF;
import static com.maruseron.zeron.scan.TokenType.UNDER;
import static com.maruseron.zeron.scan.TokenType.UNSAFE;
import static com.maruseron.zeron.scan.TokenType.UNSIGNED_SHIFT_RIGHT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.UNTIL;
import static com.maruseron.zeron.scan.TokenType.USING;
import static com.maruseron.zeron.scan.TokenType.WHILE;
import static com.maruseron.zeron.scan.TokenType.WITNESS;
import static java.util.Map.entry;

public final class Scanner {
    private final String source;
    private final List<Token> tokens = new ArrayList<>();
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private int start = 0;
    private int current = 0;
    private int line = 1;
    private int column = 1;
    private final String sourcePath;
    private SourcePosition tokenStart;
    private ScanResult scanResult;

    private static final Map<String, TokenType> keywords = Map.ofEntries(
            entry("as", AS),
            entry("and", AND),
            entry("annotation", ANNOTATION),
            entry("break", BREAK),
            entry("case", CASE),
            entry("class", CLASS),
            entry("contract", CONTRACT),
            entry("constructor", CONSTRUCTOR),
            entry("continue", CONTINUE),
            entry("default", DEFAULT),
            entry("else", ELSE),
            entry("effect", EFFECT),
            entry("under", UNDER),
            entry("extension", EXTENSION),
            entry("external", EXTERNAL),
            entry("false", FALSE),
            entry("fn", FN),
            entry("for", FOR),
            entry("handle", HANDLE),
            entry("if", IF),
            entry("implement", IMPLEMENT),
            entry("import", IMPORT),
            entry("in", IN),
            entry("is", IS),
            entry("let", LET),
            entry("loop", LOOP),
            entry("match", MATCH),
            entry("mut", MUT),
            entry("not", NOT),
            entry("null", NULL),
            entry("namespace", NAMESPACE),
            entry("object", OBJECT),
            entry("or", OR),
            entry("package", PACKAGE),
            entry("pattern", PATTERN),
            entry("property", PROPERTY),
            entry("public", PUBLIC),
            entry("private", PRIVATE),
            entry("perform", PERFORM),
            entry("performs", PERFORMS),
            entry("throws", THROWS),
            entry("return", RETURN),
            entry("sealed", SEALED),
            entry("static", STATIC),
            entry("then", THEN),
            entry("this", THIS),
            entry("true", TRUE),
            entry("type", TYPE),
            entry("typeof", TYPEOF),
            entry("unsafe", UNSAFE),
            entry("until", UNTIL),
            entry("using", USING),
            entry("witness", WITNESS),
            entry("while", WHILE));

    Scanner(final String source, final String sourcePath) {
        this.source = source;
        this.sourcePath = sourcePath;
    }

    public static Scanner from(final String source) {
        return from(source, null);
    }

    public static Scanner from(final String source, final String sourcePath) {
        return new Scanner(source, sourcePath);
    }

    public ScanResult scanWithDiagnostics() {
        if (scanResult != null) return scanResult;
        while (!isAtEnd()) {
            start = current;
            tokenStart = position();
            scanToken();
        }

        final var eof = position();
        tokens.add(new Token(EOF, "", null, new SourceSpan(sourcePath, eof, eof)));
        scanResult = new ScanResult(tokens, diagnostics);
        return scanResult;
    }

    /// Convenience for callers that only need tokens. Diagnostics stay in the scan result; use
    /// `scanWithDiagnostics()` to read them.
    public List<Token> scanTokens() {
        return scanWithDiagnostics().tokens();
    }

    private void scanToken() {
        char c = advance();
        switch (c) {
            // single
            case '(' -> addToken(LEFT_PAREN);
            case ')' -> addToken(RIGHT_PAREN);
            case '{' -> addToken(LEFT_BRACE);
            case '}' -> addToken(RIGHT_BRACE);
            case '[' -> addToken(LEFT_BRACKET);
            case ']' -> addToken(RIGHT_BRACKET);
            case ',' -> addToken(COMMA);
            case ';' -> addToken(SEMICOLON);
            case '|' -> addToken(match('=') ? PIPE_EQUAL : PIPE);
            case '&' -> addToken(match('=') ? AMPERSAND_EQUAL : AMPERSAND);
            case '^' -> addToken(match('=') ? CARET_EQUAL : CARET);
            case '~' -> addToken(TILDE);
            case '@' -> addToken(AT);

            // multiple
            case '.' -> {
                if (match('.')) {
                    if (match('<')) addToken(DOT_DOT_LT);
                    else addToken(match('.') ? ELLIPSIS : DOT_DOT);
                } else if (peek() == '>' && peekNext() == '>') {
                    advance();
                    advance();
                    addToken(PIPE_BIND);
                } else if (peek() == '>') {
                    advance();
                    addToken(PIPE_APPLY);
                } else if (peek() == '/' && peekNext() == '>') {
                    advance();
                    advance();
                    addToken(PIPE_MAP);
                } else if (peek() == '?' && peekNext() == '>') {
                    advance();
                    advance();
                    addToken(PIPE_FILTER);
                } else {
                    addToken(DOT);
                }
            }
            case ':' -> addToken(match(':') ? COLON_COLON : COLON);
            case '-' -> addToken(match('=') ? MINUS_EQUAL : match('>') ? ARROW : MINUS);
            case '+' -> addToken(match('=') ? PLUS_EQUAL : PLUS);
            case '%' -> addToken(match('=') ? PERCENT_EQUAL : PERCENT);
            case '/' -> {
                // single line comment
                if (match('/')) {
                    final var documentation = match('/');
                    while (peek() != '\n' && peek() != '\r' && !isAtEnd()) advance();
                    addToken(documentation ? DOC_COMMENT : LINE_COMMENT);
                } else if (match('*')) {
                    while (!isAtEnd() && !(peek() == '*' && peekNext() == '/')) {
                        advance();
                    }
                    if (isAtEnd()) {
                        addToken(BLOCK_COMMENT);
                        recordDiagnostic(
                                DiagnosticCatalog.UNTERMINATED_BLOCK_COMMENT,
                                span(tokenStart, position()),
                                "Unterminated block comment.");
                    } else {
                        advance();
                        advance();
                        addToken(BLOCK_COMMENT);
                    }
                } else {
                    // matched /= ? if not just /
                    addToken(match('=') ? SLASH_EQUAL : SLASH);
                }
            }
            case '*' -> addToken(match('=') ? STAR_EQUAL : STAR);
            case '!' -> {
                if (match('=')) addToken(BANG_EQUAL);
                else if (match('!')) addToken(BANG_BANG);
                else addToken(BANG);
            }
            case '?' -> {
                if (match('.')) addToken(HUH_DOT);
                else if (match('?')) addToken(match('=') ? HUH_HUH_EQUAL : HUH_HUH);
                else addToken(HUH);
            }
            case '=' -> {
                if (match('=')) addToken(match('=') ? EQUAL_EQUAL_EQUAL : EQUAL_EQUAL);
                else addToken(EQUAL);
            }
            case '>' -> {
                if (source.startsWith(">>=", current)) {
                    advance();
                    advance();
                    advance();
                    addToken(UNSIGNED_SHIFT_RIGHT_EQUAL);
                } else if (source.startsWith(">=", current)) {
                    advance();
                    advance();
                    addToken(SHIFT_RIGHT_EQUAL);
                } else {
                    addToken(match('=') ? GREATER_EQUAL : GREATER);
                }
            }
            case '<' -> {
                if (match('-')) addToken(LEFT_ARROW);
                else if (match('<')) addToken(match('=') ? SHIFT_LEFT_EQUAL : SHIFT_LEFT);
                else addToken(match('=') ? LESS_EQUAL : LESS);
            }

            // whitespace
            case ' ', '\r', '\t' -> {}
            case '\n' -> {
                // addNewline();
            }

            case '"' -> string();
            case '\'' -> character();
            default -> {
                if (isDigit(c)) number();
                else if (isAlpha(c)) identifier();
                else
                    recordDiagnostic(
                            DiagnosticCatalog.UNEXPECTED_CHARACTER,
                            span(tokenStart, position()),
                            "Unexpected character: " + c);
            }
        }
    }

    private void string() {
        final var value = new StringBuilder();
        var closed = false;

        while (!isAtEnd()) {
            final var currentCharacter = advance();
            if (currentCharacter == '"') {
                closed = true;
                break;
            }
            if (currentCharacter != '\\') {
                value.append(currentCharacter);
                continue;
            }
            if (isAtEnd()) break;

            final var escape = advance();
            if (escape == '\n' || escape == '\r') {
                // A trailing backslash continues the string on the next source line.
                if (escape == '\r' && peek() == '\n') advance();
                continue;
            }
            final var decoded = escapeValue(escape);
            if (decoded < 0) {
                recordDiagnostic(
                        DiagnosticCatalog.INVALID_STRING_ESCAPE,
                        span(tokenStart, position()),
                        escape == 'u'
                                ? "Malformed Unicode scalar escape in string literal."
                                : "Unsupported escape sequence in string literal.");
                continue;
            }
            value.appendCodePoint(decoded);
        }

        if (!closed) {
            recordDiagnostic(
                    DiagnosticCatalog.UNTERMINATED_STRING, span(tokenStart, position()), "Unterminated string.");
        }

        addToken(STRING, value.toString());
    }

    private void character() {
        var valid = true;
        var closed = false;
        var scalarCount = 0;
        var scalar = 0;
        var reason = "A character literal must contain exactly one Unicode scalar value.";

        while (!isAtEnd()) {
            final var currentCharacter = advance();
            if (currentCharacter == '\'') {
                closed = true;
                break;
            }
            if (currentCharacter == '\n' || currentCharacter == '\r') {
                valid = false;
                reason = "A character literal cannot contain a line break.";
                break;
            }

            final int value;
            if (currentCharacter == '\\') {
                if (isAtEnd()) {
                    valid = false;
                    reason = "Incomplete escape sequence in character literal.";
                    break;
                }
                final var escape = advance();
                value = escapeValue(escape);
                if (value < 0) {
                    valid = false;
                    reason = escape == 'u'
                            ? "Malformed Unicode scalar escape in character literal."
                            : "Unsupported escape sequence in character literal.";
                    continue;
                }
            } else if (Character.isHighSurrogate(currentCharacter) && Character.isLowSurrogate(peek())) {
                value = Character.toCodePoint(currentCharacter, advance());
            } else if (Character.isSurrogate(currentCharacter)) {
                valid = false;
                reason = "A character literal cannot contain a surrogate code point.";
                continue;
            } else {
                value = currentCharacter;
            }

            scalarCount++;
            if (scalarCount == 1) scalar = value;
            else {
                valid = false;
                reason = "A character literal must contain exactly one Unicode scalar value.";
            }
        }

        if (!closed) {
            valid = false;
            reason = "Unterminated character literal.";
        } else if (scalarCount != 1) {
            valid = false;
            reason = "A character literal must contain exactly one Unicode scalar value.";
        }

        if (!valid) {
            recordDiagnostic(DiagnosticCatalog.INVALID_CHARACTER_LITERAL, span(tokenStart, position()), reason);
        }
        addToken(CHAR, scalarCount == 1 ? scalar : 0);
    }

    private int escapeValue(final char escape) {
        return switch (escape) {
            case '\\' -> '\\';
            case '\'' -> '\'';
            case '"' -> '"';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'u' -> scanScalarEscape();
            default -> -1;
        };
    }

    private int scanScalarEscape() {
        if (!match('{')) return -1;
        var digits = 0;
        var value = 0;
        var valid = true;
        while (!isAtEnd() && peek() != '}' && peek() != '\'' && peek() != '\n' && peek() != '\r') {
            final var digit = Character.digit(advance(), 16);
            if (digit < 0 || value > (0x10FFFF - digit) / 16) {
                valid = false;
            } else {
                value = value * 16 + digit;
            }
            digits++;
        }
        if (!match('}')) return -1;
        if (!valid
                || digits == 0
                || value > Character.MAX_CODE_POINT
                || value >= Character.MIN_SURROGATE && value <= Character.MAX_SURROGATE) {
            return -1;
        }
        return value;
    }

    private void number() {
        final var radix = radixPrefix();
        if (radix != 10) {
            advance();
            radixInteger(radix);
            return;
        }

        var valid = consumeDigits(10, true);
        final var isDecimal = startsFraction();
        if (isDecimal) {
            advance();
            valid &= consumeDigits(10, false);
        }
        final var isLong = !isDecimal && match('L');
        // The built-in `L` suffix must end the numeric token. A digit, identifier, or separator
        // character immediately after it makes the literal malformed.
        if (isLong && isAlphanumeric(peek())) {
            valid = false;
            while (isAlphanumeric(peek())) advance();
        }

        if (!valid) {
            invalidNumericLiteral(isDecimal, isLong);
            return;
        }

        if (!isLong && isAlpha(peek())) {
            addToken(
                    SUFFIXABLE_NUMBER,
                    new SuffixableNumber(
                            isDecimal ? SuffixableNumber.Kind.DECIMAL : SuffixableNumber.Kind.INTEGER, 10));
            return;
        }

        final var valueEnd = isLong ? current - 1 : current;
        final var value = source.substring(start, valueEnd).replace("_", "");
        if (isDecimal) {
            addToken(DOUBLE, Double.parseDouble(value));
        } else if (isLong) {
            addLongLiteral(value, 10);
        } else {
            addToken(INT, new BigInteger(value, 10));
        }
    }

    private void radixInteger(final int radix) {
        var valid = consumeDigits(radix, false);
        final var isLong = match('L');
        if (isLong && isAlphanumeric(peek())) {
            valid = false;
            while (isAlphanumeric(peek())) advance();
        }
        if (!valid) {
            if (current == start + 2 && isAlpha(peek())) {
                while (isAlphanumeric(peek())) advance();
            }
            invalidNumericLiteral(false, isLong);
            return;
        }

        if (!isLong && isAlpha(peek())) {
            addToken(SUFFIXABLE_NUMBER, new SuffixableNumber(SuffixableNumber.Kind.INTEGER, radix));
            return;
        }

        final var suffixLength = isLong ? 1 : 0;
        final var digits = source.substring(start + 2, current - suffixLength).replace("_", "");
        if (isLong) {
            addLongLiteral(digits, radix);
        } else {
            addToken(INT, new BigInteger(digits, radix));
        }
    }

    private int radixPrefix() {
        if (source.charAt(start) != '0') return 10;
        return switch (peek()) {
            case 'b', 'B' -> 2;
            case 'o', 'O' -> 8;
            case 'x', 'X' -> 16;
            default -> 10;
        };
    }

    private boolean startsFraction() {
        if (peek() != '.') return false;
        if (isDigit(peekNext())) return true;
        return peekNext() == '_' && current + 2 < source.length() && isDigit(source.charAt(current + 2));
    }

    private boolean consumeDigits(final int radix, final boolean hasInitialDigit) {
        var valid = true;
        var hasDigits = hasInitialDigit;
        var previousWasDigit = hasInitialDigit;
        while (true) {
            final var digit = digitValue(peek(), radix);
            if (digit >= 0) {
                advance();
                hasDigits = true;
                previousWasDigit = true;
            } else if (peek() == '_') {
                advance();
                if (!previousWasDigit || digitValue(peek(), radix) < 0) valid = false;
                previousWasDigit = false;
            } else if (radix != 10 && isDigit(peek())) {
                advance();
                valid = false;
                previousWasDigit = false;
            } else {
                break;
            }
        }
        return valid && hasDigits && previousWasDigit;
    }

    private int digitValue(final char character, final int radix) {
        final int digit;
        if (character >= '0' && character <= '9') digit = character - '0';
        else if (character >= 'a' && character <= 'f') digit = character - 'a' + 10;
        else if (character >= 'A' && character <= 'F') digit = character - 'A' + 10;
        else return -1;
        return digit < radix ? digit : -1;
    }

    private void addLongLiteral(final String digits, final int radix) {
        final var value = new BigInteger(digits, radix);
        // The built-in `L` suffix is an intrinsic provider with an int64 input form. The scanner
        // admits the magnitude `2^63` so that a directly negated literal can denote
        // `Long.MIN_VALUE`; the positive form is rejected once the parser knows the sign.
        final var provider = com.maruseron.zeron.domain.NumericSuffixProvider.intrinsicLong();
        if (value.compareTo(BigInteger.ONE.shiftLeft(63)) > 0) {
            integerLiteralOutOfRange(LONG, provider.suffixName() + " literal is outside the supported Long range.");
        } else {
            addToken(LONG, value);
        }
    }

    private void integerLiteralOutOfRange(final TokenType tokenType, final String message) {
        addToken(tokenType, BigInteger.ZERO);
        recordDiagnostic(DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE, span(tokenStart, position()), message);
    }

    private void invalidNumericLiteral(final boolean isDecimal, final boolean isLong) {
        final var type = isDecimal ? DOUBLE : isLong ? LONG : INT;
        // Error-recovery placeholders must use the same representation as a valid token of their
        // kind, so later phases never see an `Integer` where a `BigInteger` is expected.
        final Object value = type == DOUBLE ? 0.0 : BigInteger.ZERO;
        addToken(type, value);
        recordDiagnostic(
                DiagnosticCatalog.INVALID_NUMERIC_LITERAL, span(tokenStart, position()), "Invalid numeric literal.");
    }

    private void identifier() {
        while (isAlphanumeric(peek())) advance();

        final var type = Optional.ofNullable(keywords.get(source.substring(start, current)));

        type.ifPresentOrElse(this::addToken, () -> addToken(IDENTIFIER));
    }

    private boolean match(final char expected) {
        if (isAtEnd()) return false;
        if (source.charAt(current) != expected) return false;

        advance();
        return true;
    }

    private char peek() {
        if (isAtEnd()) return '\0';
        return source.charAt(current);
    }

    private char peekNext() {
        final var lookingFor = current + 1;
        if (lookingFor >= source.length()) return '\0';
        return source.charAt(lookingFor);
    }

    private boolean isAlpha(final char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private boolean isDigit(final char c) {
        return c >= '0' && c <= '9';
    }

    private boolean isAlphanumeric(final char c) {
        return isAlpha(c) || isDigit(c);
    }

    private boolean isAtEnd() {
        return current >= source.length();
    }

    private char advance() {
        final var character = source.charAt(current++);
        if (character == '\n') {
            line++;
            column = 1;
        } else {
            column++;
        }
        return character;
    }

    private void addToken(final TokenType type) {
        addToken(type, null);
    }

    private void addToken(final TokenType type, final Object literal) {
        tokens.add(new Token(type, source.substring(start, current), literal, span(tokenStart, position())));
    }

    private SourcePosition position() {
        return new SourcePosition(line, column, current);
    }

    private SourceSpan span(final SourcePosition startPosition, final SourcePosition endPosition) {
        return new SourceSpan(sourcePath, startPosition, endPosition);
    }

    private void recordDiagnostic(final DiagnosticCatalog.Entry entry, final SourceSpan span, final String message) {
        diagnostics.add(new Diagnostic(entry.code(), Severity.ERROR, message, span, List.of(), List.of(), List.of()));
    }
}
