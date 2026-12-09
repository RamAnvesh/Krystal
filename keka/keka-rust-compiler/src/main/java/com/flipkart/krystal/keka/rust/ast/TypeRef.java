package com.flipkart.krystal.keka.rust.ast;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Grammar rule {@code type} (plus {@code non_param_type} and {@code errableType}): a possibly
 * generic, possibly errable/soon type reference, e.g. {@code Set<string>}, {@code ProductDetails?},
 * {@code Map<#batch, ProductDetails>~}, {@code string~~}. {@code mutable} is the leading {@code *}
 * ({@code *List<string>}): on an input it is a mutable borrow, on a facet or local a mutable value.
 * {@code domain} is the error domain written after {@code ?}, {@code ~} or {@code ~~} ({@code
 * User?<NotFound>}), or null when none is written.
 */
public record TypeRef(
    String name,
    List<TypeRef> typeArgs,
    boolean grouperType,
    boolean errable,
    boolean soon,
    boolean later,
    boolean mutable,
    @Nullable ErrDomain domain) {

  public TypeRef(
      String name,
      List<TypeRef> typeArgs,
      boolean grouperType,
      boolean errable,
      boolean soon,
      boolean later,
      boolean mutable) {
    this(name, typeArgs, grouperType, errable, soon, later, mutable, null);
  }

  public TypeRef(
      String name,
      List<TypeRef> typeArgs,
      boolean grouperType,
      boolean errable,
      boolean soon,
      boolean later) {
    this(name, typeArgs, grouperType, errable, soon, later, false);
  }

  public static TypeRef simple(String name) {
    return new TypeRef(name, List.of(), false, false, false, false);
  }
}
