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
 * Checks conditionals and {@code isa} (see "Conditionals" in the language spec):
 *
 * <ul>
 *   <li>a plain condition is a {@code bool}, and a subject is not errable;
 *   <li>{@code isa} has a union on the left and one of its variants on the right; a name for the
 *       variant's value is written only as an {@code if} arm's condition, and never with {@code not
 *       isa} or for a variant without fields; a name that is written is used ({@code _} otherwise);
 *   <li>a catch-all arm ({@code v)} or {@code _)}) is the last arm, and its name is not a
 *       variant's;
 *   <li>{@code else} is written exactly when the {@code if} is not exhaustive (only an {@code isa}
 *       test covering every variant, or with a catch-all, is), and no arm can never match;
 *   <li>every block gives the same type, where Keka knows it;
 *   <li>an {@code err} statement in a block needs an errable vajram, and is not allowed in a
 *       resolver.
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

  /** {@code isa} outside an {@code if} arm: a bool, with no name for the variant's value. */
  private void checkIsTest(Expr.IsTest test, SourceLocation location) {
    if (test.binding() != null) {
      diagnostics.error(
          location,
          "'"
              + written(test.binding())
              + ": "
              + test.variant()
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
              + " must end with an 'else' block: only an 'isa' test that covers every variant can"
              + " leave it out");
    }
  }

  private @Nullable ModelDef unionOf(@Nullable TypeRef subject, SourceLocation location) {
    ModelDef union = subject == null ? null : table.model(subject.name());
    if (union == null || !union.isUnion()) {
      diagnostics.error(
          location,
          subject == null
              ? "The left side of 'isa' must be a union, and Keka cannot tell its type"
              : "The left side of 'isa' must be a union, not '" + describe(subject) + "'");
      return null;
    }
    if (subject.errable()) {
      diagnostics.error(
          location,
          "The left side of 'isa' cannot be errable ('"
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
    boolean catchAll = false;
    List<Expr.IfArm> arms = conditional.arms();
    for (int i = 0; i < arms.size(); i++) {
      Expr.IfArm arm = arms.get(i);
      checkBindingUsed(arm, location);
      if (arm.isCatchAll()) {
        catchAll = checkCatchAll(conditional, union, arm, i, covered, location);
        continue;
      }
      String variant = table.resolveArm(union, arm.variant());
      if (variant == null) {
        reportUnknownVariant(union, arm.variant(), location);
        continue;
      }
      if (arm.binding() != null && conditional.negated()) {
        diagnostics.error(
            location,
            "'not isa' matches no variant, so it cannot name one's value ('"
                + written(arm.binding())
                + ": "
                + arm.variant()
                + "'): write '_: "
                + arm.variant()
                + "'");
      }
      ModelDef model = table.model(variant);
      if (arm.binding() != null && model != null && !model.isUnion() && model.fields().isEmpty()) {
        diagnostics.error(
            location,
            "Variant '"
                + arm.variant()
                + "' has no fields, so there is nothing to bind: write '_: "
                + arm.variant()
                + "'");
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
      requireElse(conditional, location, "'not isa'");
      return;
    }
    List<String> missing = new ArrayList<>(table.variantsOf(union));
    missing.removeAll(covered);
    if (catchAll) {
      if (conditional.elseBlock() != null) {
        diagnostics.error(
            location,
            "The 'else' block can never run: the catch-all arm already takes every remaining"
                + " variant, so leave it out");
      }
      return;
    }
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

  /**
   * A catch-all arm: the last arm, not negated, matching at least one variant, and not named after
   * a variant (which would be a typo for {@code _: Variant)}). Returns whether it is valid.
   */
  private boolean checkCatchAll(
      Expr.If conditional,
      ModelDef union,
      Expr.IfArm arm,
      int index,
      Set<String> covered,
      SourceLocation location) {
    String name = arm.binding() == null ? "_" : written(arm.binding());
    if (conditional.negated()) {
      diagnostics.error(location, "'not isa' cannot have a catch-all arm ('" + name + ")')");
      return false;
    }
    if (index != conditional.arms().size() - 1) {
      diagnostics.error(
          location,
          "The catch-all arm '" + name + ")' must be the last: the arms after it can never match");
      return false;
    }
    if (arm.binding() != null
        && (table.resolveArm(union, name) != null || table.model(name) != null)) {
      diagnostics.error(
          location,
          "'"
              + name
              + ")' is a catch-all whose binding is named like model '"
              + name
              + "': to match that variant without binding it, write '_: "
              + name
              + ")'");
      return false;
    }
    if (covered.containsAll(table.variantsOf(union))) {
      diagnostics.error(
          location,
          "The catch-all arm '"
              + name
              + ")' can never match: earlier arms already cover every"
              + " variant of '"
              + union.name()
              + "'");
    }
    return true;
  }

  /**
   * A name written for a binding is used in its arm's block; an unused binding is written {@code
   * _}.
   */
  private void checkBindingUsed(Expr.IfArm arm, SourceLocation location) {
    String binding = arm.binding();
    if (binding == null) {
      return;
    }
    boolean[] used = {false};
    ExprWalker.walk(
        arm.block(),
        expr -> {
          if (expr instanceof Expr.VarUse use && use.name().equals(binding)) {
            used[0] = true;
          }
        });
    if (!used[0]) {
      String name = written(binding);
      diagnostics.error(
          location,
          "'"
              + name
              + "' is bound but never used: write '_"
              + (arm.isCatchAll() ? ")'" : ": " + arm.variant() + ")'")
              + " instead");
    }
  }

  /** The name a binding was written with: {@code c__7} was written {@code c}. */
  private static String written(String binding) {
    int marker = binding.lastIndexOf("__");
    return marker < 0 ? binding : binding.substring(0, marker);
  }

  /**
   * An {@code err} statement in a block fails the element: not in a resolver, and only when
   * errable.
   */
  private void checkThrows(Expr.If conditional, SourceLocation location, boolean inResolver) {
    List<com.flipkart.krystal.keka.rust.ast.LogicBlock> blocks = new ArrayList<>();
    conditional.arms().forEach(arm -> blocks.add(arm.block()));
    if (conditional.elseBlock() != null) {
      blocks.add(conditional.elseBlock());
    }
    boolean throwsHere =
        blocks.stream()
            .anyMatch(
                block -> block.statements().stream().anyMatch(Statement.Fail.class::isInstance));
    if (!throwsHere) {
      return;
    }
    if (inResolver) {
      diagnostics.error(
          location,
          "An 'err' statement in an 'if' fails the element, which a resolver cannot do yet: compute the"
              + " value in a field and pass the field to the resolver");
    } else if (!table.isErrable(file)) {
      diagnostics.error(
          location,
          "Vajram '"
              + file.vajram().name()
              + "' is non-errable ('out "
              + file.vajram().outputType().name()
              + "') so it cannot fail with 'err' - declare 'out "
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
