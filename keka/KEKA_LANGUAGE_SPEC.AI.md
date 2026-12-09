# Keka Specification

## Keka File

* A Keka file has the extension ".keka"
* The file starts with an optional [edition](#edition) number(
  `edition ...`)
  which pins down the default semantics of the code written in the file.
* This is followed by optionally declaring the namespace that the file belongs to.
* This is followed by optional [import](#import) declarations
  where other vajrams, operators, and entities etc. are imported to be used in the files.
* This is followed by one or more [vajram definitions](#vajram)

## Language Constructs

### Edition

TODO

### Import

### Vajram

A vajram is the basic unit of work in keka. The closest analog t a traditional programming construct is a function. But
to be more precise, a vajram provides a function-like interface to its callers - it accepts inputs and produces an
output. But underneath, it is a collection of functions that may execute independently to orchestrate the computation of
the final response. A vajram definition has the following parts

* The
  `vajram` keyword.
* The name of the vajram. This is used (along with the namespace) to refer to this vajram elsewhere.
  The name of the vajram can be preceded by zero or more [annotations](#annotations)
* [Vajram inputs](#vajram-inputs): One or more inputs that the vajram accepts. These have an
  optional
  `in` keyword followed by braces in which a comma seperated list of inputs are defined.
  Each input has a data type and name. Each input declaration can be preceded by zero or
  more [annotations](#annotations).
* [Vajram output](#vajram-output): every vajram defines the type of its output using the
  `out`
  keyword followed by
  the type of the output. Vajrams which don't return anything use the
  `void` keyword as the type.
  The type can be [annotated](#annotations).
* [Vajram injections](#vajram-injections): A vajram may declare injections - values that it wants
  the runtime to provide every time the vajram is executed.
* [Vajram Permissions](#vajram-permissions): A vajram may declare permissions using the
  `permit`
  keyword followed by different types of permissions. There are two main types of permissions -
  `callers` and
  `impls`.
  `callers` is followed by a level (`private`, `package`, `module` or `public`) or by a list of the vajrams which
  are allowed to call it. See [Vajram permissions](#vajram-permissions).
  `impls` permission is only applicable
  to [vajram traits](#vajram-trait) - it either declares
  `public` - anyone can implement it, or a
  list of vajrams which are allowed to implement it.
* Vajram control block: The vajram control block is enclosed in curly braces
  `{}`. A vajram control
  block contains a list of zero or more dependency facets followed by a single output block.
* Vajram dependency: A vajram dependency declares that a vajram depends on another vajram's output and assigns that
  output to a
  `dependency facet` - a variable which can be used elsewhere in the vajram.
* Output block: The output block in enclosed in a set of
  `{}` prefixed with the keyword
  `out` and can have arbitrary logic which computes the output of the vajram.

### Annotations

Annotations in vajrams are written using the
`` ` `` character followed by the name of the
annotation provided they have been imported in the file.

### Annotation definitions

A custom annotation is declared with `` `type ``, at the top level of a file beside vajrams:

```keka
`target(kinds = [VAJRAM])
`type table(name: string, indexed: bool = false, sizes: [int32] = [1],)

`type marker
```

* Parameters are written `name: Type` (with an optional constant default `= value`), separated by commas; a trailing
  comma is allowed. With no parameters the parentheses are optional (a marker annotation).
* A parameter type is a primitive, `string`, or a list of those (`[T]`).
* Annotation arguments and defaults must be compile-time constants: literals, arrays, `+` and `mul` over constants
  (`mul` binds tighter), and named constants. Calls, variables and `new` are syntax errors.
* `` `target(kinds = [...]) `` says where the annotation may be written: `VAJRAM`, `INPUT`, `OUTPUT`, `FACET`,
  `DEPENDENCY`, `INJECTION`, `CALLERS`, `PACKAGE`, `MODEL`, `FIELD`. Without it the annotation is allowed nowhere.
* A use is checked against its definition at every site: unknown or repeated parameters, a missing required parameter, a
  value of the wrong type, and a wrong target are compile errors. Annotations with no definition (such as
  `` `batched ``) are not checked.
* `` `union `` (target `MODEL`) is built in and cannot be redefined.

### Declarations

Every declaration is written name first, `name: Type`: vajram inputs, injections, facets, locals, model fields and
annotation parameters.

```keka
vajram greetFriends(userId: `batched string, limit: int32) out string~ inject (console: ConsoleWriter) {
  friendIds: string... = ...getFriendIds(userId = userId);
  greeting: `local string = makeGreeting(userId = userId);
  out { ... }
}

model Account(id: string; owner: string; tier: int32 = 1)
```

* **Annotations go after the colon**, before the type: `` userId: `batched string ``, `` tx: `own Transaction ``,
  `` greeting: `local string ``. So every declaration starts with its name, and names line up at the left.
* A fanout facet's `...` follows its type: `paths: string... = [a, b]`.
* A vajram's output type follows `out`, as before: `out string`, `out int64~`.
* Every declaration states its type. Leaving it out where it can be inferred is a
  [candidate feature](#optional-types).

### Type system

This section is the authoritative definition of the kinds of models and of how generic code handles them.

#### Kinds of models

Every model has a **kind**, which says how its values may be used:

|                                              | Value model (`` `val ``)                   | Object model (`` `obj ``)            | Must-consume model                     |
|----------------------------------------------|--------------------------------------------|--------------------------------------|----------------------------------------|
| Identity                                     | None                                       | Yes                                  | Yes                                    |
| [`same`](#equality-same-and-eq)              | By contents                                | The same object only                 | The same object only                   |
| `copy`                                       | Allowed                                    | Not allowed                          | Not allowed                            |
| Deduped or cached                            | Yes                                        | Never                                | Never                                  |
| Crosses a process boundary, persists across `~~` | Yes                                    | No                                   | No                                     |
| [`start`](#start)                            | Optional, must be pure                     | Optional, may have effects           | Optional, may have effects             |
| [`end`](#end-of-life)                        | Not allowed                                | Optional                             | Optional; runs only on failure paths   |
| Consuming operations                         | None                                       | None                                 | Yes, and every value must be consumed  |

* **Every model declares its kind** with an annotation: `` `val `` for a value model, `` `obj `` for an object model.
  There is no default: a model that declares neither is a compile error. An object model may also declare itself
  [must-consume](#must-consume-types) with the `` `MustConsume `` annotation.
* Kinds are declared on the model, not expressed as interfaces: they say how a model's values may be used, not what
  operations they offer.
* **Value models** are for data. **Object models** represent resources, such as files, sockets, connections, or
  database snapshots. **Must-consume models** represent resources whose use must end with an explicit decision, such
  as transactions.
* "Never deduped or cached" means that a vajram whose output contains an object is never deduped or cached:
  each call must produce a new value.
* **A value model cannot hold an object**, in a field or inside a collection: values can be copied and sent across
  processes, and objects cannot. An object model can hold other objects. A model that holds a must-consume value must
  itself be must-consume.
* **Identity and mutability are independent.** An object may be held as `T` or as `*T`, like any other value.
  An operation that changes its observable state needs a mutable borrow: reading from a socket advances it, so a read
  needs `s: *Socket`. An operation that does not (reading from a database snapshot) takes an immutable borrow, which
  concurrent calls can share.

#### Implementations

* A model is a specification. Its implementations are subtypes of it: the default implementation (`Type#default`),
  implementations generated by model protocols (`Type#Json`, `Type#Protobuf`), and named implementations such as
  `Type#InMemory` (the syntax for declaring a named implementation is undecided).
* **Every implementation has its model's kind.**
    * An implementation cannot opt out of being an object model. (Allowing it is a
      [candidate feature](#parent-models-with-either-semantics).)
    * An implementation may opt out of being must-consume. See [Must-consume types](#implementations-that-opt-out).
    * An implementation cannot opt in to a kind its model does not have.

#### Type parameters

* A type parameter of a generic model or vajram declares which kinds it accepts (syntax undecided). By default, it
  accepts only types that are not must-consume. It may declare that it accepts every kind.
* Generic code whose type parameter accepts every kind treats values of that type as must-consume: it cannot let them
  go, only move them (return them, pass them on, or store them).
* An operation of a generic model can be constrained on the model's type parameters (syntax undecided), so that it
  exists only for some instantiations. For example, `List.clear` exists only when the element type is not
  must-consume.
* **Variance.** An implementation is a subtype of its model, so:
    * an immutable borrow is covariant: a `List<Order#Json>` can be lent as a `List<Order>`;
    * a mutable borrow is invariant: a callee given `*List<Transaction>` could add a `Transaction#Postgres` to a list
      that holds only `Transaction#InMemory`;
    * moving a container into a declaration of another instantiation converts every element.
* **Unions.** A type parameter cannot be listed directly as a variant of a [tagged union](#tagged-unions). It may
  appear only in the fields of an inline variant: `` `union model Either<A, B> { Left(value: A); Right(value: B); } ``.
  So a generic union has the same variants for every instantiation. See
  [Decisions to reconsider](#type-parameters-as-union-variants).

#### Must-consume types

An object model may be declared **must-consume** with the `` `MustConsume `` annotation. Its values are linear: on
every path that completes normally, each value must be consumed exactly once, by one of the model's consuming
operations. A transaction is the typical example: its consuming operations are `commit` and `rollback`, so the compiler makes sure every transaction is either
committed or rolled back.

```keka
`obj `MustConsume
model Transaction(...)        // consuming operations: commit(`own this), rollback(`own this)
```

Only must-consume values have owners in the sense below. Every other value's memory is managed by
[scopes](#scopes), and nobody declares ownership of it.

##### Consuming operations

* A consuming operation is an operation of the model whose `this` is `` `own `` (for example
  `` vajram commit(`own this) ``). Only must-consume models have consuming operations.
* Until models can declare operations, a vajram that takes a must-consume value through an `` `own `` input is the
  operation that consumes it: it may pass the value on, but does not have to.
* A consuming operation ends the value, so the value's [`end`](#end-of-life) does not run afterwards. Using a value
  after it has been consumed is a compile error.
* A consuming operation that fails still consumes the value. The model decides what state the underlying resource is
  left in.
* Only the value's owner can consume it. A callee that borrows the value, even mutably, cannot.

##### Owners

Every must-consume value has exactly one owner at a time. Which declaration owns it follows from the declaration's
position; the only marker is `` `own `` (name undecided):

| Position                                                       | Owner or borrow?                                                     |
|----------------------------------------------------------------|----------------------------------------------------------------------|
| A local or facet bound to a new value (`new`, a call's output) | Owner                                                                |
| A local bound to another variable (`t2: Transaction = tx`)     | Borrow. `` t2: `own Transaction = tx `` moves ownership instead.     |
| An output                                                      | Always transfers ownership to the caller                            |
| A model field, or a container element                          | Always owner                                                         |
| An input                                                       | Borrow (`tx: *Transaction`). `` tx: `own Transaction `` takes it over. |

* Ownership moves by returning the value, by passing it to an `` `own `` input, by storing it in a field or container,
  or by binding it with `` `own ``. Using the previous owner afterwards is a compile error.
* **A must-consume value is stored only by its owner.** No field, container or facet can hold a reference to one that
  it does not own, and borrows of it last only for a call. So no reference to it can outlive its consumption.

```keka
vajram begin() out *Transaction~ { ... }                          // transfers ownership to the caller
vajram debit(tx: *Transaction, ...) out void~ { ... }              // borrows: works inside the transaction
vajram finish(tx: `own Transaction, ok: bool) out void~ { ... }     // takes it over: must commit or roll back

vajram transfer(...) out void~ {
  tx: *Transaction = db.begin();                                 // owner
  _: void = debit(tx = *tx, ...);
  out { tx.commit(); }                                          // without this, a compile error
}
```

##### Paths

* **Normal paths.** On every path that completes normally, each must-consume value that the block owns must have been
  consumed by one of its consuming operations, or moved, before the block exits. Otherwise it is a compile error.
* **Failure paths.** On a failure path, a value that has not been consumed is ended automatically: its `end` runs. For
  a transaction, that is a rollback. So for a must-consume model, `end` runs only on failure paths.

| Path                                                                 | Kind    |
|----------------------------------------------------------------------|---------|
| The block completes normally                                         | Normal  |
| An error is handled (`T?`) and the code continues                    | Normal  |
| `err new E(...);` (failing with an error)                            | Failure |
| A dependency declared as plain `T` fails, and the failure propagates | Failure |
| The block is cancelled (a losing hedged attempt, a passed deadline)  | Failure |

* **Branches.** Every branch must leave each must-consume value in the same state: consumed in all of them, or in
  none. A value consumed on only some branches is a compile error where the branches join.
* **Facets.** A must-consume facet is consumed by exactly one consumer, which must provably be its last use (see
  [Moves](#moves)).
* **Moving transfers the obligation.** A callee that receives the value through an `` `own `` input must consume it on
  its own normal paths. So must a caller that receives it as an output.

##### Containers

* A container that holds must-consume values is itself must-consume. It is consumed by *draining* it: a consuming
  iteration that hands each element over to be consumed (syntax undecided).
* Removing an element returns it, and the remover must consume it.
* Operations that would let elements go silently (`clear`, a `put` that overwrites, ignoring the value returned by a
  removal) do not exist for such a container (see [Type parameters](#type-parameters)).
* If a block fails while it owns the container, every remaining element's `end` runs.

##### Generic code

* A generic model or vajram can hold must-consume values only through a type parameter that accepts every kind (see
  [Type parameters](#type-parameters)). The compiler checks that the generic code never lets a value of that type go
  without consuming or moving it. For example, `Map.put` must then return the value it replaces. Without this,
  `orDefault(maybeTx, newTx)` could silently drop `newTx`.
* `` `own `` on an input whose type is a type parameter takes the value over when the type argument is must-consume,
  and has no effect otherwise. `` `own `` on an input of a concrete type that is not must-consume is a compile error.
* For example, a `List<T>` whose `T` accepts every kind declares `` add(`own T x) ``. A `List<Money>` and a
  `List<Socket>` are ordinary lists with every operation. A `List<Transaction>` accepts any `Transaction`, is itself
  must-consume, and has no `clear`.
* Generic code cannot call a consuming operation, because it does not know the type it holds. Elements are consumed by
  code that knows their type, typically while draining:

```keka
for tx in drain(shardTxs) { tx.commit(); }     // syntax undecided
```

##### Implementations that opt out

* Must-consume is declared on the model, and every implementation inherits it, so code written against the model is
  always checked.
* An implementation may opt out (syntax undecided), for example an in-memory fake used in tests. A value whose static
  type is that implementation (`Transaction#InMemory`) carries no obligation.
* Using such a value as the model type (passing it to an input of type `Transaction`, returning it as one, or storing
  it where one is expected) moves it, and the obligation starts there. Borrowing it as the model type moves nothing.
* A value of the model type cannot be used as the implementation type: that would drop the obligation.

### Memory model

Keka code runs in a non-GC mode and in a garbage-collected (GC) mode. They differ only in when data is freed:

| Mode   | When data is freed                                                                        | Favors       |
|--------|-------------------------------------------------------------------------------------------|--------------|
| Non-GC | Deterministically, at the earliest safe point (see [Freeing](#freeing)), as in Rust      | Determinism  |
| GC     | At any time at or after the point where non-GC mode would have freed it, as the GC decides | Throughput   |

So the safe point is the same in both modes: non-GC mode frees exactly there, and GC mode may defer, for example to
free in batches. Neither mode traces the heap to find live data. The same code must compile and behave the same in both modes, so the
compiler tracks ownership in both. Developers never declare lifetimes.

#### Owned values and storage

| Form    | Meaning                                                           |
|---------|-------------------------------------------------------------------|
| `t: T`  | An owned, immutable value.                                        |
| `t: *T` | An owned, mutable value. All its fields are mutable, recursively. |

Every value exists only after its model's [`start`](#start) has succeeded.

* `*` marks a whole value as mutable. It cannot be written on a model's field (a field is mutable exactly when the
  value holding it is) or on a type argument (`*List<Order>`, never `List<*Order>`).

* The compiler decides where a value is stored (stack or heap), and whether it is reached through a pointer. Programs
  cannot observe the difference. Controlling placement (for example with `` `local ``) is an advanced feature that
  needs extra ceremony.
* Every value is owned by exactly one [scope](#scopes).
* A value is never copied implicitly. A copy is made only by an explicit `copy`.

#### Scopes

* All data is owned by a **scope**. A scope is a vajram invocation together with all of its transitive dependencies.
  Every [block](#blocks) is an anonymous vajram, so every block is a scope too.
  Data belongs to the scope of the vajram that creates it, including long-lived structures such as collections and
  caches. Application-wide data is data owned by the root vajram's scope.
* When a vajram invocation completes, everything its scope owns is freed at once, except data that escapes it (see
  below). A failed invocation's scope is discarded whole.
* **Pointers point outward.** Data may point to data owned by its own scope or by an enclosing scope, never to data
  owned by an inner scope, because inner scopes end first. So model fields and collection elements may refer to data
  they do not own, provided it is owned by the same or an enclosing scope. The compiler checks this against the call
  tree. No lifetime annotations are needed.
* **Destination passing.** Data that escapes a vajram is allocated directly in the scope it escapes to. It is never
  copied there when the vajram completes. The compiler infers where each allocation goes. Each vajram receives hidden
  destinations: one for its output (the caller's scope), and one for each mutable borrow (the scope that owns the
  borrowed data). An allocation that can reach the output, or that is written into borrowed data, goes to that
  destination. Everything else goes to the vajram's own scope. When the compiler cannot tell where a value goes, it uses
  the outer destination.
* **Deduped calls.** When the runtime dedups a call for several callers, the output is allocated in the scope at which
  dedup is keyed (for example the request), not in the first caller's scope, so that it outlives every caller.
* **Containers.** A collection element, a model field, and a facet are *containers*: each can hold data. Whether a
  container owns the data it holds or refers to data owned elsewhere is decided by the compiler, not written by the
  developer.
* The compiler frees temporaries that do not outlive a loop iteration (for example by placing them on the stack or in
  scratch memory reset every iteration).

#### Freeing

* **A scope sets the latest point at which data is freed, not the point at which it must be.** The compiler may free
  data earlier, for example by placing it on the stack of a logic block or freeing it after its last use, whenever no
  remaining code can observe it.
* **Holders.** Data held by a container is kept alive by its *holders*. A holder is a stored reference to the data: a
  collection element, a model field, or a facet. A borrow passed to a call is not a holder. A reference that is still
  used after the container it came from is changed becomes a holder for as long as it is used.
* **Youngest common scope (YCS).** Data with more than one holder belongs to the youngest scope that encloses the scopes
  of all its holders. A new holder in an older scope moves the YCS outward. Everything the data refers to moves with
  it, so that the data never refers to anything owned by a younger scope.
* **When data is freed.** Data is freed once no holder can reach it from the scope that owns it. Data held only by other
  data that is itself unreachable is freed as well, including data that only refers to itself through a cycle. For
  example, if two nodes refer to each other and both are removed from every collection that holds them, both are
  freed.
* These rules define the **safe point** at which data may be freed: no later than the completion of the vajram call
  that made the data unreachable, and in any case before its YCS ends.
* **Non-GC mode** frees exactly at the safe point. Freeing is deterministic: it happens at points defined by the
  program, never at arbitrary times. **GC mode** frees at the safe point or at any time after it, as the garbage
  collector decides (see [Memory model](#memory-model)).
* Removing data from a container frees it only if no other holder can still reach it.

Freeing memory before a long-lived scope ends, for structures whose contents keep changing, is an open
question.[^freeing]

[^freeing]: An implementation can meet these rules by counting holders and running a cycle check when a count drops
above zero. Data whose types cannot form cycles is freed as soon as its count reaches zero. For types that can form
cycles, the runtime uses trial deletion (Bacon and Rajan, 2001), limited to those types and to one YCS, when the vajram
that removed the data completes.

#### Borrows

A borrow gives a callee temporary access to data that its caller owns. A borrow is a way of passing an input, not a
type, and not necessarily a pointer: the compiler may pass a small value by copy, a large one by pointer, and serialize
it for a remote or `~~` callee.

An input's declaration says how the callee receives it:

| Input   | Meaning                                |
|---------|----------------------------------------|
| `x: T`  | Immutable borrow. This is the default. |
| `x: *T` | Mutable borrow.                        |

The one exception is an input of a [must-consume](#must-consume-types) type, which may take the value over instead
of borrowing it.

* **A borrow lasts the call.** Every dependency call completes before the vajram that made it, so a borrow is valid for
  the callee's whole run, across every await in it. Data that refers to borrowed data follows the
  [scope](#scopes) rule: it may only refer outward.
* **The call site does not say how an input is passed.** The caller writes `t`, and the compiler decides how to pass
  it. The one exception is a mutable borrow, which is marked at the call site with `*`, so that a reader can see
  that the caller's data may change: `debit(tx = *tx)`. The marker is required for an input declared `*T`, and not
  allowed for any other input. Only a value declared `*T` can be lent this way, and never to a fanout, whose calls
  run concurrently.
* Two dependency calls are **concurrent** when neither depends on the other, directly or transitively, in the facet
  graph.
* Concurrent calls may each receive an immutable borrow of the same place.
* A call that receives a mutable borrow of a place cannot be concurrent with another call that receives any borrow of
  that place, or of a part or parent of it. The developer must order such calls with an explicit dependency between
  them. Otherwise it is a compile error.
* A borrow of a field or element counts as a borrow of its whole parent.

#### Moves

Data moves outward, into a vajram's output and into containers. The compiler decides when data moves; the developer
never writes a move. (Values of [must-consume](#must-consume-types) types follow additional rules.)

* A resolver or the `out` block may move a facet only if the move is provably its last use. "Last" is decided by the
  facet graph, not by source order: if any other reader of the facet is concurrent with the move, or ordered after it,
  it is a compile error.
* The compiler tracks whether each facet is moved, not moved, or maybe moved (for example when a resolver moves it on
  only one branch, or its dependency is skipped). Reading a facet that is maybe moved is a compile error.
* A fanout (`...dep(x =... list)`) may move the list's elements into the fanned calls if the list is not read
  afterwards.
* The runtime reads facets too: decorators, dedup keys, logging, and `~~` persistence. They see inputs before the logic
  runs and outputs after it, and never see a moved facet.

#### Start

* A model may declare a `start` vajram (syntax undecided). It establishes what every value of the model guarantees: it
  validates, computes derived fields, and, for an object model, acquires the resource (connects a socket, begins a
  transaction). Only the runtime calls `start`; user code never calls it directly.
* **`start` runs when a value is constructed** (`new`), in the block that constructs it. No value exists before its
  `start` succeeds, so no code, including the model's own operations, ever sees a value that has not been started.
  This follows C++'s "resource acquisition is initialization".
* **Purity.** A value model's `start` must be pure: deterministic, with no global mutations. The runtime may therefore
  run it again (for example to re-validate) or skip it (for example on `copy`). An object model's `start` may have
  effects, and runs exactly once per value.
* `start` may be soon (`~`) and may use injection. Constructing a value whose model has a soon `start` is a dependency
  call, so it can only happen in a facet declaration, not inside a resolver or `out` logic.
* **When `start` fails.** `start` follows the normal [errability](#errability) rules: a soon `start` is always errable,
  and a `now` `start` is errable only when declared with `?`. If it fails, no value exists, no `end` runs for it, and
  the constructing code handles or propagates the error as it would a dependency's error.
* **Nested models.** A model's fields are constructed, and so started, before the model itself, in declaration order.
  If the model's own `start` fails, its fields that have already started are ended, in reverse order.
* **Freezing** turns `*T` into `T`, recursively. It moves the value rather than copying it. (This replaces
  `value#make`; syntax undecided.) Getting `*T` from `T` needs an explicit `copy`.
* **Deserialization** also constructs values, so a deserialized value has been started too.
* Different ways of constructing a model are written as
  [makers](KEKA_DESIGN_PATTERNS.md#makers).

#### End of life

* An object model may declare an `end` vajram (syntax undecided). Value models cannot. `end` releases what the value
  holds: it closes a socket, rolls back a transaction, or returns a connection to its pool.
* **Only the runtime calls `start` and `end`.** Calling either from user code is a compile error. `end` receives its
  value as a mutable borrow. After `end` returns, the runtime ends the value's fields, in reverse declaration order.
* **When `end` runs.** `end` runs at the value's safe point: when no holder can reach it any more (see
  [Freeing](#freeing)). So no code can use a value after its end. For example, removing a socket from a pool does not
  end it while a request still refers to it; it ends when the last holder lets go.
* **`end` is deterministic in both memory modes.** It runs exactly at the safe point, in GC mode too. Only freeing the
  value's memory may be deferred in GC mode, so a socket closes, a lock is released and a transaction rolls back at
  the same point in either mode.
* A variable or facet holds its value until its block ends, even after its last use, so a value with an `end` is never
  [freed early](#freeing). For example, a lock guard that is never used after it is taken still holds the lock until
  its block ends. To end a value early, create it in a smaller block or a child vajram.
* For a [must-consume](#must-consume-types) model, `end` runs only on failure paths. On normal paths the value is
  ended by one of its consuming operations, after which `end` does not run.
* **Order.** Values end in reverse declaration order. A facet can only refer to facets declared before it, so a value
  always ends before the values it was built from (a transaction before its connection).
* **Failure of `end`.** `end` follows the normal [errability](#errability) rules. If an `end` fails, the block fails,
  its error propagates to the caller, and the block's output is lost. The block's remaining values still end. The
  first error is the block's error; errors from later ends are attached to it as secondary errors and do not replace
  it.
* Enclosing code can handle a block's failure, including a failed `end`, without creating a named vajram. See
  [Blocks](#blocks).

#### Idempotency

A **local mutation** changes data owned by the vajram's own scope. A **global mutation** changes data owned outside it,
or has an effect outside the program. A vajram is **not idempotent** if it makes a global mutation, directly or through
its dependencies:

* It takes a mutable borrow (`x: *T`): it changes its caller's data.
* It has an external [effect](#effects) (`vajram*`), for example an HTTP POST, a database write, or publishing a
  message.
* It consumes a must-consume value it received through an `` `own `` input, for example commits a transaction. That
  cannot be given back to its caller.
* It depends on a vajram that makes a global mutation, unless that mutation is local to this vajram. For example, a
  dependency that appends to a list this vajram owns makes a local mutation here: a retry of this vajram creates the
  list again from scratch.

Refinements:

* A vajram may declare its effect idempotent (`` `idempotent ``), for example an upsert by id, a PUT, or a DELETE. Its
  callers stay idempotent.
* Logging, metrics and tracing are never effects.
* Retry safety and hedge safety are separate properties. A vajram whose global effects all happen inside a transaction
  it owns can be safe to retry, since a failed attempt rolls back, but not safe to hedge, since two attempts can both
  succeed and both commit. A commit whose outcome is unknown (for example when the connection drops during the
  commit) can make a retry repeat the effect. [Effect keys](#effect-keys) are the candidate answer to that.
* Applying retries or fallbacks to a vajram that is not retry safe, or hedging to a vajram that is not hedge safe, is a
  compile error.
* A vajram that is not idempotent is never deduped or cached: two identical calls to it both run.

Effects are inferred, except where [Effects](#declaring-and-inferring-) requires `vajram*` to be written.

Writes are not rolled back. If a callee fails after writing through a mutable borrow, the writes stay in the caller's
data. A caller that handles the error (`T?`) must assume the data is partially written. A caller that propagates the
error fails too, so nothing reads the partial data.

#### Open questions

* Syntax for: the `` `own `` annotation's name, opting an implementation out
  of must-consume, draining a container, the kinds a type parameter accepts, operations constrained on type
  parameters, declaring named implementations, `start` and `end`, freezing, and blocks.
* How the guarantees that `start` establishes are kept for mutable values (for example by running a value model's
  `start` again when a `*T` is frozen, or by allowing mutation only through the model's own operations).
* Whether a scope that owns values with `end` methods may suspend across `~~`, and how a value with an `end` shared by a
  whole vector of elements ends when some elements fail.
* How the compiler determines retry safety and hedge safety.
* Freeing memory before a long-lived scope ends, for structures whose contents churn (caches, registries, sessions).
* Whether [Write-only references](#write-only-references) are reworked as a parameter mode under this model.


### Models

Every data shape in keka lang are specified as a model which is declared using the `model` keyword, a parenthesized list
of fields separated
by `;` (a trailing `;` is allowed):

```keka
model Money(amountMinor: int64; currency: string = "USD";)
```

* `model`s are specifications, not implementations. This means the fields declared by a model only specify that those
  fields can be accessed via vajrams on the model instances. The implementation of how the model instance is
  constructed, managed, and physically represented in memory, is left to implementers of the model.
* A model can define a default implementation for itself by following definition with a `default` keyword followed by
  the implementation body which can contain private fields, custom makers, and other custom logic and additional vajrams
  as needed.
* Keka lang relies heavily on metaprogramming to generate implementations of models. A model may be annotated with the
  annotation `` `modelProtocols `` to specify the set of protocols which should generate implementations for the model.
  For example: Json, Protobuf, Dataframe
  ([Spark](https://spark.apache.org/docs/latest/api/python/reference/pyspark.sql/api/pyspark.sql.DataFrame.html)) etc.
  Code generators corresponding to each of these protocols would then generate custom implementations which are
  optimized for their specific use cases.
* Users of a model can choose to use the model type as is when accessing the model fields. 
* When a user wants to create a model instance, they will have to first select the implementation type that they want to instantiate. The default implementation (if there is one defined by the model)  can be referred by using `Type#default`. If the model has defined custom model protocols, they can refer to those generated implementations using `Type#Json` etc. which are concrete implementations of the model.
* **Mutability.** All models are recursively immutable by default: all fields of the model, all fields of those fields,
  and so on, are immutable. Mutability is chosen where a value is declared, not on the model. `t: *T` declares a mutable
  value, and every field of it is mutable, recursively. There is no per-field opt-in. See
  [Memory model](#memory-model).
* **No implicit copies.** Assigning or passing a value never copies it. A copy is made only by explicitly calling a
  `copy` vajram.
* **Construction and freezing.** Constructing a value runs its model's [`start`](#start). Freezing turns a mutable
  value into an immutable one. Different ways of
  building a model are written as [makers](KEKA_DESIGN_PATTERNS.md#makers).
* **Kinds.** Every model is a value model or an object model, and an object model may also be must-consume. See
  [Type system](#type-system).
* Field types are primitives, other models, `List<T>`, `Set<T>`, `Map<K, V>`, and `T?`. A bare `T?` field holds a
  value or `nil` (absent); `T?<E>` can also hold an error of `E` (see
  [Domains of inputs, facets and model fields](#domains-of-inputs-facets-and-model-fields)). A field may have a
  constant default.
* A model cannot contain itself through plain or errable fields; a `List`, `Set` or `Map` breaks the cycle.
* `new Model(field = value; ...)` creates an instance. An omitted field takes its default, an omitted `T?` field is
  `nil`, and any other omitted field is a compile error. `new Model()` works when every field has a default.
* Model names are scoped to their package: they are unique within it and cannot match a vajram name in it. A model
  from another package is used through `import model Name from package;`.
* A model can also be a [tagged union](#tagged-unions) of other models.

### Tagged unions

A tagged union is a model whose every value is exactly one of several models, its *variants*. It is declared with the
`` `union `` annotation and a body in braces that lists the variants, separated by `;` (a trailing `;` is allowed):

```keka
`val
model Card(number: string)

`val
model Upi(vpa: string)

`val `union
model Payment {
  Card;                   // an existing model
  Upi;
  Cash(amount: int64);    // a model declared inside the union
  Unknown();              // declared inside the union, with no fields
}
```

There are no enums. A union whose variants have no fields serves as one.

#### Variants

* **A bare name** refers to an existing model, which must be visible where the union is declared. An unknown name is a
  compile error.
* **A name followed by a field list** declares a new model inside the union (an *inline variant*), with the same field
  rules as any model. `()` declares one with no fields.
* **Inline variants belong to their union.** They are named through it (`Payment.Cash`) and are not visible on their
  own. Their names are unique within the union, and may repeat names used elsewhere. They take the union's kind.
* **The tag is the model.** A value's variant is the model it is. So a model can be listed in a union only once, and
  two variants cannot overlap. An implementation of a variant (`Card#Json`) is that variant.
* A model can be a variant of several unions.
* A type parameter cannot be a variant; it may appear only in an inline variant's fields (see
  [Type parameters](#type-parameters)).
* `` `union `` is required on a model with a braced body, and not allowed on a model with fields. A union with no
  variants is a compile error. A union has no fields of its own.

#### Flattening and conversion

* **A union listed as a variant is flattened**: it contributes its own variants. In

  ```keka
  `val `union
  model Txn { Payment; Refund(amount: int64); }
  ```

  `Txn` has the variants `Card`, `Upi`, `Payment.Cash`, `Payment.Unknown` and `Txn.Refund`. A union cannot contain
  itself, directly or through other unions.
* **A variant's value can be used wherever its union is expected** (a declaration, an input, a field, an output), with
  nothing written at the use. So can a value of a union whose variants are all variants of the expected union: a
  `Payment` can be used as a `Txn`.
* The conversion moves the value, as storing it in a field does. It never copies it.
* It does not reach inside containers: a `List<Card>` is not a `List<Payment>`.

#### Kinds, equality and containment

* A union declares `` `val `` or `` `obj `` like any other model (see [Kinds of models](#kinds-of-models)).
    * A value union may have only value-model variants.
    * An object union may mix value and object variants. The union's value has identity.
    * A union with a must-consume variant must itself be `` `MustConsume ``.
* **Equality.** Two values of a value union are `same` when they are the same variant and that variant's values are
  `same`. An object union compares by identity. Unless the union declares its own `eq`, two values are `eq` when they
  are the same variant and that variant's values are `eq`. A union is hashable when all its variants are.
* **Containment.** A union cannot contain itself through its variants' plain or errable fields, as for any model. A
  `List`, `Set` or `Map` breaks the cycle.

#### Using a union

* **Construction.** A variant that is an existing model is constructed as itself: `p: Payment = new Card(number = n)`.
  An inline variant is constructed through its union: `new Payment.Cash(amount = 5)`, `new Payment.Unknown()`.
  `new Payment(...)` is a compile error.
* **Reading.** A union has no fields. A variant's fields are read after testing for it in an
  [`if`](#conditionals-if) arm that binds it: `if (payment isa c: Card) { c.number } else { "" }`.
* An `` `outsideProcess `` vajram may return a union, but cannot take one as an input yet.

### Vajram inputs

### Vajram injections

### Vajram permissions

`permit callers` says who may call a vajram:

| Level     | Who may call it                                    |
|-----------|----------------------------------------------------|
| `private` | Sibling vajrams in the same file                   |
| `package` | Any vajram in the same package. **The default.**   |
| `module`  | Any vajram in the same compilation unit            |
| `public`  | Any vajram, including from other compilation units |

```keka
vajram* insertStatement(statement: Statement) out StatementId~ permit callers module { ... }
vajram showFeed(viewerId: string) out string~ permit callers `outsideProcess public { ... }
```

* Without a `permit callers` clause, a vajram is `package`.
* Instead of a level, a vajram may name the vajrams allowed to call it: `permit callers checkout, refund`. They must be
  in the same compilation unit.
* A vajram annotated `` `outsideProcess `` is called from outside the program, so it must be `public`.
* Calling a vajram that does not permit the caller is a compile error, whether the call is a dependency or an
  [inline call](#calling-vajrams-from-logic-blocks).
* Whether a vajram is `public` also decides whether its [effects](#effects) must be declared or can be inferred.

### The dependency Facet

A vajram dependency declares that a vajram depends on another vajram's output and assigns that output to a
`dependency facet` - a variable which can be used elsewhere in the vajram. Each dependency facet is a typed, named
variable whose value
is bound to a vajram invocation. The invoked vajram is called a dependency of the current vajram.
A vajram dependency is declared like this:
`
facetName: FacetType =
  dependencyVajram(input1 = {}, input2, input3 = {});
`.
This declaration specifies that
`dependencyVajram` needs to be invoked and the resulting value
needs to be made available in the facet
`facetName` for consumption elsewhere in the vajram. The
inputs of the dependency in computed in the code blocks called "input resolvers" or just "
resolvers". An input resolver can compute the value of one or more inputs. The resolvers can have
arbitrary code which access any other facets defined in the vajram which have been defined before
the current facet - This prevents cyclic facet consumption. Resolvers can call other vajrams only within the
limits of [calling vajrams from logic blocks](#calling-vajrams-from-logic-blocks).

### Vajram trait

### Vajram output

The output block in enclosed in a set of `{}` with the prefixed with the keyword
`out` and can have arbitrary logic which computes the output of the vajram. It can refer to any facet of the vajram
including its inputs, injections and dependencies. The output block is the only code in a vajram which is allowed to
exit the current execution thread - only in a non-blocking way (remember - no code in vajram lang can ever block). This
act of exiting the current thread and returning a placeholder value is called "delegation" (This is analogous to the
"CompletableFuture" in Java, and "Promise" in javascript). If the delegated computation is designed to finish within the
current application lifetime, it is called a "soon" output depicted by a single
`~` - this is called "sync delegation". If the delegated computation is designed to finish at a much later time and the
computation could resume from them in a different applcation, it is called a "later" output depicated by two
`~~` - this is called "async delegation". The output logic can call other vajrams only within the limits of
[calling vajrams from logic blocks](#calling-vajrams-from-logic-blocks).

### Output Logic Delegation mode

The [output logic](#vajram-output) of a vajram can have exactly one of three delegation modes - NONE, SYNC, ASYNC.
`out {}` implies NONE i.e the logic returns a now value,
`out ~{}` implies SYNC i.e. the logic returns a soon value,
`out ~~{}` implies ASYNC i.e. the logic returns a later value.

### Vajram output completion

A vajram's `out` type says when its output is available. The number of `~` is how long a caller may have to wait:

| Declaration | Completion                       |
|-------------|----------------------------------|
| `out T`     | **now**: the output is available immediately. The default. |
| `out T~`    | **soon**: within the current application's lifetime. |
| `out T~~`   | **later**: possibly much later, and possibly in another process. |

There is no `` `now `` annotation: writing one is a compile error, since now is the default.

A vajram cannot complete earlier than what it depends on: a now vajram cannot depend on a `~`/`~~` vajram, and a `~`
vajram cannot depend on a `~~` vajram. A mismatch is a compile error, which names the marker to add.

### Blocks

Every block of code is an anonymous vajram that can compute a value (syntax undecided).

* A block is a [scope](#scopes). Data it creates belongs to it, and values with [`end` methods](#end-of-life) end when
  the block ends.
* Enclosing code handles a block's failure the same way it handles a dependency's. If it declares the block's value
  errable (`T?`), it receives the error as a value instead of failing. This includes the failure of an `end` method of
  a value the block owns. So a side effect whose failure may be ignored does not need a separate named vajram.

### Operators

Operators are keywords, except `+`:

| Kind       | Operators                         | Operands                                                        | Result         |
|------------|-----------------------------------|-----------------------------------------------------------------|----------------|
| Arithmetic | `+`, `sub`, `mul`, `div`, `rem`   | Two numbers of the same type. `+` also joins two strings.       | The same type  |
| Comparison | `eq`, `same`, `lt`, `le`, `gt`, `ge`, `isa` | `eq`, `same`: two values of the same type. `isa`: a union and one of its variants. The others: two numbers or two strings. | `bool` |
| Boolean    | `and`, `or`, `not`                | `bool`. `and` and `or` evaluate their right operand only when needed. | `bool`   |

* **`not` negates a comparison.** Written before a comparison operator, `not` negates its result: `5 not eq 6` means
  `not (5 eq 6)`, and `a not lt b` means `not (a lt b)`. There is no separate `neq`. Written before an expression,
  `not` negates a `bool`.
* **Precedence**, from tightest to loosest: `not` before an expression; `mul`, `div`, `rem`; `+`, `sub`; `lt`, `le`,
  `gt`, `ge`; `isa`; `eq`, `same`; `and`; `or`. A `not` before a comparison operator binds with that operator.
* **Division.** On integers, `div` truncates toward zero and `rem` takes the sign of the dividend. On floats, `div` is
  real division.
* **Literals.** Integers (`42`, `-1`) and floats (`0.5`, `-2.5`, `1e-3`). A leading `-` is part of a literal; there is
  no unary minus on expressions.

#### Types

* Both operands must have the same type. There are no implicit conversions: `int32 + int64` and `int64 + float64` are
  compile errors. Conversions are explicit calls.
* **One exception, for now:** when either operand of `+` is a `string`, the other is written as text
  (`"Returning first " + numChars + " chars"`). It may be replaced by an explicit conversion once text conversion is
  available as a call.
* A numeric literal takes the type of the other operand: in `count + 1`, `1` is an `int64` if `count` is. A literal
  with no other operand to take its type from is an `int64`, or a `float64` if written with a decimal point or an
  exponent.
* An errable operand (`T?`) is a compile error. Handle the error first, for example with `?default(...)`.

#### Choosing an operator's implementation

Every operator is shorthand for a call to a now vajram that implements it: `a + b` calls the `add` operator
vajram for the types of `a` and `b`. A vajram declares the operator it implements with `` `operator ``:

```keka
`operator(add)
vajram addMoney(a: Money, b: Money) out Money? { ... }   // errable: the currencies may differ
```

* The compiler picks the operator vajram whose inputs match the operands' types exactly. Since there are no implicit
  conversions, at most one can match. If none matches, or a declaration makes two match, it is a compile error.
* Built-in types have built-in operator vajrams, found by the same rule. The compiler lowers them directly to the
  target's operators, so they cost nothing over a native operator.
* `same` and `isa` are built in and cannot be declared. `eq` can: see [Equality](#equality-same-and-eq).
* Operator names: `add`, `sub`, `mul`, `div`, `rem`, `lt`, `le`, `gt`, `ge`, `eq`, `hash`. `and`, `or` and `not` are
  only defined for `bool`.

#### Equality: `same` and `eq`

There are two equalities:

* **`same` is physical sameness.** Two values are `same` when nothing can tell them apart: a value model by its
  contents (every field, compared with `same`), an object by identity. It is built in and cannot be redefined.
* **`eq` is semantic equality.** `a eq b` calls the `` `operator(eq) `` vajram for the operands' type. A model that
  declares none gets `same`: for every model, `eq` is `same` until the model says otherwise.

```keka
`pure `operator(eq)
vajram moneyEq(a: Money, b: Money) out bool { ... }     // 100 paise eq 1 rupee

`pure `operator(hash)
vajram moneyHash(m: Money) out int64 { ... }
```

| Operands                      | `same`                                       | `eq`                                         |
|-------------------------------|----------------------------------------------|----------------------------------------------|
| A value model                 | Every field `same`                           | Its `` `operator(eq) ``, else `same`         |
| An object model               | The same object                              | Its `` `operator(eq) ``, else `same`         |
| `float32`, `float64`          | Bitwise: `NaN same NaN`, `0.0 not same -0.0` | IEEE 754: `NaN not eq NaN`, `0.0 eq -0.0`     |
| Other primitives, `string`    | By value                                     | By value                                     |

* **Declaring `eq`.** An `` `operator(eq) `` vajram is `` `pure `` and non-errable, takes two inputs of the model's type
  and returns `bool`. It must be reflexive, symmetric and transitive; the compiler cannot check this.
* **`eq` and `hash` go together.** A model that declares `` `operator(eq) `` must declare `` `operator(hash) ``, and the
  other way round: values that are `eq` must have the same hash.
* **Collections** (`Set` elements and `Map` keys) use `eq` by default. A collection can be configured to use `same` or
  another equality instead (syntax undecided).
* **The runtime uses `same`.** Deduplicating and caching calls compare inputs with `same`, never with a user-defined
  `eq`: two inputs that are `eq` but not `same` can give different outputs.

#### Failure

A `now` vajram without `?` cannot fail, but integer arithmetic can:

* Integer `div` and `rem` are errable (`T?`) with `DivideByZero`, unless the divisor is a constant other than zero.
* Overflow in integer `+`, `sub` and `mul` fails the element with `Overflow`, as a failure in an errable vajram does.
  So a vajram that uses them must be errable.
* Float arithmetic never fails. It follows IEEE 754: division by zero gives an infinity, and invalid operations give NaN.

Since an operator is a call, operator vajrams follow the rules for
[calling vajrams from logic blocks](#calling-vajrams-from-logic-blocks): they are `now` and have no effect.

### Conditionals (`if`)

`if` is an expression. Each arm is a condition closed by `)` and followed by a block; the value is the block of the
first arm whose condition holds:

```keka
status: string = if (isValid) { "ok" } else { "invalid" };

label: string = if (score ge
  8) { "trusted" }
  4) { "known" }
  else { "new" };

area: float64 = if (shape isa
  c: Circle) { c.radius mul c.radius mul 3.14 }
  r: Rect) { r.width mul r.height };
```

* **Form.** `if (` is followed by one or more arms, `condition) { block }`, and then, where required, by
  `else { block }`. A block is a logic block: statements, then the value it yields.
* `if`, `isa` and `else` are keywords.
* **One arm.** The condition is any `bool` expression: `if (rating ge 0 and rating le 10) { ... } else { ... }`.
* **Several arms.** The first condition is `subject op operand`, and each later arm gives only a new operand for the
  same subject and operator: `4)` above means `score ge 4`. `op` is the condition's top-level operator, which must be
  `eq`, `same`, `lt`, `le`, `gt`, `ge` or `isa`, optionally negated with `not`. Anything else at the top level is a compile
  error: in `if (a and v ge 8) { ... } 4) ...`, the top-level operator is `and`.
* **Evaluation.** The subject is evaluated once. Arms are tried in order, and an arm's operand is evaluated only when
  that arm is tried. Only the chosen block runs.
* **`isa` arms.** With `isa`, each arm is written like a declaration, name first:
    * `c: Circle)` matches the variant `Circle` and binds it: `c` is an immutable borrow of the variant's value,
      visible only in that arm's block.
    * `_: Unknown)` matches without binding. An unused binding must be written `_`.
    * `p: Payment)` names a union flattened into the subject's union, and matches all of its variants.
    * `v)` and `_)`, with no type, are a catch-all: they match every variant the arms before them did not. `v`'s type
      is the union of those variants. A catch-all is the last arm, and makes the `if` exhaustive.
    * Binding a variant with no fields (other than to `_`), or binding with `not isa`, is a compile error.
* **`else` is required** unless the `if` is exhaustive, also when the `if`'s value is not used (a guard is written
  `if (amount lt 0) { err new Negative(amount = amount); } else { }`). An `if` is exhaustive only when its operator
  is `isa` (not negated) and its arms cover every variant of the subject, or it has a catch-all. Then `else` would never run, so writing it is a compile
  error, and so is any other arm that can never match (a variant named twice). Adding a variant to a union therefore
  breaks every exhaustive `if` over it until the new variant is handled.
* **The end.** An `if` ends after its `else` block, or, when exhaustive, at the first token that cannot start another
  arm: in practice the `;`, `)`, `}` or `,` that follows it.
* **Types.** Every block's value has the same type, including `?`. Where the `if` is expected to give a union, a block
  may give one of its variants (see [Flattening and conversion](#flattening-and-conversion)).
* **Errable subjects.** An errable (`T?`) subject is written `x?` and handled as described in
  [Handling errors with `if`](#handling-errors-with-if). Without the `?`, an errable subject is a compile error.
* **Failure.** An `err` statement in a block fails the element, so the vajram must be errable. It cannot be in a
  dependency's resolver (as for integer arithmetic, see [Integer arithmetic in resolvers](#integer-arithmetic-in-resolvers)).
* **Must-consume values.** `isa` only borrows the subject. A binding cannot move a must-consume value out of the
  union. Every arm must leave each must-consume value in the same state (see [Paths](#paths)).
* `if` can be used wherever an expression can: in fields, resolvers and `out` blocks.

#### `isa`

`isa` is a comparison operator that tests which variant a [union](#tagged-unions) holds: `payment isa Card` and
`payment not isa Cash` are `bool` expressions.

* The left operand must be a union, and not errable. The right is a variant: an existing model by its name, an inline
  variant by its short name (`Cash`, not `Payment.Cash`), or a union flattened into the left operand's union.
* A name for the variant's value (`c: Card)`) can be written only where it has a block to live in: as an arm of an
  `if`.

### Effects

An **effect** is a change, made by a vajram, that can be observed outside the vajram's own scope other than through its
output. Every vajram is at one of three levels:

| Level      | Meaning                                                              | Declared                        | Examples                                   |
|------------|----------------------------------------------------------------------|---------------------------------|--------------------------------------------|
| **Pure**   | Deterministic, and no effect: the same inputs always give the same output | `` `pure ``                | `max`, `round`, formatting, validation      |
| **Reads**  | No effect, but the output may depend on external state. **The default.** | Nothing                     | A database select, an HTTP GET, the clock   |
| **Effect** | Changes state outside its scope                                      | `vajram*` (inferred, see below) | An insert, an HTTP POST, sending a message  |

What is and is not an effect:

* **Effects:** changing state outside the program (a database write, an HTTP POST, publishing a message, writing a
  file); mutating data owned outside the vajram's scope through a mutable borrow; consuming a must-consume value
  received through an `` `own `` input.
* **Not effects:** mutating data the vajram's own scope owns (a local mutation); reading external state; logging,
  metrics and tracing.
* An effect is **idempotent** if applying it twice leaves the same state as applying it once: an upsert by key, a
  PUT, a DELETE. Appending, a POST, incrementing and sending a message are not. A vajram declares an idempotent effect
  with `` `idempotent `` (by default it is not). `` `idempotent `` is allowed only on a vajram with an effect, and not
  on one with a mutable input, since mutation is never idempotent.

```keka
vajram* insertStatement(statement: Statement) out StatementId~ inject (db: StatementDb) { ... }

`idempotent
vajram* upsertTrust(row: TrustRow) out void~ inject (db: TrustDb) { ... }

`pure
vajram addMoney(a: Money, b: Money) out Money? { ... }
```

#### Declaring and inferring `*`

`vajram*` marks a vajram that has an effect. `*` means mutation throughout the language: `x: *T` is a mutable value,
`x = *items` lends one mutably, and `vajram*` mutates state outside its scope.

| Source of the effect                                                   | `*`                                                            |
|------------------------------------------------------------------------|----------------------------------------------------------------|
| A mutable input (`x: *T`) or a consumed `` `own `` input                | Inferred: it is visible in the signature                       |
| A dependency on a vajram with an effect, in a vajram that is not `public` | Inferred: every caller is compiled together with the body    |
| A dependency on a vajram with an effect, in a `public` vajram          | **Required.** Callers in other compilation units read only the signature |
| A [vajram trait](#vajram-trait)                                        | **Required.** It is part of the trait's contract              |
| Calls on injected native objects                                       | **Required.** The compiler cannot see native code, so it trusts the author |

* A mutable borrow is an effect only if the borrowed data is owned outside the vajram's scope. A vajram that lends its
  own local list to a dependency does not get an effect from it.
* A `` `pure `` vajram may call only `` `pure `` vajrams, and may inject only value models: an injected object (a
  client, a clock) is how reads enter a vajram.
* A trait implementation cannot have an effect, or read, beyond what its trait declares.

#### What the runtime may do

| Level                 | Dedup                        | Caching across requests | Retry and hedging |
|-----------------------|------------------------------|-------------------------|-------------------|
| Pure                  | Yes                          | Yes                     | Yes               |
| Reads                 | Within a request             | No                      | Yes               |
| Idempotent effect     | Yes                          | No                      | Yes               |
| Non-idempotent effect | Never: identical calls all run | No                    | Compile error     |

See also [Idempotency](#idempotency), which covers retry safety in more detail.

### Calling vajrams from logic blocks

A resolver, a field or an `out` block may call a vajram as an expression, within these limits:

* **Only `now` vajrams.** Logic blocks never wait, so they cannot call a soon (`~`) or later (`~~`) vajram.
* **No fanout.** An inline call is a single call. To call a vajram once per element of a list, use a fanout dependency.
* **No effects.** Only vajrams that are pure or that read can be called inline. Effects stay in the facet graph,
  where they are ordered, checked and retried safely.
* **No recursion.** A cycle of inline calls is a compile error. (Recursion is
  [GAP-18](KEKA_GAPS.md).)
* **Errable callees.** Calling an errable now vajram (`out T?`) gives a `T?` value. Handled in the expression (for
  example with `?default(...)`), or it fails the element, which only an errable vajram allows.
* **Permissions** apply as for a dependency, and an inline call extends the [call path](#call-path) through its call
  site. The callee's injections are resolved as for a dependency.

**Arguments** are bound to inputs by name, by default:

```keka
{ greeting(name = user; formal = true) }
```

A vajram can instead bind its inputs by position, declared with `` `bindInputsBy(POS) ``. Every caller then passes
its arguments in declared input order, and that order becomes part of the vajram's contract:

```keka
`pure `bindInputsBy(POS)
vajram max(a: int64, b: int64) out int64 { ... }

{ max(1, score) }
```

* How arguments are bound is declared by the callee, not chosen by the caller, so every call to a vajram looks the
  same. Calling a vajram by position when it binds by name, or the other way round, is a compile error.
* A call never mixes the two. Named arguments are separated by `;`, positional ones by `,`. (Mixing would mainly
  serve inputs with default values, which vajram inputs do not have.)
* A positional call passes exactly one argument per input.
* **Bare calls are vajram calls.** In a logic block, a bare `f(...)` always calls a vajram. Code in the target
  language is reachable only as a method call: `x.f(...)`.
* Dependency invocations bind by name, as described in [The dependency Facet](#the-dependency-facet). How a vajram
  that binds by position is called as a dependency is not yet defined.

**Built-in functions.** `max`, `min` and `round` are `` `pure `` system vajrams in `lang.math` that bind their inputs by
position, lowered directly to native operations. They work on any numeric type, with both arguments of the same type.
Only system vajrams can be polymorphic like this until Keka has generics.

### Errability

A vajram is *errable* if it declares its output as `out T?` (an errable now vajram) **or** its completion is `~`/`~~`
(soon or later). Work delegated outside the current thread can never be guaranteed to return a value, so every soon/later
vajram is inherently errable, and an output type takes either `?` or `~`/`~~`, never both. Errability is never inferred
from anything else.

* A now vajram without `?` (`out T`) is non-errable. It has no local errors: an `err` statement in it is a compile error. It can
  still fail with a [nonlocal error](#nonlocal-errors).
* A non-errable vajram cannot have a dependency facet declared as a plain `T` on an errable vajram (or delegate its
  output to one) - it has no way to fail in turn. It must declare the facet `T?` and handle the error itself.
* The built-in `callHttp` and `readFileAsString` are soon, hence errable. Their failures (network errors, missing files)
  are per-input errors, not crashes.

A facet declared `T?` is *handled*: the author sees the result with the errable accessors (`facet?valuePresent()`,
`?errorPresent()`, `?default(...)`, etc.) or with an [`if`](#handling-errors-with-if). A facet declared as plain `T` is
*propagating*: see below.

### Errors

An error is a value. What a vajram can fail with is part of its type, as its output is.

There are two kinds of error:

* **Local errors** arise at a point in the code: an `err` statement, a division by zero, an index out of bounds, an overflow, a
  passed deadline on a delegated call. Every local error a vajram can fail with is in its
  [error domain](#error-domains), and callers must handle or propagate it.
* **Nonlocal errors** arise from the state of the whole program, not from the code where they surface: running out of
  memory, overflowing the stack, a fault in the runtime, a cancellation. Any vajram can fail with one. They are in no
  domain, so handling them is optional, but once they surface they are errors like any other
  (see [Nonlocal errors](#nonlocal-errors)).

#### Error models

Errors are models. An error model is declared with `err` in place of `model`:

```keka
err NotFound(id: string)

`union
err StatementError {
  NotFound;
  Invalid(field: string; reason: string);
  TooLate();
}
```

* An error model is always a value model, so `` `val `` is implied and not written. It compares by content, can be sent
  over the wire, and can be stored across `~~`. `` `val ``, `` `obj `` or `` `MustConsume `` on an error model is a
  compile error.
* An error union (`` `union err ``) may only have error-model variants. Its inline variants are error models.
* Error models are ordinary models in every other way: they can be fields, inputs and outputs, and are tested with
  `isa`.
* **`err` as a type** means any error: `cause: err`, `List<err>`. It is the union of every error model.
* The runtime attaches to every error, outside its fields: the [call path](#call-path) where it was raised, its cause
  when it was raised while handling another error, and secondary errors (see [End of life](#end-of-life)). These are
  for reporting. They do not affect equality.
* Errors that the language itself raises are error models in `lang.errors`, listed below.

#### Error domains

A vajram's *error domain* is the set of local errors it can fail with. It is written in angle brackets after the
errability marker:

```keka
vajram commitStatement(id: string) out Statement?<StatementError> { ... }
vajram fetchUser(id: string) out User~<NotFound, StatementError.TooLate> permit callers public { ... }
vajram relay(id: string) out Blob~~<err> permit callers public { ... }   // open: any error
vajram findUser(id: string) out User? permit callers public { ... }      // public now, bare: a value or nil
```

| Written           | Domain                                                                           |
|-------------------|----------------------------------------------------------------------------------|
| `<X, Y, ...>`     | Closed: exactly these errors. Checked against the body                           |
| `<>`              | Empty: no local errors                                                           |
| `<err>`           | Open: any error                                                                  |
| `<_>`             | Inferred from the body, as `_` means "infer" in `Call<_, T>`                      |
| bare (no `<...>`) | Depends on where it is written; see below                                        |

* The brackets take one or more error models or error unions, separated by `,`. Unions are flattened, as in a union
  body. The domain is the set of resulting variants.
* A domain is part of the type, so it can be written wherever a `T?` is: `results: string?<NotFound>...`,
  `Call<_, User?<NotFound>>`, `Map<string, User?<NotFound, Unavailable>>`.
* A long or often repeated list is written once as an error union and named in its place:
  `` `union err AccountErrors { NotFound; StatementError; Frozen(); } ``, then `out Account~<AccountErrors>`.
* A domain is allowed only on an errable type (`?`, `~` or `~~`). It does not make a type errable: errability is still
  declared only by `?` or `~`/`~~`.
* `err` is a keyword. It declares an error model, is the type of any error, opens the error arms of an
  [`if`](#handling-errors-with-if), and fails the element (`err new NotFound(id = x);`, see
  [Failing with an error](#failing-with-an-error)).

**What is in the domain.** A vajram's domain is the union of:

1. **Its body's errors:** the types of the errors it fails with (`err` statements); the errors of the operations it uses (integer `div`, an
   index out of bounds, overflow); the domains of its propagating dependency facets (declared plain `T`, or `T...` over
   a fanout); the domains of errable inline calls left unhandled; and the domain of the vajram its output delegates to.
   A handled facet (`T?`) adds nothing, unless its error is raised again.
2. **Its completion's errors:** a soon or later vajram adds the errors of its
   [delegation mode](#errors-added-by-delegation). They are never written, and are in the domain whatever is written:
   `out T~<>` fails only with its delegation errors.

**Bare outputs.** A bare output means what is most common for its vajram:

| Vajram                                                      | Bare `T?` (now)                 | Bare `T~`, `T~~`               |
|-------------------------------------------------------------|---------------------------------|--------------------------------|
| Not `public`                                                | `<_>`: inferred                 | `<_>`: inferred                |
| `public` (so every `` `outsideProcess `` vajram)            | `<>`: a value or `nil`          | **Compile error**: write the domain |
| A [vajram trait](#vajram-trait)                             | `<>`                            | **Compile error**              |
| Calls on injected native objects                            | `<>`                            | **Compile error**              |

* **A public now vajram** with a bare `T?` is a nullable lookup: it cannot raise local errors. If its body can (an
  integer `+` can overflow), the compiler names the errors to declare or handle.
* **A public soon or later vajram** must write its domain: `<X, ...>`, `<>`, `<err>` or `<_>`. A bare one is rejected
  so that making a vajram `public` never silently turns its inferred domain into an open one.
* **`<_>` on a `public` vajram** publishes the inferred domain: callers see whatever the body raises, and the contract
  changes when the body does.
* **`<err>`** opens a domain explicitly, for example on a vajram that is not `public` but should not commit its callers
  to the errors its body raises today.
* **Callers see the signature.** Every caller, in the same compilation unit or not, sees a `public` vajram's domain as
  its signature states it, never the body's inferred errors.
* **Checking.** Where a closed or empty domain is written (or implied by a bare public output), the body's errors must
  be inside it. Otherwise it is a compile error that names the missing variants. A declared domain may be wider than
  the body's, which leaves room to add errors without changing the contract.
* Since a domain is a set of models, the same error raised through two paths is one variant.

#### Errors raised by the language

Operations that can fail raise local errors from `lang.errors`. They enter the domain of the vajram that uses them.

| Error              | Raised by                                                                     |
|--------------------|-------------------------------------------------------------------------------|
| `DivideByZero()`   | Integer `div` and `rem`, unless the divisor is a constant other than zero     |
| `Overflow()`       | Integer `+`, `sub` and `mul`                                                  |
| `IndexOutOfBounds(index: int64; size: int64)` | Reading a `List` at an index                       |

These are local errors even though they usually mean a mistake in the code: the mistake is in the vajram where the
logic is written, so that is where the error belongs.

#### Errors added by delegation

Each completion mode adds the errors that can happen to the delegated work itself, whatever the work does. A mode
includes the errors of the modes before it: a later vajram has the soon errors too.

**Now** adds no local errors. A now vajram's domain is its body's errors.

**Soon** (`~`) adds errors of work that runs outside the current thread, modelled on
[gRPC status codes](https://grpc.io/docs/guides/status-codes/). They are the codes that describe the call rather than
what the callee did; codes such as `NOT_FOUND` or `INVALID_ARGUMENT` belong to the callee's own domain.

| Error                   | Meaning                                                          | gRPC                 |
|-------------------------|------------------------------------------------------------------|----------------------|
| `DeadlineExceeded()`    | The work did not finish before its deadline                      | `DEADLINE_EXCEEDED`  |
| `Unavailable()`         | The work could not be started or reached, and may succeed later  | `UNAVAILABLE`        |
| `ResourceExhausted()`   | A quota, rate limit or queue was full                            | `RESOURCE_EXHAUSTED` |
| `Unknown(message: string)` | The work failed with an error its binding does not map        | `UNKNOWN`            |

**Later** (`~~`) adds errors of durable, asynchronous tasks: work that is queued, may run in another process, and is
resumed from stored state. They are drawn from what the established task systems report
([Temporal](https://docs.temporal.io/references/failures), AWS Step Functions, Celery, Azure Durable Functions):

| Error                   | Meaning                                                          | Comparable to |
|-------------------------|------------------------------------------------------------------|---------------|
| `ScheduleTimeout()`     | The task waited too long in the queue before any worker started it | Temporal schedule-to-start timeout; Celery `expires` |
| `HeartbeatTimeout()`    | The worker running the task stopped reporting progress, for example because it died | Temporal heartbeat timeout; Step Functions `States.HeartbeatTimeout`; Celery `WorkerLostError` |
| `Terminated(reason: string)` | The task was stopped from outside, by an operator or another process | Temporal `TerminatedFailure`; Celery revoke; Step Functions `StopExecution` |
| `RetriesExhausted()`    | The runtime retried the task and gave up. The last attempt's error is its cause | Celery `MaxRetriesExceededError`; Step Functions retry `MaxAttempts` |
| `PayloadTooLarge()`     | The task's stored inputs, state or output exceeded the store's limit | Step Functions `States.DataLimitExceeded`; Temporal blob size limit |
| `VersionMismatch()`     | The task was resumed by code that cannot continue the state stored by older code | Temporal non-determinism error; Durable Functions versioning |

* For now, every error added by delegation is local: callers must handle or propagate it.

#### Failing with an error

An `err` statement fails the element with an error value:
`err new StatementError.Invalid(field = "rating"; reason = "out of range");`. There is no `throw`.

* The value's type must be an error model. `err "message";` is a compile error. A new error is written with `new`, as
  any model is.
* It fails the element. It is a compile error in a non-errable vajram and in a dependency's resolver.
* A bound error can be raised again: `err e;`. Its type joins the domain.
* `err` at the start of a statement fails; at the top of a file it declares an error model (`err NotFound(id: string)`).
* Errors that the language raises (the tables above, and nonlocal errors) cannot be constructed or raised by user code,
  except that a bound one can be raised again.

#### Nonlocal errors

| Error              | Meaning                                         |
|--------------------|-------------------------------------------------|
| `OutOfMemory()`    | The program could not allocate memory           |
| `StackOverflow()`  | A thread's stack was exhausted                  |
| `RuntimeFault(message: string)` | A fault in the runtime itself        |
| `Cancelled()`      | The work was cancelled from outside             |

* Nonlocal errors are marked `` `nonlocal `` in `lang.errors`. Only the language declares them.
* Any vajram, errable or not, can fail with a nonlocal error. "Non-errable" means a vajram has no local errors.
* **Nonlocal is only about the domain.** A nonlocal error is never part of a domain and never has to be handled. In every
  other way it is an error like any other, with no special cases:
    * Through a plain `T` facet it propagates and fails the element, as a local error does. It does not widen the
      caller's domain.
    * A `T?` holds it like any other error: `?errorPresent()` is true, `?default(...)` gives the fallback, an `if` arm
      that names it (`e: OutOfMemory) { ... }` in its `err` group) binds it, and `else` takes it.
    * In an exhaustive `if`, which has no `else`, a nonlocal error that no arm names propagates, as through a plain `T`.
* So a vajram that handles a nonlocal error, for example with a default, continues. If the condition passes (memory is
  freed, say), the program goes on normally.

**Cancellation.** `Cancelled` is raised in work that was cancelled from outside it: a losing hedged attempt, a request
cancelled by its caller, and in future a subtree of the call graph cancelled by an external trigger (for example to
break a deadlock).

* **Cancelled work stops.** The runtime guarantees that no code runs inside a cancelled scope after the cancellation,
  whether or not that code handles `Cancelled`. Handling `Cancelled` inside the cancelled scope cannot keep it running.
* **Code outside the cancelled scope continues.** When `v1` calls `v2` and only `v2` is cancelled, `v1` receives
  `Cancelled` from `v2` and handles it as it would any error: with a `T?` facet it can fall back and finish.
* When a whole request is cancelled, every scope in it is cancelled, so none of the request's code continues.

#### Handling errors with `if`

An errable value is handled with an `if` whose subject is written `x?`. Its arms are the value's arms, as for any
[`isa`](#conditionals-if), an `err { ... }` group of error arms, and `nil)`:

```keka
r: Statement? = fetchStatement(id = id);   // a soon callee whose body errors are StatementError

msg: string = if (r? isa
  err {
    n: NotFound) { "no statement " + n.id }
    i: StatementError.Invalid) { i.field + ": " + i.reason }
    _: StatementError.TooLate) { "too late" }
    _: DeadlineExceeded) { "slow; try again" }
    e) { err e; }                            // every other error
  }
  s: Statement) { s.text }
  nil) { "" };
```

* **Value arms** follow the [`isa` arms](#conditionals-if) rules. `s: Statement)` matches the value; when `T` is a
  union, value arms name its variants. `v)` with no type takes the whole value, of type `T`.
* **The `err` group** holds the error arms, written the same way: `n: NotFound)` binds an error of that model,
  `_: TooLate)` matches without binding, `e)` and `_)` are a catch-all for every error the arms before them did not
  name, local or nonlocal. A catch-all's binding has the union of those errors as its type, so `e) { err e; }`
  raises exactly the remaining domain again. A named model is a variant of the subject's domain, a union flattened into
  it (`e: StatementError)`), or a nonlocal error. An `if` has at most one `err` group.
* **`nil)`** matches an absent value. `nil` is a keyword.
* An unused binding must be written `_`, for values and errors alike.
* **Exhaustiveness.** The `if` is exhaustive when it covers the value, every variant of the domain, and `nil`. The
  `err` group covers the domain when it names every variant or has a catch-all. Nonlocal errors are not needed for
  this; those not named propagate. An exhaustive `if` has no `else`. A non-exhaustive `if` handles in its `else`
  everything its arms do not name: the value, `nil`, and every error, local or nonlocal.
* Since the body errors of a non-`public` callee are inferred, adding an `err` statement, or an operation that can fail, to a
  callee breaks exhaustive `if`s over it in the same compilation unit until the new error is handled. A `public`
  callee's domain changes only when its author changes the contract.
* An arm's block may fail with `err`, including with the bound error: handling an error and raising another one maps the error into
  the vajram's own domain.
* The other [rules for `if`](#conditionals-if) apply. An `err` group and `nil)` are allowed only with an `x?` subject.

#### Domains of inputs, facets and model fields

Outputs are covered above. A bare `T?` elsewhere means:

| Position                                   | Bare `x: T?`                                         | Written domain                                  |
|--------------------------------------------|------------------------------------------------------|-------------------------------------------------|
| Vajram input                               | `<>`: a value or `nil`                               | `<X, ...>`, `<err>`: the input accepts those errors |
| Dependency facet                           | The callee's domain, as its signature states it      | Checked: it must include the callee's domain    |
| A vajram's own fields and locals           | `<_>`: inferred from the value                       | Checked: it must include the inferred domain    |
| Model field                                | `<>`: a value or `nil`                               | `<X, ...>`, `<err>`: the field stores those errors |

* **Inputs are nullable by default.** A caller passing a `T?` whose domain is not empty to a bare `T?` input must
  handle the errors first, or the call is a compile error. A vajram that should receive errors says which:
  `x: T?<NotFound>`, or `x: T?<err>` for any.
* **Dependency facets** carry the callee's domain, per element for a fanout (`string?...`) and in `.resp` for `Call`.
* **Model fields are nullable by default**, like inputs. A model can be constructed wherever it is visible, so the
  compiler cannot see every value stored in a field, and a value model's fields are part of what is sent over the wire
  and stored across `~~`. Their domain therefore never depends on the code that builds them. A model that stores errors
  on purpose (a report of failed items, say) declares which: `failure: Item?<ItemError>`, or `<err>` for any. `<_>` on
  a model field is a compile error. Storing a `T?` whose domain is not inside the field's is a compile error; handle or
  map the error first.
* **A vajram's own fields** are private to it, so the compiler sees every value they hold, and their domains are
  inferred. Reading one in an `if` can then be exhaustive. When the inferred set is long or keeps changing, `<err>`
  makes it open, so readers handle it with a catch-all.

#### Reporting

When an entry-point (`` `outsideProcess ``) call fails, the error model, with its fields, call path and causes, is
reported to the program's caller. The CLI prints it and exits non-zero. How errors are serialized for other callers
follows model serialization ([GAP-22](KEKA_GAPS.md)).

#### Open questions

* **Global delegation errors.** Some soon and later errors may be better treated like nonlocal errors, optional to
  handle. A request-wide deadline, for example, is a property of the whole request rather than of one call. For now all
  of them are local.
* **Cancelling a subtree.** How a part of the call graph is cancelled from outside (who may trigger it, and how the
  target is named) is not yet designed.
* **The later errors** are a first cut. `AlreadyStarted` (a second task with the same identity, as Temporal reports)
  depends on [Effect keys](#effect-keys).

### Vectorized calls and failure isolation

A vajram is always invoked with a vector (batch) of inputs - one logical call per element. This includes the elements
produced by a fanout (`...dep(x =... list)`). **A failure is always limited to the element(s) of the vector that caused
it**; other elements are never affected.

* An errable vajram yields one result-or-error per input element. An `err` statement in an errable vajram fails only the element
  being processed.
* **Auto-propagation.** If a dependency facet declared as plain `T` fails for element i, then every facet computed from
  it, and the vajram's own output, also fail for element i with that same error. So the error travels up the call chain
  only for the elements that originated it. The failed element is not passed to further dependencies: only the surviving
  elements are batched into their calls.
* **Handled facets.** A facet declared `T?` receives the error as a value instead of propagating it.
* **Fanout facets.** For a fanout dependency the facet holds one value per fanned element:
    * `T?...` keeps one result-or-error per element, in the original positions, and never fails the element as a whole.
    * Plain `T...` over an errable callee collapses the per-fanned-element results for each input: failed fanned
      elements are dropped (the list gets shorter, positions shift, the dropped errors are lost), and the input fails,
      with the first error, only if *all* its fanned elements failed. A group with no fanned elements is not a failure.
      This "all must fail" policy is the default; a future annotation will allow selecting "any fanned element fails"
      instead.
* Failures that the compiler cannot prevent (IO, etc.) are likewise confined to the element.
* When an outermost (entry-point) vajram call fails, the error is reported to the caller of the program (for the CLI:
  the error is printed and the exit code is non-zero).

### Generated types (`#`) and batched inputs

`#name` refers to a type that the compiler generates for a vajram. Inside a vajram, `#name` is shorthand for
`thisVajram#name`; other vajrams' types are written `vajram#name` (only `#req` is available that way, see below). Only
two names are defined; any other `#name` is a compile error.

* `#batch` - the key of a batch of calls to a vajram whose inputs are marked batched. A batch is an implementation
  detail of its vajram: only code inside that vajram may name it (`#batch`, or `thisVajram#batch`); `other#batch` is a
  compile error, whatever `other` permits. It is also a compile error to use `#batch` in a vajram without a
  `` `batched `` input.
* `#req` - the request type of a vajram: its inputs as one value. `getFriends#req` has a field per input of
  `getFriends`. For a fanout it holds the one fanned element, not the whole list. It is available only for vajrams
  defined in source (not the built-in system vajrams), and `vajram#req` is rejected if `vajram` doesn't permit the
  current vajram as a caller.

An input is marked as batched with the `` `batched `` annotation (``(productId: `batched string)``), not with a `#`
prefix.

### Pairing responses with their requests

A dependency normally yields only responses. To keep a response next to the request that produced it, declare the facet
as `Call<Req, Resp>` (a single call) or `Call<Req, Resp>...` (a fanout, one pair per fanned element):

```
one: Call<_, string> = readFile(path = p);                    // .req and .resp
paths: string... = [a, b, c];
calls: Call<_, string>... = ...readFile(path =... paths);     // each element has .req and .resp
```

* `Req` is `_` (inferred) or `callee#req`. `_` is an `ID`, and means "infer" only here: it is a compile error anywhere
  else a type is written.
* `Call<...>` is valid only on a dependency of a vajram defined in source. `Call<...>...` goes with a fanout, plain
  `Call<...>` with a single call.
* For a single `Call<_, T>`, a failed response fails the input; `Call<_, T?>` keeps the error in `.resp`.
* For a fanout, `Call<_, T>...` drops failed elements (the input fails with the first error only if all failed); the
  surviving elements still carry their request. `Call<_, T?>...` keeps failed elements, with `.resp` holding the error.
* Requests are not unique: the same request may appear in several elements.

### Vajram Call Graph Delegation Mode

The vajram itself can have one of three delegation modes. This is declared by the vajram in this way:
`` `callGraphDelegationMode("NONE") `` which means this vajram and all of its immediate and transitive dependencies
have [output logic delegation mode](#output-logic-delegation-mode) "NONE".
`` `callGraphDelegationMode("SYNC") `` which means this vajram and all of its immediate and transitive dependencies
either have [output logic delegation mode](#output-logic-delegation-mode) as "NONE" or "SYNC".
`` `callGraphDelegationMode("ASYNC") `` which means this vajram and all of its immediate and transitive dependencies
either have [output logic delegation mode](#output-logic-delegation-mode) as "NONE", "SYNC" or "ASYNC".

This implies that a vajram with callGraphDelegationMode "NONE" cannot directly or transitively depend on a vajram with
callGraphDelegationMode "SYNC" or "ASYNC". Similarly and vajram with callGraphDelegationMode "SYNC" cannot directly or
transitively depend on a vajram with callGraphDelegationMode "ASYNC".

If the vajram does not specify this annotation, then the value is auto-computed from the vajram's definition and its
dependency graph.

### Call path

A **call path** is a first-class construct. Within a request, the call path of an invocation is the sequence of
dependency edges that leads to it from the first invoked vajram. For example, `V1 -f1-> V2 -f2-> V` reaches `V`
through facet `f1` of `V1` and then facet `f2` of `V2`.

* A call path is structural: it comes from the call graph, not from timing. The same logical call has the same call
  path on every attempt: retries, hedged attempts, and runs resumed after a crash or a `~~` suspension.
* The same vajram reached through different edges has different call paths. `V3 -f3-> V2 -f2-> V` and
  `V3 -f3-> V2 -f4-> V` are two call paths to `V`.
* The runtime and the compiler build on call paths for, among others:
    * per-path execution control: retry, timeout and circuit-breaker metadata on specific edges of the call graph
    * automatic batching
    * caching
    * avoiding deadlocks
    * the `CALL_PATH` [provider scope](#provider-scopes)
    * [effect keys](#effect-keys) (candidate)
* Open question: how calls that share a call path are told apart, for example the elements of a fanout.

### Injection

Injection is a first class construct in keka. A vajram can declare the values that it needs in the
`inject ()` clause just after the [out clause](#vajram-output). But who computes the values of these injections? The
answer is other vajrams. These vajrams which compute injectable values are called "providers". A vajram can provide a
value in one of two ways:

1. By annotating itself with the `` `provider `` annotation.
2. By declaring an `inject {} ` clause in the a dependency declaration.

#### Provider vajrams

A provider vajram is a vajram dedicated to computing a value that can be injected in other vajrams.

Example:

```vajram
   `provider vajram getDatabaseInstance() 
      out `selector1`selector2 Database 
      inject () {{
      //Compute a return a database instance
   }}  
```

A provider vajram MUST satisfy these conditions

* The vajram must have the `` `provider `` annotation.
* The [vajram graph delegation mode](#vajram-call-graph-delegation-mode) of the vajram must explicitly be set to none
  "NONE" (Ex:
  `` `graphDelegationMode(NONE) vajram getValue()  ``). This means the vajram can only depend on other vajrams which
  also have NONE as their graph delegation mode.
* The vajram must accept no inputs.
* The vajram can have zero or more injections of its own.
* The response type of the vajram can be annotated. Annotations which themselves are meta-annotated with
  `` `injectionSelector `` can be used by vajrams which need these values - they can annotate their injection
  declarations with the same set of annotation(s) to get that specific value.
* Two provider vajrams in the module path of the application cannot provide the same type with the same set of injection
  selectors.
* The provider dependency graph cannot have loops.

#### Provider resolvers

Another way a value can be provided for injection is inside a vajram. A vajram can chose to provide values to its
immediate and transitive dependencies at the point of dependency declaration. For example:

```vajram
vajram computeValue(seed: int) out Result {
  
  initialResult: Result = computeInitialResult(input = seed; `provider {
    initialStrategy: `selector1 Strategy = new ConservativeStrategy();
    yield initialStrategy //You can yeild more than one value here
  });
  
  finalResult: Result = computeFinakResult(input = seed; `provider {
    finalStrategy: `selector2 Strategy = new AggressiveStrategy();
    yield finalStrategy
  });
  
  out {
    //compute and yield final output
  }
}
```

#### Provider scopes

Providers can declare a scope parameter in the
provider annotation. Example: `` `provider(forScope=<SCOPE>) ``. The common scopes are

* `PROCESS` - The values is unique for the lifetime of the process
* `REQUEST`
  The value is unique per execution of one call graph emanating from one or more vajrams. Examples include a HTTP
  Request. A
  `` `fork `` dependency spawning a new vajram graph, etc.
* `VAJRAM`
  The value is unique for each vajram within a REQUEST irrespective of how many times the vajram is invoked in that
  request.
* `EPOCH`
  This value is unique for each group of concurrent CALL_PATHs (i.e. non of the CALL_PATHs have a serial dependency on
  any other in the group) to a vajram within a request. (More details coming soon...)
* `CALL_PATH`
  (see [Call path](#call-path)) within a request, the value is unique for each unique call path from a first invoked vajram to the vajram needing
  injections. So if the call paths to a vajram are
  `V1 -f1-> V2 -f2-> V`, `V3 -f3-> V2 -f2-> V` and
  `V3 -f3-> V2 -f4-> V`, then three unique instances are created - one for each CALL_PATH irrespective of how many times
  its called.
* `DEFAULT`
  this means a new instance is created for every vajram invocation. If no scope is provided, this is the inferred scope.

### Keywords

[See grammar](./keka-grammar/src/main/antlr/com/flipkart/krystal/keka/Keka.g4)

## Design patterns

API design patterns built from the language's features are described in
[KEKA_DESIGN_PATTERNS.md](KEKA_DESIGN_PATTERNS.md). They are conventions, not language features.

## Decisions to reconsider

Decisions in this section are part of the language today. They were made deliberately, to keep an early version
simple, and should be revisited once the language is more mature. Each records what was decided, why, what it costs,
and what would justify changing it.

### Type parameters as union variants

**Decided:** 2026-12-09. **Rule:** a type parameter cannot be listed directly as a variant of a
[tagged union](#tagged-unions); it may appear only in the fields of an inline variant (see
[Type parameters](#type-parameters)).

**Context.** Keka's tagged unions are *union types* (as in TypeScript, Scala 3 and Ceylon), not *labelled sums* (as
in Rust, Swift and Haskell):

|                                     | Union type (Keka)                          | Labelled sum                              |
|-------------------------------------|--------------------------------------------|-------------------------------------------|
| A value's tag                       | Its model                                  | A label, separate from the payload's type |
| A model listed twice                | Not possible                               | Possible (`Primary(Card)`, `Backup(Card)`) |
| Using a `Card` as a `Payment`       | Implicit                                   | Explicit wrapping                         |
| A union listed inside a union       | Flattened                                  | Nested                                    |
| One union used as another           | Allowed when its variants are a subset     | Never                                     |

Union types were chosen for concrete models: no wrapping, flattening, and variants that are real types. Inline
variants already behave like labels, since each is a distinct type.

**Why the rule.** If a type parameter could be a variant, `` `union model Either<A, B> { A; B; } `` would:

* **Collapse.** `Either<Card, Card>` has one variant, not two, since the tag is the type. Generic code such as
  `if (e isa a: A) { ... } b: B) { ... }` sends every value to the first arm when `A` and `B` are the same.
* **Change shape per instantiation.** `Either<Card, Payment>` flattens to `Payment`'s variants. Exhaustiveness and
  unreachable arms could be checked only for each use, not once for the generic definition, and errors would surface
  in callers.
* **Have no fixed layout.** A `public` generic vajram returning such a union would have a different representation per
  instantiation, which hinders separate compilation, `~~` persistence and remote calls.
* **Need runtime types.** `x isa A` inside generic code works only if every value carries its type at runtime, which
  ties the language to monomorphization.

With the rule, `Either<A, B> { Left(value: A); Right(value: B); }` has exactly two variants for every instantiation:
generic unions behave as labelled sums, and concrete unions keep the union-type benefits.

**Cost.** Generic code cannot express an ad hoc union of its type parameters (`A or B` that flattens); it must wrap
them in inline variants.

**Related decisions, made for the same reasons:**

* Conversion from a variant to its union does not reach inside containers: a `List<Card>` is not a `List<Payment>`.
  A `Card` and a `Payment` are laid out differently (a `Payment` carries a tag saying which variant it holds), so
  viewing a list of one as a list of the other needs a converted copy of every element. Keka never copies implicitly.
  This differs from implementations, where an immutable `List<Order#Json>` can be lent as a `List<Order>` (see
  [Type parameters](#type-parameters)); that rule meets the same layout problem once implementations have their own
  representations. [Out-of-line values](#out-of-line-values-p) is the candidate that would lift both: an immutable
  ``List<`p Card>`` is a ``List<`p Payment>``.
* Arm types of an `if` are not inferred as a common union: `Card` and `Upi` belong to both `Payment` and `Txn`, so the
  declared type decides.

**Revisit when:** generics are designed (syntax for type parameters and their kinds), when the compilation strategy for
generics is fixed (monomorphization, or a uniform representation that carries a runtime type), or when real code needs
ad hoc unions of type parameters often enough that the wrapping becomes a burden.

## Candidate feature Specs

Features in this section are **not** part of the language yet. They are designs under consideration, recorded so that
the reasoning is not lost. Nothing here is implemented, and nothing elsewhere in this spec depends on it.

### Allocation tracking by scope segments

**Status:** candidate. Supports future debug tools that report which scope holds how much memory, and why.

* A scope's memory is a list of **segments**. Each invocation that allocates into a scope, including a dependency
  allocating into its caller's scope through [destination passing](#scopes), gets its own segment there.
* Each segment records the invocation that allocated into it: the vajram, the dependency facet, and the call path.
* Debug tools walk a scope's segments to report how much memory it holds and which dependency allocated it. This costs
  one record per segment, not per object.
* Release builds may keep the segments and drop the records.

### Drafts

**Status:** candidate. Designed, then left out of the core language: the problems it solves are also solved, with
somewhat more ceremony, by the core features. Recorded so the design is not lost.

A **draft** would be a value under initialization: one whose model's `start` has not run yet. The terms follow the
literature on object initialization, for example the *free* and *committed* objects of Summers and Müller
(*Freedom before commitment*, OOPSLA 2011). Being a draft and being mutable would be independent, giving four forms:

|         | Immutable | Mutable |
|---------|-----------|---------|
| Started | `T`       | `*T`    |
| Draft   | `%T`      | `*%T`   |

* A draft's fields can be read, and a mutable draft's fields written directly. The model's operations are not
  available on a draft. Starting a draft runs `start`. Starting `*%T` consumes it; starting `%T` does not, so one
  immutable draft can be started many times.
* An object model would get its identity when it starts, so its draft would be plain data that can be copied and
  sent across process boundaries.
* A started value could be turned back into a draft in place with exclusive access (*unpacking*, in the terms of the
  Boogie verification methodology), and started again afterwards.
* It is called *draft* rather than *pre* because `pre` is kept for [contracts](#contracts).

What drafts would add, and what the core language uses instead:

| Use                                                               | With drafts                     | Core language instead                                     |
|-------------------------------------------------------------------|---------------------------------|-----------------------------------------------------------|
| Telling unvalidated data from validated data by type              | `%Order` versus `Order`         | Parsers return `Order?`; a separate raw model when needed |
| Describing a resource so that the caller's block creates it       | Return `%Transaction`           | Return a configuration model (`TxConfig`)                 |
| Changing a value in place and validating again                    | Unpack, then start again        | `copy` with changes, then construct again                 |
| Building one value step by step across several makers              | Mutable drafts                  | Not supported                                             |

#### Incremental construction

Building one value step by step across several makers, where each maker sets only some required fields, would need the
compiler to know which fields each maker sets. Two known approaches:

* **Declared write sets.** A maker's signature lists the fields it guarantees to set, for example
  `*%Money{amountMinor, currency} m`. The compiler checks the maker's body against the list, and the caller treats
  those fields as set after the call. Related to the guaranteed-write contract in
  [Write-only references](#write-only-references).
* **Masked types** (Qi and Myers, *Masked types for sound object initialization*, POPL 2009). The type records which
  fields are still missing, for example `*%Money\currency`, and a maker's signature says which mask it takes and which
  it returns.

### Optional types

**Status:** candidate.

* The type of a local or a facet could be left out when the compiler can infer it from the value:
  `total = price mul quantity;` or `user = getUser(userId = userId);`. A declaration with a type would stay
  `total: int64 = ...`.
* Inputs, outputs, injections and model fields would always state their types: they are part of a contract that
  callers read without seeing the body.
* Writing declarations name first ([Declarations](#declarations)) makes this possible without a keyword such as `var`:
  `name = value` declares, `name: Type = value` declares with a type.

### Out-of-line values (`` `p ``)

**Status:** candidate. Would lift the rule that conversion from a variant to its union does not reach inside
containers (see [Decisions to reconsider](#type-parameters-as-union-variants)), and gives recursive and mixed-size
data a representation.

`` `p T `` declares that a value of type `T` is stored **out of line**: it is reached through a pointer of the same size
for every `T`, instead of being embedded where it is declared.

```keka
`val `union
model Expr {
  Num(value: int64);
  Add(left: `p Expr; right: `p Expr);    // recursion without a List
}

shapes: List<`p Shape> = ...;             // elements of different sizes, one pointer each
```

#### Only layout, nothing else

`` `p `` changes how a value is stored, never what the program means. It is independent of the two other properties
of a declaration:

| Property                    | Decided by                                                     | Changed by `` `p ``? |
|-----------------------------|----------------------------------------------------------------|----------------------|
| Owned or borrowed           | The compiler ([Scopes](#scopes), [Freeing](#freeing))          | No                   |
| Stack, arena or heap        | The compiler                                                   | No                   |
| Inline or out of line       | The developer: `T` or `` `p T ``                               | Yes                  |

* `` `p T `` has the meaning of `T`: the same kind, equality (`` `p Money `` compares contents, `` `p Socket `` compares
  identity), mutability and must-consume rules. It adds no identity and no aliasing.
* Unlike Rust's `Box`, it implies neither the heap nor a unique owner. A `` `p `` field may own its value or point at
  one owned by an enclosing scope, as the compiler decides for any container.
* Serialization ignores it: `List<Card>` and ``List<`p Card>`` have the same wire form.

#### Lean and fat pointers

* **Fat (`` `p ``, the default).** A pointer and the concrete type of the value it points to (`Card#Json`), side by side:
  two words. Values carry no header, so a `` `p `` can point at any value wherever the compiler placed it, including
  one embedded inline in another value or in a plain `List<Card>`. A value's layout never depends on whether anything
  points at it.
* **Lean (`` `p(l) ``, possible later).** One word. The value it points to is stored with a **type header** naming its
  concrete type, so a lean pointer can point only at storage that has a header; pointing it at an inline value would
  need an explicit `copy`. It is an optimization for heavily shared data: the header is paid once per value, while a
  fat pointer repeats the type in every pointer.

  |                                         | Fat (`` `p ``) | Lean (`` `p(l) ``)         |
  |-----------------------------------------|----------------|----------------------------|
  | Pointer                                 | 16 bytes       | 8 bytes                    |
  | Header on the value                     | None           | About 8 bytes, once        |
  | n values, each pointed at once          | 16n            | 16n                        |
  | Many pointers to the same value         | Type repeated  | Cheaper                    |
  | Can point at an inline value            | Yes            | No                         |

* Type tags are global identifiers of concrete types, the same across separately compiled code. A union finds a value's
  variant from its tag.
* Freeing needs no header either. Neither memory mode traces the heap (see [Memory model](#memory-model)). Where freeing
  walks the references a value holds, it takes the value's type from the pointer, and an inline value's from its
  parent's layout.

#### Subtyping

* An immutable `` `p Card `` is a `` `p Payment `` without any conversion: the pointer is the same, and its type tag
  says which variant it is. The same holds for implementations: `` `p Order#Json `` is a `` `p Order ``.
* So an immutable ``List<`p Card>`` is a ``List<`p Payment>``, and ``List<List<`p Card>>`` is a
  ``List<List<`p Payment>>``.
* Mutable lists and mutable pointees stay invariant: through a ``*List<`p Payment>`` a callee could add a `Upi` to a
  list of Cards.
* A plain `List<Card>` is still not a `List<Payment>`, and becomes a ``List<`p Card>`` only by a pass over its elements.

#### What it enables

* **Free immutable covariance** of containers, for unions and implementations alike.
* **Mixed sizes in one container:** ``List<`p Order>`` can hold different implementations of `Order`, an open set
  whose sizes are not known when the list's code is compiled.
* **Recursive models:** `` `p `` breaks a containment cycle, as a `List` does today.
* **Unions without padding:** a large variant held as `` `p `` keeps the union small.

#### Costs and open questions

* Following a pointer per element: worse locality than inline storage, and no SIMD over fields. Arena placement keeps
  elements close, but does not remove the pointer.
* `T` and `` `p T `` are different types with the same meaning. Rules are needed for converting single values (taking a
  pointer, reading through one) and containers (an explicit pass).
* Choosing a layout is a decision made in advance: covariance is free only if the data was declared with `` `p `` from
  the start.
* Grammar: annotations would be allowed on type arguments (``List<`p Card>``).
* Whether a lean pointer's header would also hold a holder count for non-GC [freeing](#freeing).
* Copying or comparing a fat pointer moves two words, which matters if pointers are ever updated atomically.
* Type tags reach the wire and `~~` storage, so renaming a model or an implementation changes them.

### Integer arithmetic in resolvers

**Status:** candidate. Today integer `+`, `sub` and `mul` are rejected inside a dependency's resolver.

* Integer `+`, `sub` and `mul` fail the element on overflow (see [Operators](#operators)). In a field or the `out`
  block, a failure fails that element of the vajram. In a resolver it would have to fail the element *before* the
  dependency is called: the failed element would be left out of the batch passed to the dependency, and the vajram's
  output for that element would carry the error, as when a facet the resolver reads has failed.
* Until then, compute the value in a field and pass the field to the resolver.

### Contracts

**Status:** candidate. Keka will have contracts eventually.

Contracts ("design by contract", from Eiffel) let a vajram or a model state what it expects and what it guarantees, so
that the compiler or the runtime can check it:

| Kind          | Meaning                                                   | Who must make it true |
|---------------|-----------------------------------------------------------|-----------------------|
| Precondition  | Holds when a vajram is called                             | The caller            |
| Postcondition | Holds when a vajram completes                             | The vajram            |
| Invariant     | Holds for every started value of a model                  | The model             |

* Contracts can be checked at runtime (as in Eiffel and Ada 2012), or proved at compile time (as in Dafny and SPARK).
  Keka prefers compile-time checking where it is feasible.
* A model's `start` is where its invariants are established. Field constraints (a rating from 0 to 10, a currency code
  of three letters) are invariants written declaratively.
* The words `pre` and `post` are kept for contracts.

### Parent models with either semantics

**Status:** candidate. Deferred to keep the first version simple: today every model declares `` `val `` or `` `obj ``
semantics.

* A parent model could declare *either*: its implementations may be value models or object models. A concrete
  implementation is always one or the other. Java's Project Valhalla takes this approach: `java.lang.Number` becomes
  an abstract value class so that `Integer` (a value class) and `BigInteger` (an identity class) can both extend it.
* On an *either* type, the compiler allows only what is valid for both kinds. `copy`, sending to a remote callee, and
  persisting across `~~` are compile errors, and a vajram whose output is an *either* type is never deduped or cached.
* `same` means "indistinguishable": equal contents for a value, the same object for an object.
* If [drafts](#drafts) are added, their notation must be the same for every model, so that code written against an
  *either* parent means the same thing whichever implementation it receives.

**An implementation that opts out of being an object model.** A related, narrower form: an object model whose implementation is a
value model, for example a `Store#InMemory` value implementation of an object model `Store`. It is sound with
*boxing*, as in C#, where a struct used through an interface is copied into an object that has identity:

* Viewed through its exact type (`Store#InMemory`), the value follows value rules: it can be copied, compared by
  contents, deduped, cached, and sent remotely. Viewed through the model type (`Store`), it follows object-model rules.
* Using the value as the model type boxes it: from then on it has its own identity.
* A mutable value moves when it is converted (`*Store#InMemory` to `*Store`), and must not be held anywhere else. This
  avoids C#'s pitfall, where mutating through the interface changes the boxed copy but not the original.
* An immutable value can be boxed without moving, since neither side can change. Each conversion creates a new
  identity, so two conversions of the same value are not `same` as `Store`.
* Turning an immutable value into a mutable one needs an explicit `copy`, as everywhere else.
* A `Store` can never be used as a `Store#InMemory`: that would allow copying an object.
* Value models cannot declare `end`, so a boxed value has nothing to end.

Deferred because the test-double case already works without it: the fake can itself be an object model.

### Effect keys

**Status:** candidate. Makes effects safe to repeat, so that vajrams with global effects can be retried, hedged and
resumed.

* The runtime provides an injectable **effect key** for each logical call. It is derived from the request and the
  call's [call path](#call-path), so it is the same for every attempt of that call: retries, hedged attempts, and runs
  resumed after a crash or a `~~` suspension.
* Models that perform effects (an HTTP POST, a payment client, a message producer) accept the key and send it with the
  effect. The receiving system records the keys it has seen and ignores duplicates. This turns a call that may run
  more than once into an effect that happens exactly once.
* A vajram that sends every global effect with its effect key may declare itself [idempotent](#idempotency), so it can
  be retried and hedged again.

Use cases:

* **Unknown outcome.** A payment POST times out, or the connection drops during a commit. The caller cannot tell
  "failed" from "succeeded, but the response was lost". With the key, it can retry safely.
* **Crash recovery and `~~` resume.** The process sends the effect, then crashes before recording that it did. On
  resume, the call runs again, and the receiver ignores the duplicate.
* **Hedging a call with effects** for latency.
* **At-least-once message delivery.** A consumer that processes the same message twice.
* **Retries by the application's own clients** (a mobile app resending a request, a user clicking twice). Such a retry
  is a new request, so the key must include a request key supplied by the client.

### Write-only references

**Status:** candidate. Written against an earlier draft of the memory model, which had read (`r`, written `-T`) and
read-write (`rw`, written `-*T`) references. The current [Memory model](#memory-model) has no reference types: it has
immutable and mutable borrows. Whether `w` returns as a borrow mode is an open question.

#### What it is

A write-only reference (`w`) is a third kind of reference to a place (a model field, a local, or a facet slot). Through
it the holder can change the place but can never observe its contents.

"Observe" covers everything the holder gets back from an operation: its return value and any error it raises. The
implementation of an operation may read the place internally, for example to find the end of a list. Nothing it reads
may reach the holder. A `w` reference can be dropped without being written.

#### Write operations

Only write operations can be called through a `w` reference. A type declares which of its operations are write
operations, and the compiler checks each declaration: the operation returns nothing derived from the place's contents,
and it cannot fail for a reason that depends on them.

Built-in types have this fixed set:

| Operation                  | Write operation? | Reason                                                 |
|----------------------------|------------------|--------------------------------------------------------|
| Overwrite the place        | yes              | returns nothing about the old value                    |
| `List` append              | yes              | returns nothing, not even the new index                |
| `Set` add                  | yes              | does not report whether the element was already there  |
| `Map` put                  | yes              | does not return the previous value                     |
| `List` set at an index     | no               | an out-of-bounds error reveals the length              |
| insert, remove, and others | no               | depend on or reveal the contents                       |

* **Errors count as reads.** A bounded list whose append fails when full reveals its size. A write operation is either
  infallible or fails only for reasons unrelated to the contents.
* User models and object models (for example a message producer) declare their own write operations under the same
  check.

#### Sharing

* Concurrent dependency calls (see [References across awaits](#references-across-awaits)) may each receive a `w`
  reference to the same place. Each reference stays live for its whole call, across every await in it. No holder can
  read, so no holder can see the place change under it.
* A write operation must not suspend. It runs from start to finish before any other operation starts, so concurrent
  holders never interleave inside one.
* Sharing needs all holders to run in one sequential scope, in which the runtime never runs two operations at the same
  time. Interleaving at awaits is allowed. Across sequential scopes (for example across threads), a `w` reference is
  **unique**: while one exists, no other reference of any kind to that place, or to any part or parent of it, may exist.
* A reference to a field or element counts as a reference to its whole parent.
* A `w` reference is never live at the same time as an `r` or `rw` reference to the same place. A call receiving `w`
  and a call receiving `r` or `rw` to the same place must be ordered by the developer.

The compiler checks these rules statically against the facet graph, not source order.

#### Ordering of shared writers

Write operations differ in whether their order changes the result:

* Appends commute up to order: in any order, the list ends up with the same elements.
* `Set` adds commute fully.
* `Map` puts commute when their keys differ. The compiler treats them as commuting only when it can prove this.
* Overwrites commute with nothing. An overwrite after appends discards them.

Shared writers may be left unordered by the facet graph only if all their operations commute with each other.
Otherwise the compiler requires a graph edge between them.

When unordered appends run in an order decided at runtime, the relative order of elements from different writers is
unspecified. Elements from one writer keep that writer's order. A reader must not depend on the order across writers.
If it needs to, the developer orders the writers in the graph.

A first-wins choice between writers does not need shared overwrites. The `or` operator expresses it as a single write
(`result = a or b`).

#### Slot state and the read check

The compiler tracks whether a place holds a valid value: `uninit`, `init` or `maybe-init`.

* A write makes the place `init`. When branches merge, the weaker state wins, so a write on only one branch gives
  `maybe-init`. A loop that may run zero times does the same.
* A model place is `init` when every field is `init`. A field with a default, and a `T?` field (which defaults to
  `nil`), counts as initialized from the start. Only required fields without a default need to be written.
* A collection place (`List`, `Set` or `Map`) starts empty and counts as `init`, so an append never meets an `uninit`
  place.
* Every read of the place must be ordered in the facet graph after every writer whose writes it must see. Each read
  takes a fresh `r` reference, which is stable for its own lifetime.
* **Converting a place to a read** is a compile error unless the place is `init`. Conversion points are: taking an `r`
  reference, passing the place to something that reads it, and calling `make` on it. The error names the path on which
  the write might not happen.
* Not writing is fine if nothing reads the place afterwards. A failed vajram discards its slots, so no check applies.
* The check is conservative and can reject correct code when branches are correlated. An explicit fallback at the
  conversion point (for example `slot.orElse(fallback)`) makes the place `init` without relying on a write.

#### Calls

A caller cannot see inside the callee, so it relies on the callee's signature.

* A plain `w` parameter means the callee *may* write. After the call the place is `maybe-init`.
* A guaranteed form (syntax undecided, written `w!` here) means the callee writes on every successful path. The compiler
  checks the callee body against it, and the caller sees `init` after the call.
* A read of the place that depends on a soon or later dependency must wait for that dependency to complete in the facet
  graph.

#### Variance

Reference kinds differ in variance with respect to the type they refer to:

| Kind | Variance      | Reason                                    |
|------|---------------|-------------------------------------------|
| `r`  | covariant     | values are only taken out                 |
| `w`  | contravariant | values are only put in                    |
| `rw` | invariant     | both happen, so neither direction is safe |

Models are specifications with several implementations (`Type#default`, `Type#Json`, ...), and an implementation is a
subtype of its model. Because `w` is contravariant, a `w Order` can be passed where a `w Order#Json` is expected: the
callee only writes `Order#Json` values, and a place that accepts any `Order` can hold them. The reverse is not allowed. A
`rw` reference needs an exact type match. Contravariance also holds for appends: a callee that appends `Dog` values
through a `w List<Dog>` can be given a `w List<Animal>`.

#### What it enables

* **Construction in place.** With a guarantee that a slot is written before it is read, a callee can build a large model
  or buffer directly where the caller wants it. No default fill, move or copy is needed. Rust cannot express this
  safely: `&mut MaybeUninit<T>` needs `unsafe` and relies on discipline.
* **Sound polymorphism over model implementations.** A producer of a specific implementation can write into a slot
  declared with the model type, so callers do not need slots of the exact implementation type.
* **No read dependency.** The callee cannot observe the previous contents, so its result cannot depend on them. The
  compiler can drop writes that are overwritten and can reorder or parallelize writes more freely. In the facet graph a
  write creates no read-after-write edge, so more facets can run independently.
* **Reactive writers to one destination.** Several facets can append to the same list or producer buffer as each one
  becomes ready, without exclusive access and without waiting for a join.
* **A fit with facets.** A facet is a slot assigned once, and a write reference is the same idea made explicit.

#### Limits and open questions

* Memory safety does not depend on this feature. Sharing is safe because no holder can read.
* It is not yet verified that Krystex runs concurrent dependency calls in one sequential scope. If it can run them on
  different threads, shared `w` references need write operations that are safe across threads.
* Appends from different threads to one destination are not covered. They need a hand-off, such as moving a
  scope-local buffer into a multi-producer channel whose single consumer owns the destination. The channel's
  correctness is a trusted runtime claim that the type system cannot check.
* References cannot be element types of collections or fields of models. A `List<w X>` would need to be linear, so that
  taking an element out moves it.
* Syntax for the guaranteed form (`w!` or an annotation on `w`) is undecided.
* Without the guaranteed-write contract, the variance rule and shared commuting writes, `w` is only an `rw` with fewer
  abilities and should not be added.
