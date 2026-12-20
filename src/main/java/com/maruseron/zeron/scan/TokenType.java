package com.maruseron.zeron.scan;

public enum TokenType {
    // Single-character tokens
    LEFT_PAREN, RIGHT_PAREN,        // ( )
    LEFT_BRACE, RIGHT_BRACE,        // { }
    LEFT_BRACKET, RIGHT_BRACKET,    // [ ]
    COMMA, SEMICOLON,               // , ;
    TILDE,                          // ~

    // One, two or three character tokens
    DOT, DOT_DOT, DOT_DOT_LT, ELLIPSIS, // . .. ..< ...
    PIPE_APPLY, PIPE_MAP, PIPE_FILTER, PIPE_BIND, // .> ./> .?> .>>
    COLON, COLON_COLON,             // : ::
    MINUS, MINUS_EQUAL, ARROW, LEFT_ARROW, // - -= -> <-
    PLUS, PLUS_EQUAL,               // + +=
    PERCENT, PERCENT_EQUAL,         // % %=
    SLASH, SLASH_EQUAL, SLASH_STAR, // / /= /*
    STAR, STAR_EQUAL, STAR_SLASH,   // * *= */
    PIPE, PIPE_EQUAL,               // | |=
    AMPERSAND, AMPERSAND_EQUAL,     // & &=
    CARET, CARET_EQUAL,             // ^ ^=
    AT,                             // @
    SHIFT_LEFT, SHIFT_LEFT_EQUAL,   // << <<=
    SHIFT_RIGHT, SHIFT_RIGHT_EQUAL, // >> >>=
    UNSIGNED_SHIFT_RIGHT, UNSIGNED_SHIFT_RIGHT_EQUAL, // >>> >>>=
    BANG, BANG_EQUAL, BANG_BANG,   // ! != !!
    HUH, HUH_DOT, HUH_HUH, HUH_HUH_EQUAL, // ? ?. ?? ??=
    EQUAL, EQUAL_EQUAL, EQUAL_EQUAL_EQUAL, // = == ===
    GREATER, GREATER_EQUAL,         // > >=
    LESS, LESS_EQUAL,               // < <=

    // Literals
    IDENTIFIER, STRING, CHAR, INT, LONG, DOUBLE, SUFFIXABLE_NUMBER,
    LINE_COMMENT, DOC_COMMENT, BLOCK_COMMENT,

    AND, ANNOTATION, AS, BREAK, CASE, CLASS, CONTINUE, CONTRACT, CONSTRUCTOR, DEFAULT, ELSE,
    EXTENSION, EXTERNAL, FALSE, FN, FOR, IF, IMPLEMENT, IMPORT, IN, IS, LET, LOOP, MATCH, MUT,
    EFFECT, HANDLE, NOT, NULL, NAMESPACE, OBJECT, OR, PACKAGE, PROPERTY, PUBLIC, PRIVATE, PERFORM,
    PERFORMS, RETURN, SEALED, STATIC, THEN, THROWS, PATTERN, THIS, TRUE, TYPE, TYPEOF, UNDER, UNTIL,
    UNSAFE, USING, WITNESS, WHILE,

    NEWLINE, EOF;

    public boolean isComment() {
        return this == LINE_COMMENT || this == DOC_COMMENT || this == BLOCK_COMMENT;
    }
}
