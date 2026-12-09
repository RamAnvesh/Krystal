grammar Keka;

@header {
package com.flipkart.krystal.keka;
}

program
    : keka_file
    ;

// Every declaration is written `name: Type`, with its annotations after the colon, so that names line up
// at the left (e.g. `` productId: `batched string ``).

keka_file: package_decl imports_decl* top_level_file_element+ ;

top_level_file_element: vajram_def | type_def | model_def;

// `vajram*` declares a vajram with an effect: it changes state outside its own scope.
vajram_def : annotation* VAJRAM MUTATION? ID inputs_decl output_decl injection_decl? permissions? '{' (computed_facet)* output_block'}' ;

type_def : annotation_def;

// A model: all data is a model. Every model declares its kind with an annotation: `val (a value
// model) or `obj (an object model, which has identity); an object model may also be `MustConsume.
// Fields
// are separated by `;` (a trailing `;` is allowed), may carry annotations and a constant default,
// and may be errable (`T?`: a value, an error or nil).
// A tagged union (`union) lists its variants in braces instead: `Card;` names an existing model, and
// `Cash(amount: int64);` or `Unknown();` declares a model inside the union.
// An error model is declared with `err` in place of `model` (`err NotFound(id: string)`, or
// `` `union err StatementError { NotFound; TooLate(); } ``): it is always a value model.
model_def: annotation* (MODEL | ERR) ID (LPAREN model_field_list? RPAREN | LCURLY union_variant_list? RCURLY);

union_variant_list: union_variant (SEMI union_variant)* SEMI?;

union_variant: ID (LPAREN model_field_list? RPAREN)?;

model_field_list: model_field (SEMI model_field)* SEMI?;

model_field: ID COLON annotation* nowType (ASSIGN annotation_value)?;

// A custom annotation definition, e.g. `` `target(kinds = [VAJRAM]) `type table(name: string, indexed: bool = false) ``.
// Its parameters are compile-time constants (see annotation_value); a trailing comma is allowed and
// an annotation with no parameters is a marker annotation, and its parentheses are optional.
annotation_def: annotation* BACKTICK TYPE ID (LPAREN annotation_def_field_list? RPAREN)?;

annotation_def_field_list : (annotation_field COMMA)* annotation_field COMMA? ;

package_decl: annotation* PACKAGE qualifiedName SEMI;

imports_decl: IMPORT (VAJRAM | MODEL | TYPE | BACKTICK TYPE) ID FROM qualifiedName SEMI;

qualifiedName: ID ('.' ID)*;

computed_facet : dependency_declaration | field;

field : ID COLON annotation* type FANOUT? ASSIGN expr SEMI;

dependency_declaration: ID COLON annotation* type FANOUT? ASSIGN dependency_invocation ;

dependency_invocation : FANOUT? ID '(' (dep_input_resolver SEMI)* dep_input_resolver? ')' (ERRABLE func_call)? annotated_logic_block* SEMI ;

annotated_delegatable_logic_block: annotation* completion_time logic_block;

annotated_logic_block: annotation*  logic_block;

logic_block: '{' statement* yield_statement? '}';

lambda_block: (var_use (COMMA var_use)* ARROW )? annotation* completion_time '{' statement* yield_statement '}';

var_use: ID ERRABLE?;

completion_time: (SOON | LATER)?;

visibility: PUBLIC | PRIVATE;

inputs_decl: IN ? '(' inputs_list? ')';

inputs_list : (input_declaration COMMA)* input_declaration ;

annotation_field: ID COLON annotation* annotation_field_type (ASSIGN annotation_value)?;

// A batched input is marked with the `batched annotation, not a #grouper.
input_declaration: ID COLON annotation* input_type;

injection_decl: 'inject' '(' injections_list?')';

output_decl: OUT annotation* type;

injections_list : (injection_declaration COMMA)* injection_declaration ;

injection_declaration: ID COLON annotation* injection_type;

grouper: HASH ID;

annotation: BACKTICK ID annotation_param_list?;

annotation_param_list : '(' ((annotation_arg COMMA)* annotation_arg COMMA?)? ')' ;

// An argument is named (`table(name = "x")`), or a single unnamed value (`bindInputsBy(POS)`).
annotation_arg: (ID ASSIGN)? annotation_value;

// Annotation arguments and parameter defaults must be compile-time constants, since compiler plugins
// read them before anything runs: literals, arrays, `+`/`mul` over constants, and named constants
// (enum constants, type references). No variables, calls or `new`. `mul` binds tighter than `+`.
annotation_value
    : annotation_value MUL annotation_value
    | annotation_value PLUS annotation_value
    | annotation_value_atom
    ;

annotation_value_atom
    : STRING_LITERAL
    | NUM_LITERAL
    | bool
    | annotation_array
    | qualifiedName
    | LPAREN annotation_value RPAREN
    ;

annotation_array: '[' (annotation_value (COMMA annotation_value)* COMMA?)? ']';

permissions: PERMIT callers?;

// Who may call a vajram: named vajrams, or a level - private (the same file), package (the same
// package, the default without a `permit callers` clause), module (the compilation unit), public.
callers: CALLERS (annotation* ID (COMMA annotation* ID)* | (annotation* (PUBLIC | PRIVATE | PACKAGE | MODULE)));

// A leading `*` makes the declared value mutable (recursively): `*T x` on an input is a mutable
// borrow, and on a facet or local a mutable value.
nowType
    : MUTATION? non_param_type ('<' ((nowType COMMA)* nowType COMMA?)? '>')? (ERRABLE err_domain?)?
    | MUTATION? '[' nowType ']'
    ;

type
    : MUTATION? non_param_type ('<' ((type COMMA)* type COMMA?)? '>')? (completion_suffix err_domain?)?
    | MUTATION? '[' type ']'
    ;

// An errable type's error domain, after its `?`, `~` or `~~`: `<NotFound, Unavailable>` (closed),
// `<>` (no local errors), `<err>` (open: any error) or `<_>` (inferred).
err_domain: '<' (err_domain_entry (COMMA err_domain_entry)* COMMA?)? '>';

err_domain_entry: ERR | ID (DOT ID)?;

input_type: nowType;

injection_type: nowType;

// Annotation parameters are constants: a primitive or string, or a list of those. (Enums and entities
// will be added here once the language can declare them.)
annotation_field_type: annotation_scalar_type | '[' annotation_field_type ']';

annotation_scalar_type: ID | STRING;

completion_suffix : ERRABLE | SOON | LATER ;

// `ID grouper` is a type generated for another vajram, e.g. `getFriends#req`.
non_param_type: ID grouper?
              | STRING
              | VOID
              | grouper
              ;

dep_input_resolver: dep_input_resolver_stat | dep_input_resolver_func;

dep_input_resolver_stat: (ID COMMA)* ID ASSIGN FANOUT? (resolver_value COMMA)* resolver_value;

// `*x` lends `x` to the dependency as a mutable borrow; the marker makes the possible change visible
// at the call site. Without it, the value is passed as an immutable borrow (or moved, for an `own
// input of a must-consume type).
resolver_value: MUTATION? expr;
dep_input_resolver_func: (ID COMMA)* ID ASSIGN FANOUT? '{' statement* yield_statement '}';

yield_statement: (YIELD (expr COMMA)* expr SEMI | (expr COMMA)* expr);

output_block: OUT? annotated_delegatable_logic_block | OUT dependency_invocation;

bool: TRUE | FALSE;
statement: assign_stat|err_stat;

// `err new OutOfRange(rating = r);` fails the element with an error model's value. (At the top of a
// file, `err` declares an error model instead.)
err_stat: ERR expr SEMI;
assign_stat: (local_declaration ASSIGN)? expr SEMI;

// A local variable may carry a completion marker (e.g. `x: Map<K, V>~`), unlike an input.
local_declaration: ID COLON annotation* type;

// Alternatives are listed from tightest to loosest binding: postfix accessors, then prefix `not`, then
// `mul div rem`, `+ sub`, the ordering comparisons, `isa` (a union's variant test, `p isa Card`, which may
// bind the variant's value, `p isa c: Card`, only as an `if` arm's condition), `eq` and `same`, `and`,
// `or`. A `not` written before a comparison operator negates that comparison (`a not eq b` is
// `not (a eq b)`). `eq` is semantic equality; `same` is physical sameness (contents for a value,
// identity for an object).
expr: var_use
    | STRING_LITERAL
    | NUM_LITERAL
    | FLOAT_LITERAL
    | bool
    | LPAREN expr RPAREN
    | func_chain
    | expr accessor func_chain
    | expr accessor ID
    | expr '::' ID
    | NOT expr
    | expr op=(MUL | DIV | REM) expr
    | expr op=(PLUS | SUB) expr
    | expr NOT? op=(LT | LE | GT | GE) expr
    | expr NOT? ISA (ID COLON)? ID
    | expr NOT? op=(IS_EQ | SAME) expr
    | expr op=AND expr
    | expr op=OR expr
    | new_model
    | if_expr
    | HASH? func_call_in_output_logic
    | NEW HASH? func_call_in_output_logic
    | grouper
    | array_expr
    ;

// Creates a model by naming its fields, e.g. `new Money(amountMinor = 5; currency = usd)`. A model
// declared inside a union is named through it: `new Payment.Cash(amount = 5)`, `new Payment.Unknown()`.
new_model: NEW ID LPAREN model_arg (SEMI model_arg)* SEMI? RPAREN
         | NEW ID DOT ID LPAREN (model_arg (SEMI model_arg)* SEMI?)? RPAREN
         ;

// A conditional: arms of `condition) { block }`, tried in order, then `else { block }` (required
// unless the arms are an exhaustive `isa` test). With one arm, the condition is any bool. With
// several, the first is `subject op operand` and each later arm gives only a new operand for the same
// subject and operator: `if (score ge 8) {..} 4) {..} else {..}`,
// `if (s isa c: Circle) {..} r: Rect) {..} _: Unknown) {..}`. In an `isa` test, a later arm `v)` or
// `_)` with no type is a catch-all for the remaining variants.
// Handling an errable value: `if (r? isa err { n: NotFound) {..} e) {..} } s: Statement) {..} nil) {..}`.
// The arms are the value's (`s: Statement)`, or `v)` for the whole value), one `err { ... }` group of
// error arms, and `nil)`.
if_expr: IF LPAREN ID ERRABLE ISA handle_arm+ (ELSE logic_block)?
       | IF LPAREN (if_condition RPAREN logic_block)+ (ELSE logic_block)?
       ;

handle_arm: ERR LCURLY (if_condition RPAREN logic_block)+ RCURLY
          | if_condition RPAREN logic_block
          ;

// `r: Rect`: a later arm of an `isa` test, naming a variant and its binding (`_` for none). An error
// arm may name a model declared inside an error union: `f: SettingError.Forbidden`.
// Anything else is an expression.
if_condition: ID COLON arm_type | expr;

arm_type: ID (DOT ID)? | STRING;

model_arg: ID ASSIGN expr;

array_expr: '[' (expr COMMA)* expr? ']';

accessor : (SOON | ERRABLE | DOT | SOON DOT | ERRABLE DOT | SOON ERRABLE DOT | SOON ERRABLE);

func_chain: (func_call_in_output_logic accessor)* func_call_in_output_logic;

func_call_in_output_logic: ID ( param_list | annotated_delegatable_logic_block );

func_call: ID (param_list | annotated_logic_block );

// Arguments are named (`f(a = 1; b = x)`, the default) or positional (`f(1, x)`, for a vajram declared
// `bindInputsBy(POS) and for methods); a call never mixes the two.
param_list : '(' (named_arg (SEMI named_arg)* SEMI? | (expr COMMA)* expr COMMA?)? ')' ;

named_arg : ID ASSIGN expr ;

NOT : 'not' ;
IF : 'if' ;
ISA : 'isa' ;
ELSE : 'else' ;
ARROW : '->' ;
ASSIGN : '=' ;
PLUS : '+';
// `*` marks mutability (`*T x`, and `*x` to lend a mutable borrow); multiplication is `mul`.
MUTATION : '*';
COMMA : ',' ;
COLON : ':' ;
SEMI : ';' ;
LPAREN : '(' ;
RPAREN : ')' ;
LCURLY : '{' ;
RCURLY : '}' ;
HASH : '#' ;

IS_EQ : 'eq' ;
SAME : 'same' ;
MUL : 'mul' ;
SUB : 'sub' ;
DIV : 'div' ;
REM : 'rem' ;
LT : 'lt' ;
LE : 'le' ;
GT : 'gt' ;
GE : 'ge' ;
AND : 'and' ;
OR : 'or' ;
VAJRAM : 'vajram' ;
TYPE : 'type' ;
MODEL : 'model' ;
NEW : 'new' ;
IN: 'in';
OUT: 'out';
ERR: 'err';
YIELD: 'yield';
FROM: 'from';

PUBLIC: 'public';
PRIVATE: 'private';
MODULE: 'module';
PERMIT: 'permit';
CALLERS: 'callers' ;
PACKAGE: 'package';
IMPORT: 'import';

FANOUT : '...';
ERRABLE: '?';
SOON : '~';
LATER : '~~';
DOT: '.';
BACKTICK: '`';

// A leading `-` belongs to the literal; there is no unary minus on expressions.
FLOAT_LITERAL : '-'? [0-9]+ '.' [0-9]+ ([eE] [+-]? [0-9]+)? | '-'? [0-9]+ [eE] [+-]? [0-9]+ ;
NUM_LITERAL : '-'? [0-9]+ ;
TRUE : 'true' ;
FALSE : 'false' ;
STRING: 'string' ;
VOID: 'void' ;
STRING_LITERAL:     '"' (~["\\\r\n])* '"';
ID: [_] | [a-zA-Z][a-zA-Z_0-9]* ;
LINE_COMMENT: '//' ~[\r\n]* -> skip;
WS: [ \t\n\r\f]+ -> skip ;
