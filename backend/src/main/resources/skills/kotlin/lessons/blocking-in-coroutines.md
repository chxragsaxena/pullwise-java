# Blocking calls stall every coroutine on the thread

## Why it exists
Coroutines share a small pool of threads. A blocking call such as `Thread.sleep`, a synchronous network or file
read, or `runBlocking` inside a coroutine freezes its thread, and every other coroutine waiting for it.

## The rule
Use suspending equivalents (`delay`, suspending clients) or move blocking work to `withContext(Dispatchers.IO)`.
Report a blocking call inside a `suspend` function or a coroutine builder that is not wrapped that way.

## Common mistakes
```kotlin
suspend fun load(): String {
    Thread.sleep(500)
    return URL(address).readText()   // blocks the thread
}
```

## Better
```kotlin
suspend fun load(): String = withContext(Dispatchers.IO) {
    URL(address).readText()
}
```

## Try it yourself
Which dispatcher runs this function, and what else is waiting on it?
