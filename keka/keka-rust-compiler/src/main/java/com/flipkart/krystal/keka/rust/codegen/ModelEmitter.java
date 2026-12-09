package com.flipkart.krystal.keka.rust.codegen;

import com.flipkart.krystal.keka.rust.ast.Expr;
import com.flipkart.krystal.keka.rust.ast.ModelDef;
import com.flipkart.krystal.keka.rust.ast.ModelFile;
import com.flipkart.krystal.keka.rust.ast.TypeRef;
import com.flipkart.krystal.keka.rust.resolve.ModelTraits;
import com.flipkart.krystal.keka.rust.resolve.SymbolTable;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Emits Rust for models. A value model derives its comparison traits. An entity compares and hashes
 * by its {@code `idField} fields only. Field names keep their Keka spelling (with {@code
 * non_snake_case} allowed), so a member access in Keka is a plain transliteration.
 */
final class ModelEmitter {

  private ModelEmitter() {}

  static void emitModel(RustWriter w, ModelDef model, SymbolTable table) {
    if (model.isUnion()) {
      emitUnion(w, model, table);
      return;
    }
    boolean entity = model.isEntity();
    // An object has identity: it is never copied, and is equal only to itself (see ExprEmitter).
    List<String> derives =
        new ArrayList<>(model.isObject() ? List.of("Debug") : List.of("Debug", "Clone"));
    if (!entity && !model.isObject()) {
      derives.add("PartialEq");
      if (ModelTraits.isEq(table, model)) {
        derives.add("Eq");
      }
      if (ModelTraits.isHash(table, model)) {
        derives.add("Hash");
      }
    }
    w.line("#[derive(" + String.join(", ", derives) + ")]");
    w.line("#[allow(non_snake_case)]");
    if (table.isInlineVariant(model.name())) {
      w.line("#[allow(non_camel_case_types)]");
    }
    w.openBlock("pub struct " + Naming.rustModelName(model.name()));
    for (ModelDef.FieldDecl field : model.fields()) {
      w.line("pub " + field.name() + ": " + TypeMapper.toRustValueType(field.type()) + ",");
    }
    w.closeBlock();
    if (entity) {
      emitEntityIdentity(w, model);
    }
    w.blank();
  }

  /**
   * A union is a Rust enum with one variant per concrete variant (unions listed inside are
   * flattened), each holding that model's value. The models declared inside the union are emitted
   * first, as structs named {@code Union_Variant}. {@code From} conversions let a variant, or a
   * union whose variants are all variants of this one, be used where this union is expected.
   */
  private static void emitUnion(RustWriter w, ModelDef union, SymbolTable table) {
    for (ModelDef.Variant variant : union.variants()) {
      if (variant.isInline()) {
        ModelDef inline = table.model(ModelDef.inlineVariantName(union.name(), variant.name()));
        if (inline != null) {
          emitModel(w, inline, table);
        }
      }
    }
    String name = Naming.rustModelName(union.name());
    List<String> derives =
        new ArrayList<>(union.isObject() ? List.of("Debug") : List.of("Debug", "Clone"));
    if (!union.isObject()) {
      derives.add("PartialEq");
      if (ModelTraits.isEq(table, union)) {
        derives.add("Eq");
      }
      if (ModelTraits.isHash(table, union)) {
        derives.add("Hash");
      }
    }
    List<String> variants = table.variantsOf(union);
    w.line("#[derive(" + String.join(", ", derives) + ")]");
    w.line("#[allow(non_camel_case_types)]");
    w.openBlock("pub enum " + name);
    for (String variant : variants) {
      String rust = Naming.rustModelName(variant);
      w.line(rust + "(" + rust + "),");
    }
    w.closeBlock();
    for (String variant : variants) {
      String rust = Naming.rustModelName(variant);
      w.openBlock("impl From<" + rust + "> for " + name);
      w.line("fn from(value: " + rust + ") -> Self { " + name + "::" + rust + "(value) }");
      w.closeBlock();
    }
    for (ModelFile other : table.models()) {
      ModelDef smaller = other.model();
      if (!smaller.isUnion() || !table.convertsToUnion(smaller.name(), union.name())) {
        continue;
      }
      String from = Naming.rustModelName(smaller.name());
      w.openBlock("impl From<" + from + "> for " + name);
      w.openBlock("fn from(value: " + from + ") -> Self");
      w.openBlock("match value");
      for (String variant : table.variantsOf(smaller)) {
        String rust = Naming.rustModelName(variant);
        w.line(from + "::" + rust + "(v) => " + name + "::" + rust + "(v),");
      }
      w.closeBlock();
      w.closeBlock();
      w.closeBlock();
    }
    w.blank();
  }

  private static void emitEntityIdentity(RustWriter w, ModelDef model) {
    List<ModelDef.FieldDecl> ids = model.idFields();
    String equal =
        ids.stream()
            .map(id -> "self." + id.name() + " == other." + id.name())
            .collect(Collectors.joining(" && "));
    String name = Naming.rustModelName(model.name());
    w.openBlock("impl PartialEq for " + name);
    w.openBlock("fn eq(&self, other: &Self) -> bool");
    w.line(equal);
    w.closeBlock();
    w.closeBlock();
    w.line("impl Eq for " + name + " {}");
    w.openBlock("impl std::hash::Hash for " + name);
    w.openBlock("fn hash<H: std::hash::Hasher>(&self, state: &mut H)");
    for (ModelDef.FieldDecl id : ids) {
      w.line("self." + id.name() + ".hash(state);");
    }
    w.closeBlock();
    w.closeBlock();
  }

  /** Rust for a constant default of a (non-errable) field type. */
  static String emitConstant(Expr expr, TypeRef type) {
    if (expr instanceof Expr.StringLiteral literal) {
      return literal.javaText() + ".to_string()";
    }
    if (expr instanceof Expr.IntLiteral literal) {
      return isFloat(type.name())
          ? "(" + literal.text() + " as " + TypeMapper.toRustValueType(type) + ")"
          : literal.text();
    }
    if (expr instanceof Expr.BoolLiteral literal) {
      return Boolean.toString(literal.value());
    }
    if (expr instanceof Expr.Array array) {
      TypeRef element = type.typeArgs().isEmpty() ? type : type.typeArgs().get(0);
      return "vec!["
          + array.elements().stream()
              .map(item -> emitConstant(item, element))
              .collect(Collectors.joining(", "))
          + "]";
    }
    if (expr instanceof Expr.BinaryOp binary) {
      String left = emitConstant(binary.left(), type);
      String right = emitConstant(binary.right(), type);
      if (binary.operator().equals("+") && type.name().equals("string")) {
        return "(" + left + " + &" + right + ")";
      }
      return "(" + left + " " + binary.operator() + " " + right + ")";
    }
    throw new IllegalStateException("Unhandled constant: " + expr.getClass());
  }

  private static boolean isFloat(String name) {
    return name.equals("float")
        || name.equals("float32")
        || name.equals("float64")
        || name.equals("double");
  }
}
