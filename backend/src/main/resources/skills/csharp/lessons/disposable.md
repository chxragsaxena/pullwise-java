# Dispose what you create

## Why it exists
Types that implement `IDisposable` hold unmanaged resources: files, sockets, database connections. If nothing
calls `Dispose`, they stay open until the garbage collector gets to them, which may be long after you ran out.

## The rule
Wrap such objects in a `using` statement or declaration. Report an `IDisposable` (a stream, `SqlConnection`,
`HttpResponseMessage`, `StreamReader`) that is created and never disposed in the code shown.

## Common mistakes
```csharp
var reader = new StreamReader(path);
var text = reader.ReadToEnd();
```

## Better
```csharp
using var reader = new StreamReader(path);
var text = reader.ReadToEnd();
```

## Try it yourself
Which line closes this resource if an exception is thrown halfway?
