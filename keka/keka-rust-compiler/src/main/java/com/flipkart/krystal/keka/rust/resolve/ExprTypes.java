package com.flipkart.krystal.keka.rust.resolve;

import com.flipkart.krystal.keka.rust.ast.Accessor;
import com.flipkart.krystal.keka.rust.ast.ComputedFacet;
import com.flipkart.krystal.keka.rust.ast.Dependency;
import com.flipkart.krystal.keka.rust.ast.Expr;
import com.flipkart.krystal.keka.rust.ast.Field;
import com.flipkart.krystal.keka.rust.ast.InjectionDecl;
import com.flipkart.krystal.keka.rust.ast.InputDecl;
import com.flipkart.krystal.keka.rust.ast.ModelDef;
import com.flipkart.krystal.keka.rust.ast.OutputBlock;
import com.flipkart.krystal.keka.rust.ast.Statement;
import com.flipkart.krystal.keka.rust.ast.TypeRef;
import com.flipkart.krystal.keka.rust.ast.VajramDef;
import com.flipkart.krystal.keka.rust.ast.VajramFile;
import com.flipkart.krystal.keka.rust.system.MathFunction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The static types of a vajram's expressions, as far as Keka knows them: inputs, injections, facets
 * and locals have declared types, literals and operators have fixed rules, and model fields are
 * typed. Anything else (results of native method calls) is unknown ({@code null}); unknown operands
 * are left for the target compiler to check.
 */
public final class ExprTypes {

  private static final Set<String> INTEGERS =
      Set.of("int", "int32", "int64", "int128", "uint32", "uint64", "uint128");
  private static final Set<String> FLOATS = Set.of("float", "float32", "float64", "double");

  private final @Nullable SymbolTable table;
  private final List<VajramFile.ImportDecl> imports;
  private final Map<String, TypeRef> names = new HashMap<>();

  public ExprTypes(@Nullable SymbolTable table, VajramFile file) {
    this(table, file.vajram(), file.imports());
  }

  public ExprTypes(@Nullable SymbolTable table, VajramDef vajram) {
    this(table, vajram, List.of());
  }

  private ExprTypes(
      @Nullable SymbolTable table, VajramDef vajram, List<VajramFile.ImportDecl> imports) {
    this.table = table;
    this.imports = imports;
    for (InputDecl input : vajram.inputs()) {
      names.put(input.name(), input.type());
    }
    for (InjectionDecl injection : vajram.injections()) {
      names.put(injection.name(), injection.type());
    }
    for (ComputedFacet facet : vajram.computedFacets()) {
      if (facet instanceof Field field) {
        names.put(field.name(), field.fanout() ? listOf(field.type()) : field.type());
      } else if (facet instanceof Dependency dependency) {
        boolean fanout = dependency.fanout() || dependency.invocation().fanout();
        names.put(dependency.name(), fanout ? listOf(dependency.type()) : dependency.type());
      }
    }
    if (vajram.outputBlock() instanceof OutputBlock.Logic logic) {
      for (Statement statement : logic.body().statements()) {
        if (statement instanceof Statement.Assign assign) {
          names.put(assign.decl().name(), assign.decl().type());
        }
      }
    }
  }

  public List<VajramFile.ImportDecl> imports() {
    return imports;
  }

  public static boolean isInteger(@Nullable TypeRef type) {
    return type != null && INTEGERS.contains(type.name()) && type.typeArgs().isEmpty();
  }

  public static boolean isFloat(@Nullable TypeRef type) {
    return type != null && FLOATS.contains(type.name()) && type.typeArgs().isEmpty();
  }

  public static boolean isNumeric(@Nullable TypeRef type) {
    return isInteger(type) || isFloat(type);
  }

  public static boolean isNamed(@Nullable TypeRef type, String name) {
    return type != null && type.name().equals(name) && type.typeArgs().isEmpty();
  }

  /** Whether two types are the same, ignoring mutability and completion markers. */
  public static boolean sameType(TypeRef first, TypeRef second) {
    if (!first.name().equals(second.name())
        || first.errable() != second.errable()
        || first.typeArgs().size() != second.typeArgs().size()) {
      return false;
    }
    for (int i = 0; i < first.typeArgs().size(); i++) {
      if (!sameType(first.typeArgs().get(i), second.typeArgs().get(i))) {
        return false;
      }
    }
    return true;
  }

  public static TypeRef plain(TypeRef type) {
    return new TypeRef(type.name(), type.typeArgs(), type.grouperType(), false, false, false);
  }

  private static TypeRef errable(TypeRef type) {
    return new TypeRef(type.name(), type.typeArgs(), type.grouperType(), true, false, false);
  }

  private static TypeRef listOf(TypeRef element) {
    return new TypeRef("List", List.of(plain(element)), false, false, false, false);
  }

  /** The type of an expression, or null when Keka does not know it. */
  public @Nullable TypeRef typeOf(Expr expr) {
    if (expr instanceof Expr.VarUse use) {
      if (use.name().equals("nil")) {
        return null;
      }
      TypeRef type = names.get(use.name());
      return type == null ? null : use.errableSuffix() ? errable(type) : withoutCompletion(type);
    }
    if (expr instanceof Expr.StringLiteral) {
      return TypeRef.simple("string");
    }
    if (expr instanceof Expr.IntLiteral) {
      return TypeRef.simple("int64");
    }
    if (expr instanceof Expr.FloatLiteral) {
      return TypeRef.simple("float64");
    }
    if (expr instanceof Expr.BoolLiteral || expr instanceof Expr.Not) {
      return TypeRef.simple("bool");
    }
    if (expr instanceof Expr.BinaryOp binary) {
      return typeOfBinary(binary);
    }
    if (expr instanceof Expr.NewModel newModel) {
      return TypeRef.simple(newModel.name());
    }
    if (expr instanceof Expr.FuncChain chain && chain.calls().size() == 1) {
      return typeOfBareCall(chain.calls().get(0));
    }
    if (expr instanceof Expr.MemberAccess access && access.accessor() == Accessor.DOT) {
      TypeRef target = typeOf(access.target());
      ModelDef model = target == null || table == null ? null : table.model(target.name());
      if (model != null && !target.errable()) {
        for (ModelDef.FieldDecl field : model.fields()) {
          if (field.name().equals(access.member())) {
            return field.type();
          }
        }
      }
    }
    return null;
  }

  /**
   * A bare call is a call to a vajram: its declared output, errable ({@code T?}) when the callee
   * is. {@code max} and {@code min} return their operands' type; {@code round} returns an {@code
   * int64}.
   */
  public @Nullable TypeRef typeOfBareCall(Expr.Call call) {
    if (call.isNew() || call.isSpecial()) {
      return null;
    }
    var math = MathFunction.lookup(call.name(), imports);
    if (math.isPresent()) {
      if (math.get() == MathFunction.ROUND) {
        return TypeRef.simple("int64");
      }
      if (call.args().size() != 2) {
        return null;
      }
      return operandType(new Expr.BinaryOp(call.args().get(0), "max", call.args().get(1)));
    }
    VajramFile callee = table == null ? null : table.lookup(call.name());
    if (callee == null) {
      return null;
    }
    TypeRef output = withoutCompletion(callee.vajram().outputType());
    return table.isErrable(callee) ? errable(output) : output;
  }

  private static TypeRef withoutCompletion(TypeRef type) {
    return new TypeRef(
        type.name(), type.typeArgs(), type.grouperType(), type.errable(), false, false);
  }

  private @Nullable TypeRef typeOfBinary(Expr.BinaryOp binary) {
    return switch (binary.operator()) {
      case "<", "<=", ">", ">=", "==", "&&", "||" -> TypeRef.simple("bool");
      default -> {
        TypeRef operand = operandType(binary);
        if (operand == null) {
          yield null;
        }
        boolean division = binary.operator().equals("/") || binary.operator().equals("%");
        yield division && isInteger(operand) && !isNonZeroConstant(binary.right())
            ? errable(operand)
            : operand;
      }
    };
  }

  /**
   * The type both operands share, once a numeric literal takes the type of the other operand: in
   * {@code count + 1}, {@code 1} is whatever {@code count} is. Null when neither side is known.
   */
  public @Nullable TypeRef operandType(Expr.BinaryOp binary) {
    TypeRef left = typeOf(binary.left());
    TypeRef right = typeOf(binary.right());
    if (isAdaptableLiteral(binary.left(), right)) {
      return right;
    }
    if (isAdaptableLiteral(binary.right(), left)) {
      return left;
    }
    return left != null ? left : right;
  }

  /** The types of the two operands after literal adoption: {@code [left, right]}. */
  public @Nullable TypeRef[] operandTypes(Expr.BinaryOp binary) {
    TypeRef left = typeOf(binary.left());
    TypeRef right = typeOf(binary.right());
    if (isAdaptableLiteral(binary.left(), right)) {
      left = right;
    } else if (isAdaptableLiteral(binary.right(), left)) {
      right = left;
    }
    return new TypeRef[] {left, right};
  }

  /** An integer literal takes any numeric type; a float literal only a float type. */
  private static boolean isAdaptableLiteral(Expr literal, @Nullable TypeRef other) {
    if (other == null || other.errable()) {
      return false;
    }
    return (literal instanceof Expr.IntLiteral && isNumeric(other))
        || (literal instanceof Expr.FloatLiteral && isFloat(other));
  }

  public static boolean isNonZeroConstant(Expr expr) {
    return expr instanceof Expr.IntLiteral literal
        && !literal.text().replace("-", "").matches("0+");
  }
}
