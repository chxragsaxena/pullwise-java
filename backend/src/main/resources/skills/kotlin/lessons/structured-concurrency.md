# Coroutines should belong to something that can cancel them

## Why it exists
`GlobalScope.launch` starts work that nobody owns. It keeps running after the screen or request that started it
is gone, cannot be cancelled with its parent, and its failures are easy to lose.

## The rule
Launch coroutines in a scope tied to a lifecycle: `viewModelScope`, `lifecycleScope`, a request-scoped
`CoroutineScope`, or a `coroutineScope { }` block. Report `GlobalScope.launch` or `GlobalScope.async` in
application code.

## Common mistakes
```kotlin
fun onSave() {
    GlobalScope.launch { repository.upload(data) }
}
```

## Better
```kotlin
fun onSave() {
    viewModelScope.launch { repository.upload(data) }
}
```

## Try it yourself
What cancels this work if the user leaves the screen?
