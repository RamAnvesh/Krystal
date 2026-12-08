package com.flipkart.krystal.keka.rust.ast;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Grammar rule {@code model_def}. A model with {@code `idField} fields is an <i>entity</i>: its
 * equality and hash use only those fields. A model without any is a <i>value</i>, compared field by
 * field.
 */
public record ModelDef(
    String name,
    List<VajramAnnotation> annotations,
    List<FieldDecl> fields,
    SourceLocation location) {

  /** The built-in annotation that marks a field as part of an entity's identity. */
  public static final String ID_FIELD = "idField";

  /**
   * One field. {@code type} may be errable ({@code T?}: a value, an error or nil); {@code
   * defaultValue} is a constant expression, or null when the field has no default.
   */
  public record FieldDecl(
      List<VajramAnnotation> annotations,
      TypeRef type,
      String name,
      @Nullable Expr defaultValue,
      SourceLocation location) {

    public boolean isIdField() {
      return VajramAnnotation.has(annotations, ID_FIELD);
    }
  }

  /** Declares a value model: no identity, compared by contents, freely copied and shared. */
  public static final String VAL = "val";

  /** Declares an object model: it has identity, and represents a resource. */
  public static final String OBJ = "obj";

  /** Declares an object model whose values must be consumed exactly once (linear). */
  public static final String MUST_CONSUME = "MustConsume";

  /**
   * On an input or local of a must-consume type: the declaration takes ownership of the value
   * instead of borrowing it.
   */
  public static final String OWN = "own";

  public boolean isObject() {
    return VajramAnnotation.has(annotations, OBJ);
  }

  public boolean isMustConsume() {
    return VajramAnnotation.has(annotations, MUST_CONSUME);
  }

  public List<FieldDecl> idFields() {
    return fields.stream().filter(FieldDecl::isIdField).toList();
  }

  public boolean isEntity() {
    return fields.stream().anyMatch(FieldDecl::isIdField);
  }
}
