package com.flipkart.krystal.keka.rust.ast;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Grammar rule {@code model_def}. A value model is compared field by field; an object model by
 * identity. An error model ({@code error}, declared with {@code err} in place of {@code model}) is
 * always a value model; a model declared inside an error union is an error model too.
 *
 * <p>A model written with a braced body is a tagged union: {@code variants} is non-null (and {@code
 * fields} empty). A model declared inside a union (an <i>inline variant</i>) is registered as a
 * model of its own, named {@code Union.Variant}.
 */
public record ModelDef(
    String name,
    List<VajramAnnotation> annotations,
    List<FieldDecl> fields,
    @Nullable List<Variant> variants,
    SourceLocation location,
    boolean error) {

  public ModelDef(
      String name,
      List<VajramAnnotation> annotations,
      List<FieldDecl> fields,
      SourceLocation location) {
    this(name, annotations, fields, null, location, false);
  }

  public ModelDef(
      String name,
      List<VajramAnnotation> annotations,
      List<FieldDecl> fields,
      @Nullable List<Variant> variants,
      SourceLocation location) {
    this(name, annotations, fields, variants, location, false);
  }

  /** Whether this model is an error model: declared with {@code err}. Always a value model. */
  public boolean isError() {
    return error;
  }

  /**
   * One entry of a union's body. {@code fields} is null for a bare name (an existing model), and
   * the declared fields (possibly none, for {@code Name()}) for a model declared inside the union.
   */
  public record Variant(String name, @Nullable List<FieldDecl> fields, SourceLocation location) {

    public boolean isInline() {
      return fields != null;
    }
  }

  /** Marks a model whose body lists variants: a tagged union. */
  public static final String UNION = "union";

  /** Whether the model is a tagged union: written with a braced body of variants. */
  public boolean isUnion() {
    return variants != null;
  }

  /** Whether the model carries the {@code `union} annotation. */
  public boolean hasUnionAnnotation() {
    return VajramAnnotation.has(annotations, UNION);
  }

  /** The name an inline variant's model is registered under: {@code Union.Variant}. */
  public static String inlineVariantName(String union, String variant) {
    return union + "." + variant;
  }

  /** The name a variant has inside an {@code is} arm: an inline variant's own name. */
  public static String shortName(String modelName) {
    int dot = modelName.lastIndexOf('.');
    return dot < 0 ? modelName : modelName.substring(dot + 1);
  }

  /**
   * One field. {@code type} may be errable ({@code T?}: a value, an error or nil); {@code
   * defaultValue} is a constant expression, or null when the field has no default.
   */
  public record FieldDecl(
      List<VajramAnnotation> annotations,
      TypeRef type,
      String name,
      @Nullable Expr defaultValue,
      SourceLocation location) {}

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
}
