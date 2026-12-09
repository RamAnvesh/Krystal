package com.flipkart.krystal.keka.rust.resolve;

import com.flipkart.krystal.keka.rust.ast.ComputedFacet;
import com.flipkart.krystal.keka.rust.ast.Dependency;
import com.flipkart.krystal.keka.rust.ast.Expr;
import com.flipkart.krystal.keka.rust.ast.Field;
import com.flipkart.krystal.keka.rust.ast.ModelDef;
import com.flipkart.krystal.keka.rust.ast.OutputBlock;
import com.flipkart.krystal.keka.rust.ast.SourceLocation;
import com.flipkart.krystal.keka.rust.ast.Statement;
import com.flipkart.krystal.keka.rust.ast.TypeRef;
import com.flipkart.krystal.keka.rust.ast.VajramFile;
import com.flipkart.krystal.keka.rust.diag.Diagnostics;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Checks conditionals and {@code is} (see "Conditionals" in the language spec):
 *
 * <ul>
 *   <li>a plain condition is a {@code bool}, and a subject is not errable;
 *   <li>{@code is} has a union on the left and one of its variants on the right; a name for the
 *       variant's value is written only as an {@code if} arm's condition, and never with {@code not
 *       is} or for a variant without fields;
 *   <li>{@code else} is written exactly when the {@code if} is not exhaustive (only a {@code is}
 *       test covering every variant is), and no arm can never match;
 *   <li>every block gives the same type, where Keka knows it;
 *   <li>{@code throw} in a block needs an errable vajram, and is not allowed in a resolver.
 * </ul>
 *
 * The comparisons themselves are checked by {@link OperatorValidator}.
 */
final class ConditionalValidator {

  private final VajramFile file;
  private final SymbolTable table;
  private final Diagnostics diagnostics;
  private final ExprTypes types;

  private ConditionalValidator(VajramFile file, SymbolTable table, Diagnostics diagnostics) {
    this.file = file;
    this.table = table;
    this.diagnostics = diagnostics;
    this.types = new ExprTypes(table, file);
  }

  static void validate(List<VajramFile> files, SymbolTable table, Diagnostics diagnostics) {
    for (VajramFile file : files) {
      new ConditionalValidator(file, table, diagnostics).validate();
    }
  }

  private void validate() {
    for (ComputedFacet facet : file.vajram().computedFacets()) {
      if (facet instanceof Field field) {
        ExprWalker.walk(field.value(), expr -> check(expr, field.location(), false));
      } else if (facet instanceof Dependency dependency) {
        ExprWalker.walk(
            dependency.invocation(), expr -> check(expr, dependency.invocation().location(), true));
      }
    }
    SourceLocation location = file.vajram().location();
    if (file.vajram().outputBlock() instanceof OutputBlock.Logic logic) {
      ExprWalker.walk(logic.body(), expr -> check(expr, location, false));
    } else if (file.vajram().outputBlock() instanceof OutputBlock.Delegate delegate) {
      ExprWalker.walk(delegate.invocation(), expr -> check(expr, location, true));
    }
  }

  private void check(Expr expr, SourceLocation location, boolean inResolver) {
    if (expr instanceof Expr.IsTest test) {
      checkIsTest(test, location);
      return;
    }
    if (!(expr instanceof Expr.If conditional)) {
      return;
    }
    checkThrows(conditional, location, inResolver);
    if (conditional.isCondition()) {
      TypeRef condition = types.typeOf(conditional.arms().get(0).test());
      if (condition != null && !ExprTypes.isNamed(condition, "bool")) {
        diagnostics.error(
            location, "The condition of an 'if' must be a bool, not '" + describe(condition) + "'");
      }
      requireElse(conditional, location, "a condition");
    } else {
      TypeRef subject = types.typeOf(conditional.subject());
      if (subject != null && subject.errable()) {
        diagnostics.error(
            location,
            "The subject of an 'if' cannot be errable ('"
                + subject.name()
                + "?'): handle the error first, for example with ?default(...)");
        return;
      }
      if (conditional.isVariantTest()) {
        checkVariantTest(conditional, subject, location);
      } else {
        requireElse(conditional, location, "'" + keyword(conditional.operator()) + "'");
      }
    }
    checkArmTypes(conditional, location);
  }

  /** {@code is} outside an {@code if} arm: a bool, with no name for the variant's value. */
  private void checkIsTest(Expr.IsTest test, SourceLocation location) {
    if (test.binding() != null) {
      diagnostics.error(
          location,
          "'"
              + test.variant()
              + " "
              + test.binding().substring(0, test.binding().lastIndexOf("__"))
              + "' can name the variant's value only as the condition of an 'if' arm");
    }
    ModelDef union = unionOf(types.typeOf(test.subject()), location);
    if (union != null && table.resolveArm(union, test.variant()) == null) {
      reportUnknownVariant(union, test.variant(), location);
    }
  }

  private void requireElse(Expr.If conditional, SourceLocation location, String what) {
    if (conditional.elseBlock() == null) {
      diagnostics.error(
          location,
          "An 'if' over "
              + what
              + " must end with an 'else' block: only an 'is' test that covers every variant can"
              + " leave it out");
    }
  }

  private @Nullable ModelDef unionOf(@Nullable TypeRef subject, SourceLocation location) {
    ModelDef union = subject == null ? null : table.model(subject.name());
    if (union == null || !union.isUnion()) {
      diagnostics.error(
          location,
          subject == null
              ? "The left side of 'is' must be a union, and Keka cannot tell its type"
              : "The left side of 'is' must be a union, not '" + describe(subject) + "'");
      return null;
    }
    if (subject.errable()) {
      diagnostics.error(
          location,
          "The left side of 'is' cannot be errable ('"
              + describe(subject)
              + "'): handle the error"
              + " first");
      return null;
    }
    return union;
  }

  private void reportUnknownVariant(ModelDef union, String variant, SourceLocation location) {
    diagnostics.error(
        location,
        "Union '"
            + union.name()
            + "' has no variant '"
            + variant
            + "' (its variants: "
            + String.join(", ", shortNames(table.variantsOf(union)))
            + ")");
  }

  private void checkVariantTest(
      Expr.If conditional, @Nullable TypeRef subject, SourceLocation location) {
    ModelDef union = unionOf(subject, location);
    if (union == null) {
      return;
    }
    Set<String> covered = new LinkedHashSet<>();
    for (Expr.IfArm arm : conditional.arms()) {
      String variant = table.resolveArm(union, arm.variant());
      if (variant == null) {
        reportUnknownVariant(union, arm.variant(), location);
        continue;
      }
      if (arm.binding() != null && conditional.negated()) {
        diagnostics.error(
            location,
            "'not is' matches no variant, so it cannot name one's value ('" + arm.variant() + "')");
      }
      ModelDef model = table.model(variant);
      if (arm.binding() != null && model != null && !model.isUnion() && model.fields().isEmpty()) {
        diagnostics.error(
            location, "Variant '" + arm.variant() + "' has no fields, so there is nothing to bind");
      }
      List<String> matched = table.variantsMatched(variant);
      if (!conditional.negated() && covered.containsAll(matched)) {
        diagnostics.error(
            location,
            "The arm for '" + arm.variant() + "' can never match: earlier arms already cover it");
      }
      covered.addAll(matched);
    }
    if (conditional.negated()) {
      requireElse(conditional, location, "'not is'");
      return;
    }
    List<String> missing = new ArrayList<>(table.variantsOf(union));
    missing.removeAll(covered);
    if (conditional.elseBlock() == null && !missing.isEmpty()) {
      diagnostics.error(
          location,
          "This 'if' does not cover variant(s) "
              + String.join(", ", shortNames(missing))
              + " of union '"
              + union.name()
              + "': add arms for them, or an 'else' block");
    } else if (conditional.elseBlock() != null && missing.isEmpty()) {
      diagnostics.error(
          location,
          "The 'else' block can never run: the arms already cover every variant of '"
              + union.name()
              + "', so leave it out");
    }
  }

  /** A {@code throw} in a block fails the element: not in a resolver, and only when errable. */
  private void checkThrows(Expr.If conditional, SourceLocation location, boolean inResolver) {
    List<com.flipkart.krystal.keka.rust.ast.LogicBlock> blocks = new ArrayList<>();
    conditional.arms().forEach(arm -> blocks.add(arm.block()));
    if (conditional.elseBlock() != null) {
      blocks.add(conditional.elseBlock());
    }
    boolean throwsHere =
        blocks.stream()
            .anyMatch(
                block -> block.statements().stream().anyMatch(Statement.Throw.class::isInstance));
    if (!throwsHere) {
      return;
    }
    if (inResolver) {
      diagnostics.error(
          location,
          "A 'throw' in an 'if' fails the element, which a resolver cannot do yet: compute the"
              + " value in a field and pass the field to the resolver");
    } else if (!table.isErrable(file)) {
      diagnostics.error(
          location,
          "Vajram '"
              + file.vajram().name()
              + "' is non-errable ('out "
              + file.vajram().outputType().name()
              + "') so it cannot 'throw' - declare 'out "
              + file.vajram().outputType().name()
              + "?' or make it async");
    }
  }

  /**
   * Every block gives the same type. Blocks that give models are left to the declaration they feed,
   * which may be a union that each of them converts to.
   */
  private void checkArmTypes(Expr.If conditional, SourceLocation location) {
    TypeRef first = null;
    for (Expr value : ExprTypes.armValues(conditional)) {
      TypeRef type = value == null ? TypeRef.simple("void") : types.typeOf(value);
      if (type == null || table.model(type.name()) != null) {
        continue;
      }
      if (first == null) {
        first = type;
      } else if (!ExprTypes.sameType(first, type)) {
        diagnostics.error(
            location,
            "The blocks of an 'if' give different types: '"
                + describe(first)
                + "' and '"
                + describe(type)
                + "'");
        return;
      }
    }
  }

  private static List<String> shortNames(List<String> models) {
    return models.stream().map(ModelDef::shortName).toList();
  }

  private static String describe(TypeRef type) {
    return type.name() + (type.errable() ? "?" : "");
  }

  private static String keyword(@Nullable String operator) {
    return operator == null ? "" : OperatorValidator.keyword(operator);
  }
}
