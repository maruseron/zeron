package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticLabel;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.List;

/// ZEP-0260: validates the `immutable` class declaration commitment against the existing
/// ZEP-0196 deep-immutability derivation. This class adds no derivation rules and no second
/// immutability semantics; it only turns a non-parameter structural refutation into a diagnostic
/// whose primary location is the modifier and whose related labels identify the offending causes.
final class CheckedImmutability {
    private CheckedImmutability() {}

    private record Cause(Token token, String detail) {}

    static void validateAll(final ResolutionContext context, final List<CompilationUnit> units) {
        final var environment = TypeImmutability.Environment.of(context);
        for (final var unit : units) {
            if (unit.metadataOnly()) continue;
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (!(entry.declaration() instanceof Stmt.ClassDecl declaration)) continue;
                if (!declaration.immutable()) continue;
                context.currentSourcePath = unit.sourcePath();
                validate(context, environment, declaration, unit.sourcePath());
            }
        }
    }

    private static void validate(final ResolutionContext context,
                                 final TypeImmutability.Environment environment,
                                 final Stmt.ClassDecl declaration,
                                 final String sourcePath) {
        final var result = TypeImmutability.classify(environment,
                new NominalDescriptor(declaration.name().lexeme()));
        if (!result.isNotImmutable()) return;

        final var causes = causes(context, environment, declaration);
        final var primary = declaration.immutableModifier();
        final var labels = new ArrayList<DiagnosticLabel>();
        for (final var cause : causes) {
            labels.add(new DiagnosticLabel(spanFor(cause.token(), sourcePath), cause.detail()));
        }
        if (labels.isEmpty()) {
            labels.add(new DiagnosticLabel(spanFor(declaration.name(), sourcePath),
                    "the class does not satisfy the existing deep-immutability derivation"));
        }
        final var detail = causes.isEmpty()
                ? "the class does not satisfy the existing deep-immutability derivation"
                : causes.getFirst().detail();
        final var extra = causes.size() > 1 ? " (and " + (causes.size() - 1) + " more)" : "";
        final var message = "Immutable class '" + declaration.name().lexeme()
                + "' does not satisfy deep immutability: " + detail + extra;
        final var diagnostic = new Diagnostic(
                DiagnosticCatalog.CHECKED_IMMUTABILITY_NOT_SATISFIED.code(),
                DiagnosticCatalog.CHECKED_IMMUTABILITY_NOT_SATISFIED.severity(),
                message,
                spanFor(primary, sourcePath),
                labels,
                List.of(),
                List.of(),
                List.of());
        context.diagnostics.record(ResolutionError.fromDiagnostic(diagnostic), sourcePath);
    }

    private static List<Cause> causes(final ResolutionContext context,
                                      final TypeImmutability.Environment environment,
                                      final Stmt.ClassDecl declaration) {
        final var causes = new ArrayList<Cause>();
        for (final var method : declaration.methods()) {
            if (method.isMutating()) {
                causes.add(new Cause(method.name(),
                        "member '" + method.name().lexeme() + "' is mutating"));
            } else if (TypeImmutability.exposesMutableView(method.typeDescriptor().returnType())) {
                causes.add(new Cause(method.name(),
                        "member '" + method.name().lexeme() + "' exposes a mutable view"));
            }
        }
        for (final var property : declaration.properties()) {
            if (property.isMutating() || property.setterBody() != null) {
                causes.add(new Cause(property.name(),
                        "property '" + property.name().lexeme() + "' is writable"));
            } else if (TypeImmutability.exposesMutableView(property.type())) {
                causes.add(new Cause(property.name(),
                        "property '" + property.name().lexeme() + "' exposes a mutable view"));
            }
        }
        for (final var field : declaration.fields()) {
            addTypeCause(context, environment, causes, field.name(), field.type(), "field");
        }
        for (final var component : declaration.dataComponents()) {
            addTypeCause(context, environment, causes, component.name(), component.type(), "component");
        }
        return causes;
    }

    private static void addTypeCause(final ResolutionContext context,
                                     final TypeImmutability.Environment environment,
                                     final List<Cause> causes,
                                     final Token name,
                                     final TypeDescriptor type,
                                     final String kind) {
        if (!TypeImmutability.classify(environment, type).isNotImmutable()) return;
        final var refutation = TypeImmutability.describeRefutation(context, type);
        final var detail = refutation != null
                ? kind + " '" + name.lexeme() + "': " + refutation
                : kind + " '" + name.lexeme() + "' has type '" + TypeFormatter.format(type)
                        + "', which is not deeply immutable";
        causes.add(new Cause(name, detail));
    }

    private static SourceSpan spanFor(final Token token, final String sourcePath) {
        final var span = token.span();
        if (span.sourcePath() != null || sourcePath == null) return span;
        return new SourceSpan(sourcePath, span.start(), span.end());
    }
}
