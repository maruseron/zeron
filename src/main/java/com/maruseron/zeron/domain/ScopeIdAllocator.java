package com.maruseron.zeron.domain;

/// Allocates per-run identifiers for type-parameter scopes, lambda scopes, captures, and Java
/// generic-signature type parameters. Each run owns one allocator so concurrent resolutions do
/// not share mutable counters.
public final class ScopeIdAllocator {
    private int nextTypeParameterScopeId;
    private int nextCaptureId;
    private int nextLambdaConstraintScopeId;
    private int nextLambdaTypeScopeId = Integer.MIN_VALUE + 1_000;
    private int nextJavaSignatureScopeId;

    public ScopeIdAllocator() {}

    public ScopeIdAllocator(final int initialTypeParameterScopeId) {
        nextTypeParameterScopeId = initialTypeParameterScopeId;
    }

    public int nextTypeParameterScopeId() {
        return ++nextTypeParameterScopeId;
    }

    public int nextCaptureId() {
        return ++nextCaptureId;
    }

    public int nextLambdaConstraintScopeId() {
        return ++nextLambdaConstraintScopeId;
    }

    public int nextLambdaTypeScopeId() {
        return ++nextLambdaTypeScopeId;
    }

    public int nextJavaSignatureScopeId() {
        return -(++nextJavaSignatureScopeId);
    }
}
