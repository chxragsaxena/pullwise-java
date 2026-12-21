# async void cannot be awaited and its exceptions escape

## Why it exists
An `async void` method gives the caller nothing to wait on or catch. An exception thrown inside it is raised on
the synchronization context and can crash the process, and tests cannot tell when it finished.

## The rule
Return `Task` (or `Task<T>`). The one legitimate use of `async void` is an event handler. Report an `async void`
method that is not an event handler.

## Common mistakes
```csharp
public async void SaveOrder(Order order)
{
    await repository.SaveAsync(order);
}
```

## Better
```csharp
public async Task SaveOrderAsync(Order order)
{
    await repository.SaveAsync(order);
}
```

## Try it yourself
If `SaveAsync` throws, who finds out?
