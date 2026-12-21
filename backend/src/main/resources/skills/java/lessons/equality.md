# == compares references, equals compares values

## Why it exists
For objects, `==` asks whether two variables point at the same object. Two equal strings are often different
objects, so `==` can be false when the text matches, and true only by accident of string interning.

## The rule
Compare `String`, boxed numbers (`Integer`, `Long`) and other objects with `equals`. Report a `==` or `!=`
between two such values. Comparing to `null`, or primitives such as `int`, with `==` is correct.

## Common mistakes
```java
if (user.getRole() == "admin") { grantAccess(); }
```

## Better
```java
if ("admin".equals(user.getRole())) { grantAccess(); }
```

## Try it yourself
Are both sides primitives or references? If references, do you mean "the same object" or "equal contents"?
