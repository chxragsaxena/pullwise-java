# Every unsafe block is a promise you must be able to explain

## Why it exists
Inside `unsafe`, the compiler stops checking memory safety and trusts you. If the promise is wrong, the result is
undefined behaviour: corrupted memory that may only show up much later.

## The rule
Keep `unsafe` blocks small, and put a `// SAFETY:` comment above each one saying why the conditions hold. Report
an `unsafe` block, or `unsafe fn`, with no such explanation, or one that does far more than the unsafe operation.

## Common mistakes
```rust
let first = unsafe { *ptr };
```

## Better
```rust
// SAFETY: `ptr` came from `Box::into_raw` above and has not been freed or aliased.
let first = unsafe { *ptr };
```

## Try it yourself
Could you convince a reviewer, in one sentence, that this is sound?
