# An exception you ignore is a bug you hide

## Why it exists
An empty `catch` block turns a failure into silence. The program carries on in a state nobody checked, and the
real error surfaces later, far from its cause, with no trail.

## The rule
Handle the exception, log it with its stack trace, or rethrow it wrapped. If ignoring it is deliberate, say why in
a comment and catch only the specific exception. Report a `catch` that does nothing, or only prints nothing useful.

## Common mistakes
```java
try {
    cache.refresh();
} catch (Exception e) {
}
```

## Better
```java
try {
    cache.refresh();
} catch (IOException e) {
    log.warn("cache refresh failed, serving stale data", e);
}
```

## Try it yourself
If this `catch` ran in production, how would anyone find out?
