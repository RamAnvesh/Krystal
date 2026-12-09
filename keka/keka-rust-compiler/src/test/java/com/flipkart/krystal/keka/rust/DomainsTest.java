package com.flipkart.krystal.keka.rust;

import static org.assertj.core.api.Assertions.assertThat;

import com.flipkart.krystal.keka.rust.diag.Diagnostics;
import com.flipkart.krystal.keka.rust.parse.AstBuilder;
import com.flipkart.krystal.keka.rust.resolve.Resolver;
import com.flipkart.krystal.keka.rust.resolve.SymbolTable;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Error domains: inference, what callers see, and what the compiler checks. */
class DomainsTest {

  private static final String ERRORS =
      """
      package test;
      err NotFound(id: string)
      err Invalid(reason: string)
      `union err LookupError { NotFound; Invalid; }
      `val model Holder(value: string?)
      `val model Keeper(value: string?<NotFound>)
      """;

  /** A vajram that is not public and fails with NotFound for a negative n. */
  private static final String FIND =
      "vajram find(n: int64) out string? {\n"
          + "  x: string = if (n lt 0) { err new NotFound(id = \"x\"); } else { \"ok\" };\n"
          + "  { x }\n"
          + "}\n";

  private static String diagnose(String source) {
    Diagnostics diagnostics = new Diagnostics();
    var parsed = new AstBuilder(diagnostics).buildSource(Path.of("domains.keka"), source);
    var table =
        SymbolTable.build(parsed.vajrams(), parsed.annotationDefs(), parsed.models(), diagnostics);
    Resolver.validate(parsed.vajrams(), table, diagnostics);
    return diagnostics.all().toString();
  }

  @Test
  void acceptsValidDomains() {
    for (String source :
        List.of(
            // Inferred for a vajram that is not public.
            FIND,
            // Declared, and covering the body.
            FIND.replace("out string?", "out string?<NotFound>"),
            FIND.replace("out string?", "out string?<LookupError>"),
            FIND.replace("out string?", "out string?<err>"),
            FIND.replace("out string?", "out string?<_>"),
            // A wider declared domain leaves room to grow.
            FIND.replace("out string?", "out string?<NotFound, Invalid>"),
            // A public now vajram's bare `T?` is nullable: fine when it raises nothing.
            "vajram v(a: string) out string? permit callers public { { a } }\n",
            // A public soon vajram declares its domain; delegation errors are never written.
            "vajram v(a: string) out string~<> permit callers public { { a } }\n",
            // Propagating a callee's errors into a declared domain that holds them.
            FIND
                + "vajram caller(n: int64) out string?<NotFound> permit callers public {\n"
                + "  r: string = find(n = n);\n"
                + "  { r }\n"
                + "}\n",
            // A handled facet adds nothing.
            FIND
                + "vajram caller(n: int64) out string?<> permit callers public {\n"
                + "  r: string? = find(n = n);\n"
                + "  { r?default(\"\") }\n"
                + "}\n",
            // A facet's written domain holds the callee's.
            FIND
                + "vajram caller(n: int64) out bool {\n"
                + "  r: string?<NotFound> = find(n = n);\n"
                + "  { r?errorPresent() }\n"
                + "}\n",
            // An input that accepts the errors passed to it.
            FIND
                + "vajram sink(s: string?<NotFound>) out bool { { s?errorPresent() } }\n"
                + "vajram caller(n: int64) out bool {\n"
                + "  r: string? = find(n = n);\n"
                + "  b: bool = sink(s = r);\n"
                + "  { b }\n"
                + "}\n",
            // A model field that holds the errors stored in it.
            FIND
                + "vajram caller(n: int64) out bool {\n"
                + "  r: string? = find(n = n);\n"
                + "  k: Keeper = new Keeper(value = r);\n"
                + "  { true }\n"
                + "}\n")) {
      assertThat(diagnose(ERRORS + source)).as(source).isEqualTo("[]");
    }
  }

  @Test
  void rejectsInvalidDomains() {
    record Case(String source, String expectedError) {}
    for (Case testCase :
        List.of(
            new Case(
                FIND.replace("out string?", "out string?<Invalid>"),
                "can fail with NotFound, which its domain <Invalid> does not hold"),
            new Case(
                FIND.replace("out string?", "out string?<>"),
                "can fail with NotFound, which its domain <> does not hold"),
            new Case(
                FIND.replace("out string? {", "out string? permit callers public {"),
                "a bare 'string?' on a public now vajram means '<>'"),
            new Case(
                "vajram v(a: string) out string~ permit callers public { { a } }\n",
                "Public vajram 'v' must declare its error domain"),
            new Case(
                "vajram v(a: int64, b: int64) out int64?<> { { a + b } }\n",
                "can fail with Overflow"),
            new Case(
                "vajram v(a: int64, b: int64) out int64?<> { { a div b } }\n",
                "can fail with DivideByZero"),
            // Errors propagate through callers: inferred to a fixed point.
            new Case(
                FIND
                    + "vajram middle(n: int64) out string? { r: string = find(n = n); { r } }\n"
                    + "vajram top(n: int64) out string?<> { r: string = middle(n = n); { r } }\n",
                "'top' can fail with NotFound"),
            new Case(
                FIND
                    + "vajram caller(n: int64) out bool {\n"
                    + "  r: string?<Invalid> = find(n = n);\n"
                    + "  { r?errorPresent() }\n"
                    + "}\n",
                "'find' can also fail with NotFound"),
            new Case(
                FIND
                    + "vajram sink(s: string?) out bool { { s?errorPresent() } }\n"
                    + "vajram caller(n: int64) out bool {\n"
                    + "  r: string? = find(n = n);\n"
                    + "  b: bool = sink(s = r);\n"
                    + "  { b }\n"
                    + "}\n",
                "Input 's' of 'sink' accepts a value or nil, no errors"),
            new Case(
                FIND
                    + "vajram caller(n: int64) out bool {\n"
                    + "  r: string? = find(n = n);\n"
                    + "  h: Holder = new Holder(value = r);\n"
                    + "  { true }\n"
                    + "}\n",
                "Field 'value' of model 'Holder' holds a value or nil, no errors"),
            new Case(
                "vajram v(a: string) out string?<Missing> { { a } }\n",
                "'Missing' in domain <Missing> is not an error model"),
            new Case(
                "vajram v(a: string) out string?<OutOfMemory> { { a } }\n",
                "'OutOfMemory' is a nonlocal error"),
            new Case(
                "vajram v(a: string?<_>) out string { { \"\" } }\n", "cannot infer its domain"),
            new Case("`val model M(x: string?<_>)\n", "cannot infer its domain"),
            new Case("err Overflow()\n", "clashes with the language's error model"))) {
      assertThat(diagnose(ERRORS + testCase.source()))
          .as(testCase.source())
          .contains(testCase.expectedError());
    }
  }
}
