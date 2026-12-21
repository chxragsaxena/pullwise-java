# !! turns a compile-time check into a crash

## Why it exists
Kotlin's types say which values can be null so the compiler can protect you. `!!` overrides that: it asserts the
value is not null and throws `NullPointerException` if you are wrong.

## The rule
Handle null explicitly with `?.`, `?:`, `let`, or an early return. Report a `!!` on a value that comes from
outside (a map lookup, a platform call, user input, a parse) where null is a real possibility.

## Common mistakes
```kotlin
val name = users[id]!!.name   // crashes when the id is unknown
```

## Better
```kotlin
val name = users[id]?.name ?: return notFound(id)
```

## Try it yourself
What produces this value, and can it ever be null at runtime?
