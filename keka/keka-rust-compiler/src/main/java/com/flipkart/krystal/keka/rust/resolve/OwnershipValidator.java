package com.flipkart.krystal.keka.rust.resolve;

import com.flipkart.krystal.keka.rust.ast.ComputedFacet;
import com.flipkart.krystal.keka.rust.ast.DepInputResolver;
import com.flipkart.krystal.keka.rust.ast.Dependency;
import com.flipkart.krystal.keka.rust.ast.DependencyInvocation;
import com.flipkart.krystal.keka.rust.ast.Expr;
import com.flipkart.krystal.keka.rust.ast.Field;
import com.flipkart.krystal.keka.rust.ast.InputDecl;
import com.flipkart.krystal.keka.rust.ast.ModelDef;
import com.flipkart.krystal.keka.rust.ast.OutputBlock;
import com.flipkart.krystal.keka.rust.ast.SourceLocation;
import com.flipkart.krystal.keka.rust.ast.Statement;
import com.flipkart.krystal.keka.rust.ast.TypeRef;
import com.flipkart.krystal.keka.rust.ast.VajramAnnotation;
import com.flipkart.krystal.keka.rust.ast.VajramDef;
import com.flipkart.krystal.keka.rust.ast.VajramFile;
import com.flipkart.krystal.keka.rust.diag.Diagnostics;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Checks borrows and ownership within each vajram (see "Memory model" and "Must-consume types" in
 * the language spec):
 *
 * <ul>
 *   <li>A mutable borrow is marked at the call site ({@code x = *name}), only for an input declared
 *       {@code *T}, and only of a value declared {@code *T}.
 *   <li>A call that receives a mutable borrow of a value cannot run concurrently, in the facet
 *       graph, with anything else that uses that value.
 *   <li>{@code `own} is written only on must-consume types.
 *   <li>Every must-consume value the vajram owns is consumed - moved into an {@code `own} input,
 *       into a model, or returned - exactly once, after every other use of it.
 * </ul>
 */
final class OwnershipValidator {

  /** The name used for the output block when it acts as a user of a value. */
  private static final String OUTPUT = "<output>";

  private final VajramDef vajram;
  private final SymbolTable table;
  private final Diagnostics diagnostics;

  /** Every input and facet of the vajram, by name, with its declared type. */
  private final Map<String, TypeRef> declaredTypes = new LinkedHashMap<>();

  private final Map<String, ComputedFacet> facets = new LinkedHashMap<>();

  /** The names (inputs and facets) each facet - and {@link #OUTPUT} - reads. */
  private final Map<String, Set<String>> uses = new HashMap<>();

  /** Must-consume values this vajram owns, and those it only borrows. */
  private final Set<String> owners = new LinkedHashSet<>();

  private final Set<String> borrowed = new LinkedHashSet<>();

  /**
   * Inputs that take a must-consume value over ({@code `own}). Until models can declare consuming
   * operations ({@code `own this}), a vajram that takes a value with {@code `own} is itself the
   * operation that consumes it: it may pass the value on, but need not.
   */
  private final Set<String> ownInputs = new LinkedHashSet<>();

  /** Who consumes each must-consume value, in source order. */
  private final Map<String, List<Move>> moves = new LinkedHashMap<>();

  private record Move(String user, SourceLocation location) {}

  private OwnershipValidator(VajramDef vajram, SymbolTable table, Diagnostics diagnostics) {
    this.vajram = vajram;
    this.table = table;
    this.diagnostics = diagnostics;
  }

  static void validate(List<VajramFile> files, SymbolTable table, Diagnostics diagnostics) {
    for (VajramFile file : files) {
      new OwnershipValidator(file.vajram(), table, diagnostics).validate();
    }
  }

  private void validate() {
    collectDeclarations();
    for (ComputedFacet facet : vajram.computedFacets()) {
      if (facet instanceof Dependency dependency) {
        checkInvocation(dependency.name(), dependency.invocation(), isFanout(dependency));
        collectModelMoves(dependency.name(), dependency.location());
      } else if (facet instanceof Field field) {
        collectFieldOwnership(field);
        collectModelMoves(field.name(), field.location());
      }
    }
    collectOutputMoves();
    checkMustConsume();
  }

  private void collectDeclarations() {
    for (InputDecl input : vajram.inputs()) {
      declaredTypes.put(input.name(), input.type());
      boolean own = VajramAnnotation.has(input.annotations(), ModelDef.OWN);
      checkOwnPlacement(own, input.type(), "input '" + input.name() + "'", vajram.location());
      if (isMustConsume(input.type())) {
        (own ? owners : borrowed).add(input.name());
        if (own) {
          ownInputs.add(input.name());
        }
      }
    }
    for (ComputedFacet facet : vajram.computedFacets()) {
      Set<String> read = new LinkedHashSet<>();
      if (facet instanceof Field field) {
        facets.put(field.name(), field);
        declaredTypes.put(field.name(), field.type());
        ExprWalker.walk(field.value(), expr -> collectName(expr, read));
        uses.put(field.name(), read);
      } else if (facet instanceof Dependency dependency) {
        facets.put(dependency.name(), dependency);
        declaredTypes.put(dependency.name(), dependency.type());
        ExprWalker.walk(dependency.invocation(), expr -> collectName(expr, read));
        uses.put(dependency.name(), read);
        if (isMustConsume(dependency.type())) {
          if (isFanout(dependency)) {
            diagnostics.error(
                dependency.location(),
                "Fanout dependency '"
                    + dependency.name()
                    + "' would hold many must-consume values: containers of must-consume values"
                    + " are not supported yet");
          } else {
            // A vajram's output always transfers ownership to its caller.
            owners.add(dependency.name());
          }
        }
      }
    }
    Set<String> outputRead = new LinkedHashSet<>();
    if (vajram.outputBlock() instanceof OutputBlock.Logic logic) {
      ExprWalker.walk(logic.body(), expr -> collectName(expr, outputRead));
    } else if (vajram.outputBlock() instanceof OutputBlock.Delegate delegate) {
      ExprWalker.walk(delegate.invocation(), expr -> collectName(expr, outputRead));
    }
    uses.put(OUTPUT, outputRead);
  }

  private void collectName(Expr expr, Set<String> into) {
    if (expr instanceof Expr.VarUse use) {
      into.add(use.name());
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Borrows at call sites

  private void checkInvocation(String user, DependencyInvocation invocation, boolean fanout) {
    VajramFile callee = table.lookup(invocation.vajramName());
    if (callee == null) {
      return; // system vajrams take plain (immutable) inputs
    }
    Map<String, InputDecl> calleeInputs = new HashMap<>();
    callee.vajram().inputs().forEach(input -> calleeInputs.put(input.name(), input));
    for (DepInputResolver resolver : invocation.resolvers()) {
      List<String> targets = resolver.targetInputs();
      for (int index = 0; index < targets.size(); index++) {
        InputDecl input = calleeInputs.get(targets.get(index));
        if (input == null) {
          continue;
        }
        boolean own = VajramAnnotation.has(input.annotations(), ModelDef.OWN);
        boolean mutableBorrow = input.type().mutable() && !own;
        if (resolver instanceof DepInputResolver.Func) {
          if (mutableBorrow) {
            diagnostics.error(
                invocation.location(),
                "Input '"
                    + input.name()
                    + "' of '"
                    + invocation.vajramName()
                    + "' is a mutable borrow: resolve it with '*name' naming a mutable value");
          }
          continue;
        }
        DepInputResolver.Stat stat = (DepInputResolver.Stat) resolver;
        if (stat.values().size() != targets.size()) {
          continue;
        }
        Expr value = stat.values().get(index);
        boolean marked = stat.isMutableBorrow(index);
        if (mutableBorrow && !marked) {
          diagnostics.error(
              invocation.location(),
              "Input '"
                  + input.name()
                  + "' of '"
                  + invocation.vajramName()
                  + "' is a mutable borrow: write '*"
                  + describe(value)
                  + "' at the call site so the possible change is visible");
        } else if (marked && !mutableBorrow) {
          diagnostics.error(
              invocation.location(),
              "'*' lends a mutable borrow, but input '"
                  + input.name()
                  + "' of '"
                  + invocation.vajramName()
                  + "' is not declared '*"
                  + input.type().name()
                  + "'");
        } else if (marked) {
          checkMutableLend(user, value, fanout || stat.fanout(), invocation.location());
        }
        if (own && isMustConsume(input.type()) && value instanceof Expr.VarUse use) {
          recordMove(use.name(), user, invocation.location());
        }
      }
    }
  }

  private void checkMutableLend(String user, Expr value, boolean fanout, SourceLocation location) {
    if (fanout) {
      diagnostics.error(
          location,
          "A mutable borrow cannot be lent to a fanout: the fanned calls run concurrently");
      return;
    }
    if (!(value instanceof Expr.VarUse use)) {
      diagnostics.error(location, "Only a named value can be lent as a mutable borrow ('*name')");
      return;
    }
    TypeRef type = declaredTypes.get(use.name());
    if (type == null || !type.mutable()) {
      diagnostics.error(
          location,
          "'"
              + use.name()
              + "' is not mutable, so it cannot be lent as a mutable borrow - declare it '"
              + use.name()
              + ": *"
              + (type == null ? "T" : type.name())
              + "'");
      return;
    }
    // Nothing else may use the value while the borrow is live: every other user must be ordered
    // before or after this call in the facet graph.
    if (OUTPUT.equals(user)) {
      return;
    }
    for (Map.Entry<String, Set<String>> other : uses.entrySet()) {
      String otherUser = other.getKey();
      if (otherUser.equals(user)
          || otherUser.equals(OUTPUT)
          || otherUser.equals(use.name())
          || !other.getValue().contains(use.name())) {
        continue;
      }
      if (!reaches(user, otherUser) && !reaches(otherUser, user)) {
        diagnostics.error(
            location,
            "'"
                + user
                + "' lends '"
                + use.name()
                + "' as a mutable borrow while '"
                + otherUser
                + "' also uses it, and the two can run concurrently - order them with a"
                + " dependency between them");
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Must-consume values

  private void checkOwnPlacement(boolean own, TypeRef type, String what, SourceLocation location) {
    if (own && !isMustConsume(type)) {
      diagnostics.error(
          location,
          "`own on "
              + what
              + " has no effect: '"
              + type.name()
              + "' is not must-consume, and only must-consume values have owners");
    }
  }

  private void collectFieldOwnership(Field field) {
    boolean own = VajramAnnotation.has(field.annotations(), ModelDef.OWN);
    checkOwnPlacement(own, field.type(), "facet '" + field.name() + "'", field.location());
    if (!isMustConsume(field.type())) {
      return;
    }
    Expr value = field.value();
    if (value instanceof Expr.VarUse source) {
      if (own) {
        recordMove(source.name(), field.name(), field.location());
        owners.add(field.name());
      } else {
        borrowed.add(field.name()); // an alias: the source stays the owner
      }
    } else if (value instanceof Expr.NewModel
        || (value instanceof Expr.Call call && call.isNew())) {
      owners.add(field.name());
    } else {
      diagnostics.error(
          field.location(),
          "Must-consume facet '"
              + field.name()
              + "' must be created with 'new', returned by a vajram, or bound from another"
              + " variable");
    }
  }

  /** Putting a must-consume value into a model's field moves it into the model. */
  private void collectModelMoves(String user, SourceLocation location) {
    ComputedFacet facet = facets.get(user);
    if (facet instanceof Field field) {
      ExprWalker.walk(field.value(), expr -> recordModelMove(expr, user, location));
    } else if (facet instanceof Dependency dependency) {
      ExprWalker.walk(dependency.invocation(), expr -> recordModelMove(expr, user, location));
    }
  }

  private void recordModelMove(Expr expr, String user, SourceLocation location) {
    if (!(expr instanceof Expr.NewModel newModel)) {
      return;
    }
    ModelDef model = table.model(newModel.name());
    if (model == null) {
      return;
    }
    for (Expr.NewModel.Argument argument : newModel.arguments()) {
      for (ModelDef.FieldDecl field : model.fields()) {
        if (field.name().equals(argument.name())
            && isMustConsume(field.type())
            && argument.value() instanceof Expr.VarUse use) {
          recordMove(use.name(), user, location);
        }
      }
    }
  }

  /**
   * The output block consumes what it returns, what it puts into a model, and what an {@code `own}
   * local takes over (which the block must then consume in turn).
   */
  private void collectOutputMoves() {
    if (vajram.outputBlock() instanceof OutputBlock.Delegate delegate) {
      checkInvocation(OUTPUT, delegate.invocation(), delegate.invocation().fanout());
      ExprWalker.walk(
          delegate.invocation(),
          expr -> recordModelMove(expr, OUTPUT, delegate.invocation().location()));
      return;
    }
    OutputBlock.Logic logic = (OutputBlock.Logic) vajram.outputBlock();
    SourceLocation location = vajram.location();
    Map<String, Integer> localMoves = new LinkedHashMap<>();
    for (Statement statement : logic.body().statements()) {
      if (statement instanceof Statement.Assign assign) {
        InputDecl local = assign.decl();
        boolean own = VajramAnnotation.has(local.annotations(), ModelDef.OWN);
        checkOwnPlacement(own, local.type(), "local '" + local.name() + "'", location);
        if (own && isMustConsume(local.type()) && assign.value() instanceof Expr.VarUse source) {
          recordMove(source.name(), OUTPUT, location);
          localMoves.put(local.name(), 0);
        }
      }
    }
    ExprWalker.walk(
        logic.body(),
        expr -> {
          if (expr instanceof Expr.NewModel) {
            ModelDef model = table.model(((Expr.NewModel) expr).name());
            if (model == null) {
              return;
            }
            for (Expr.NewModel.Argument argument : ((Expr.NewModel) expr).arguments()) {
              for (ModelDef.FieldDecl field : model.fields()) {
                if (field.name().equals(argument.name())
                    && isMustConsume(field.type())
                    && argument.value() instanceof Expr.VarUse use) {
                  consumeInOutput(use.name(), localMoves, location);
                }
              }
            }
          }
        });
    if (logic.body().yield() != null && isMustConsume(vajram.outputType())) {
      for (Expr value : logic.body().yield().values()) {
        if (value instanceof Expr.VarUse use) {
          consumeInOutput(use.name(), localMoves, location);
        }
      }
    }
    localMoves.forEach(
        (local, count) -> {
          if (count == 0) {
            diagnostics.error(
                location,
                "Must-consume local '"
                    + local
                    + "' in '"
                    + vajram.name()
                    + "' is never consumed: return it or put it into a model");
          } else if (count > 1) {
            diagnostics.error(
                location, "Must-consume local '" + local + "' is consumed more than once");
          }
        });
  }

  private void consumeInOutput(String name, Map<String, Integer> localMoves, SourceLocation at) {
    if (localMoves.containsKey(name)) {
      localMoves.merge(name, 1, Integer::sum);
    } else {
      recordMove(name, OUTPUT, at);
    }
  }

  private void recordMove(String name, String user, SourceLocation location) {
    moves.computeIfAbsent(name, key -> new ArrayList<>()).add(new Move(user, location));
  }

  private void checkMustConsume() {
    for (String name : borrowed) {
      for (Move move : moves.getOrDefault(name, List.of())) {
        diagnostics.error(
            move.location(),
            "'"
                + name
                + "' is borrowed, so it cannot be consumed"
                + (declaredTypes.containsKey(name) && isInput(name)
                    ? " - declare the input `own to take it over"
                    : " - bind it with `own to take it over"));
      }
    }
    for (String name : owners) {
      List<Move> consumedBy = moves.getOrDefault(name, List.of());
      String type = declaredTypes.containsKey(name) ? declaredTypes.get(name).name() : "";
      if (consumedBy.isEmpty()) {
        if (ownInputs.contains(name)) {
          continue;
        }
        diagnostics.error(
            locationOf(name),
            "Must-consume value '"
                + name
                + "' ("
                + type
                + ") is never consumed in '"
                + vajram.name()
                + "': pass it to a vajram that takes it with `own, put it into a model, or return"
                + " it");
        continue;
      }
      if (consumedBy.size() > 1) {
        diagnostics.error(
            consumedBy.get(1).location(),
            "Must-consume value '"
                + name
                + "' is consumed more than once (by '"
                + describeUser(consumedBy.get(0).user())
                + "' and '"
                + describeUser(consumedBy.get(1).user())
                + "')");
        continue;
      }
      checkConsumedLast(name, consumedBy.get(0));
    }
  }

  /** Every other use of {@code name} must complete before the facet that consumes it runs. */
  private void checkConsumedLast(String name, Move move) {
    String consumer = move.user();
    if (OUTPUT.equals(consumer)) {
      return; // the output block runs after every facet
    }
    if (facets.get(consumer) instanceof Dependency dependency
        && !dependency.invocation().extraAnnotatedBlocks().isEmpty()) {
      diagnostics.error(
          move.location(),
          "'"
              + consumer
              + "' consumes must-consume value '"
              + name
              + "' but may be skipped, so the value might not be consumed");
    }
    for (Map.Entry<String, Set<String>> other : uses.entrySet()) {
      String otherUser = other.getKey();
      if (otherUser.equals(consumer) || !other.getValue().contains(name)) {
        continue;
      }
      if (OUTPUT.equals(otherUser) || !reaches(consumer, otherUser)) {
        diagnostics.error(
            move.location(),
            "'"
                + describeUser(otherUser)
                + "' uses '"
                + name
                + "', which '"
                + consumer
                + "' consumes: every use must complete before the value is consumed"
                + (OUTPUT.equals(otherUser) ? "" : " - make '" + consumer + "' depend on it"));
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Helpers

  /** Whether facet {@code from} depends on facet {@code to}, directly or transitively. */
  private boolean reaches(String from, String to) {
    Deque<String> pending = new ArrayDeque<>(List.of(from));
    Set<String> seen = new LinkedHashSet<>();
    while (!pending.isEmpty()) {
      String current = pending.pop();
      for (String next : uses.getOrDefault(current, Set.of())) {
        if (!facets.containsKey(next) || !seen.add(next)) {
          continue;
        }
        if (next.equals(to)) {
          return true;
        }
        pending.push(next);
      }
    }
    return false;
  }

  private boolean isMustConsume(TypeRef type) {
    ModelDef model = table.model(type.name());
    return model != null && model.isMustConsume();
  }

  private static boolean isFanout(Dependency dependency) {
    return dependency.fanout() || dependency.invocation().fanout();
  }

  private boolean isInput(String name) {
    return vajram.inputs().stream().anyMatch(input -> input.name().equals(name));
  }

  private SourceLocation locationOf(String name) {
    ComputedFacet facet = facets.get(name);
    if (facet instanceof Field field) {
      return field.location();
    }
    if (facet instanceof Dependency dependency) {
      return dependency.location();
    }
    return vajram.location();
  }

  private static String describeUser(String user) {
    return OUTPUT.equals(user) ? "the output block" : user;
  }

  private static String describe(@Nullable Expr value) {
    return value instanceof Expr.VarUse use ? use.name() : "name";
  }
}
