<!--TODO Keka->Rust compiler memory allocation readme -->
<!--TODO Are Arena needed in generated Rust code? -->
<!--TODO User-declared operator vajrams (`operator(add), `operator(eq) with `operator(hash), ...): not implemented in the compiler yet; until then `eq is always the derived equality -->
<!--TODO Errors, follow-ups: `err` as the any-error type (`cause: err`); raise delegation errors at runtime (deadlines, Unavailable, ...); value arms naming a union's variants in `if (x? isa ...)`; a nonlocal error no arm names panics instead of failing the element; flow checks into inputs and model fields only trace values passed by name -->
