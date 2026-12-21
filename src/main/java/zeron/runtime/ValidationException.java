package zeron.runtime;

/**
 * Raised when a guarded newtype validator rejects a value during a checked {@code new} call.
 *
 * <p>This is a host exception, not a Zeron effect: source code cannot handle it, and it propagates
 * to the caller or the host like a failed checked cast. The message identifies the declaration and
 * deliberately omits the rejected value.
 */
public final class ValidationException extends IllegalArgumentException {
    public ValidationException(final String qualifiedName) {
        super("Guarded newtype '" + qualifiedName + "' rejected the supplied value.");
    }

    public ValidationException(final String functionName, final String parameterName) {
        super("Parameter refinement on '" + parameterName + "' of '" + functionName
                + "' rejected the supplied value.");
    }
}
