package com.flipkart.krystal.keka.rust.ast;

import java.util.List;

/**
 * Grammar rule {@code type} (plus {@code non_param_type} and {@code errableType}): a possibly
 * generic, possibly errable/soon type reference, e.g. {@code Set<string>}, {@code ProductDetails?},
 * {@code Map<#batch, ProductDetails>~}, {@code string~~}. {@code mutable} is the leading {@code *}
 * ({@code *List<string>}): on an input it is a mutable borrow, on a facet or local a mutable value.
 */
public record TypeRef(
    String name,
    List<TypeRef> typeArgs,
    boolean grouperType,
    boolean errable,
    boolean soon,
    boolean later,
    boolean mutable) {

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
