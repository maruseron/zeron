# Zeron guidance for AI agents

Zeron is not a re-skin of a language you already know. This file has two parts: corrections for
priors that are wrong, and a router for capabilities your prior language may not have. Follow the
corrections over habits imported from other languages.

## `let mut` controls reassignment, not mutation

`let` and `let mut` decide whether the name can be reassigned. They say nothing about whether the
value behind the name can change.

- `let mut x = 0; x = 1;` reassigns the name. This is what `let mut` is for.
- `let x: &Array<Int> = values; x[0] = 1;` mutates through a reference without `let mut`.
- `let mut x: &Array<Int> = values;` is usually wrong: the type already allows mutation, and the
  name is not reassigned.

Mutation permission comes from the type: `&T` and `&Array<T>` allow writes through that reference,
and `mut` members allow mutation through a receiver. Adding `let mut` never adds that permission,
and `let` never removes it.

If you are coming from Rust: Rust requires `let mut` to mutate an owned value (`values.push(x)`),
because its borrow checker ties mutation to a mutable binding. Zeron has no borrow checker and does
not use binding mutability for this. In Zeron, `let mut` is never required to mutate a value.

## `&T` grants permission, not exclusivity

Zeron has no borrow checker. `&T` means "code using this reference may mutate"; it does not mean
the reference is unique. Other names may alias the same value and observe changes made through it.
A read-only `T` restricts that name only; it does not freeze the value.

## Prefer `let`

Use `let` unless the name is assigned again later. A `let mut` that is never reassigned is reported
as `ZR3022`, and the fix is to remove `mut`. A build run with `--deny-warnings` turns that advice
into a failure, so do not ignore it.

## Capability router

Your prior language may *lack* a facility rather than disagree about it. Do not assume a facility is
absent because your source language has no equivalent. Before implementing a workaround, check this
table. The full machine-readable registry ships as `agent/capabilities.txt`, and each chapter ships
under `guide/`.

| If you are about to… | Consider | Read |
| --- | --- | --- |
| monomorphize, or write one wrapper per type | rank-2 let-bound generic function values | `guide/14-lambdas-and-function-values.md` |
| duplicate an algorithm for each container | higher-kinded abstraction with `admits` | `guide/30-higher-kinded-abstractions.md` |
| recover a type argument through an interface or visitor | contracts, bounds, and named witnesses | `guide/20-generic-bounds-and-witnesses.md` |
| hand-write equality, hashing, or encoders | derived contract implementations | `guide/38-contract-derivation.md` |
| encode failure as `null` or a sentinel | `Option`, `Result`, and raised effects | `guide/19-option-and-result.md`, `guide/22-raised-effects.md` |
| thread cleanup or close through manually | `scoped`, `once`, and `borrow` | `guide/26-resource-management.md` |
| build a collection with an accumulator loop | for-expressions and comprehensions | `guide/16-for-expressions.md` |
| model alternatives with flags or class hierarchies | sum types, products, and newtypes | `guide/17-sum-types-and-products.md` |
| chain `instanceof` and a catch-all `throw` | exhaustive pattern matching | `guide/18-pattern-matching.md` |
| hand-write a comparator or operator helpers | structural equality and operator overloading | `guide/21-equality-and-ordering.md`, `guide/31-operator-overloading.md` |
| eagerly build intermediate arrays | generators and the iteration protocol | `guide/46-generators-and-iteration.md` |
| spawn threads and join them manually | structured concurrency | `guide/43-structured-concurrency.md` |
