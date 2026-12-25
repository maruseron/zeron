package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.StandardLibrary;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ModelMappingAnnotationTest {
    private static final String BASE = """
            package mappingannotations;

            import zeron.lang.Model;

            public class User {
                public property name: String;
                public constructor new;
            }

            public contract SqlModel<T admits nullable + mutable> requires Model<T> {
                property tableName: String;
            }
            """;

    private static CompilationUnit parse(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnit("src/main.zn");
    }

    private static List<Diagnostic> errors(final String source) {
        return CompiledStandardLibraryFixture
                .resolveUnitsWithDiagnostics(List.of(parse(source))).errors();
    }

    @Test
    public void acceptsAnnotationsOnFieldMappingClauses() {
        final var unit = parse(BASE + """
                public annotation PrimaryKey on MAPPING;
                public annotation Column(length: Int = 0) on MAPPING;

                public model UserSql is SqlModel<User> {
                    tableName = "users";

                    @PrimaryKey @Column(length = 64)
                    name -> "user_name";
                }
                """);
        final var result = CompiledStandardLibraryFixture
                .resolveUnitsWithDiagnostics(List.of(unit));

        assertTrue(result.errors().toString(), result.errors().isEmpty());
        final var site = unit.annotationSites().stream()
                .filter(candidate -> candidate.target() == Stmt.AnnotationTarget.MAPPING)
                .findFirst().orElseThrow();
        assertEquals("mappingannotations.UserSql.name", site.targetName());
        assertEquals(2, site.applications().size());
        assertEquals("mappingannotations.PrimaryKey",
                site.applications().getFirst().resolvedName());
        assertEquals("mappingannotations.Column", site.applications().get(1).resolvedName());
    }

    @Test
    public void rejectsAnnotationThatDoesNotListTheMappingTarget() {
        final var errors = errors(BASE + """
                public annotation Marker on FIELD;

                public model UserSql is SqlModel<User> {
                    tableName = "users";

                    @Marker
                    name -> "user_name";
                }
                """);

        assertTrue(errors.toString(), errors.stream()
                .anyMatch(error -> error.message().contains("does not target this declaration")));
    }

    @Test
    public void rejectsDuplicateApplicationOnOneClause() {
        final var errors = errors(BASE + """
                public annotation PrimaryKey on MAPPING;

                public model UserSql is SqlModel<User> {
                    tableName = "users";

                    @PrimaryKey @PrimaryKey
                    name -> "user_name";
                }
                """);

        assertTrue(errors.toString(), errors.stream()
                .anyMatch(error -> error.message().contains("may only be applied once")));
    }

    @Test
    public void requiresPublicAnnotationsOnPublicModels() {
        final var errors = errors(BASE + """
                annotation Internal on MAPPING;

                public model UserSql is SqlModel<User> {
                    tableName = "users";

                    @Internal
                    name -> "user_name";
                }
                """);

        assertTrue(errors.toString(), errors.stream()
                .anyMatch(error -> error.message().contains("must be public")));
    }

    @Test
    public void rejectsAnnotationsOnAssignmentClauses() {
        final var parsed = Parser.of(Scanner.from(BASE + """
                public annotation PrimaryKey on MAPPING;

                public model UserSql is SqlModel<User> {
                    @PrimaryKey
                    tableName = "users";

                    name -> "user_name";
                }
                """).scanTokens()).parseCompilationUnitWithDiagnostics("src/main.zn", "");

        assertTrue(parsed.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.message().contains("field-mapping clauses")));
    }
}
