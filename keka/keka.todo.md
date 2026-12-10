<!--TODO Keka->Rust compiler memory allocation readme -->
<!--TODO Are Arena needed in generated Rust code? -->
<!--TODO User-declared operator vajrams (`operator(add), `operator(eq) with `operator(hash), ...): not implemented in the compiler yet; until then `eq is always the derived equality -->
<!--TODO Errors, follow-ups: `err` as the any-error type (`cause: err`); raise delegation errors at runtime (deadlines, Unavailable, ...); value arms naming a union's variants in `if (x? isa ...)`; a nonlocal error no arm names panics instead of failing the element; flow checks into inputs and model fields only trace values passed by name -->
<!--TODO Revisit `skipIf on dependencies and delegated outputs: its syntax and semantics under the new vj syntax -->
<!--TODO Provider resolver blocks (`provider { ... }`) still use `yield` to provide several values; decide their form now that `yield` is gone -->
<!--TODO Annotation parameters and arguments still use `,`; decide whether they follow the `;` (named) / `,` (positional) rule -->
