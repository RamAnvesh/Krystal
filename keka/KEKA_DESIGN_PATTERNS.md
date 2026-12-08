# Keka Design Patterns

Patterns for designing APIs with the features of the [Keka language](KEKA_LANGUAGE_SPEC.AI.md). They are conventions, not
language features: the compiler does not require them.

## Makers

A **maker** is an ordinary vajram that constructs a value of a model in one particular way. A model can offer several
makers, one for each way of building it.

* For a value model, a maker returns the constructed value. Its `start` is pure, so it does not matter which block runs
  it. Returning the value copies nothing: [destination passing](KEKA_LANGUAGE_SPEC.AI.md#scopes) allocates it directly in
  the caller's scope.
* For an object model, a maker returns the constructed resource. For a
  [must-consume](KEKA_LANGUAGE_SPEC.AI.md#must-consume-types) model, returning it transfers ownership, and with it the
  obligation to consume it, to the caller.
* A `` `obj `` maker can also return a configuration value instead, and let the caller construct the resource in its
  own block.

```keka
vajram moneyFromText(textNotation: string) out Money~ { ... }                  // "150 INR"
vajram moneyFromDb(currency: string) out Money~ inject (db: DB) { ... }

vajram beginTransfer(...) out *Transaction~ { ... }                           // the caller must commit or roll back
vajram transferTxConfig(...) out TxConfig~ { ... }                            // no transaction exists yet

vajram transfer(...) out void~ {
  tx: *Transaction = beginTransfer(...);
  ...
  out { tx.commit(); }
}
```
