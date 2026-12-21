# Do not block a thread waiting for async work

## Why it exists
`.Result`, `.Wait()` and `.GetAwaiter().GetResult()` block the calling thread until a task finishes. In a web
request or a UI that can deadlock, and under load it burns threads that could be serving other requests.

## The rule
Make the caller `async` and `await` the task. Report `.Result` or `.Wait()` on a `Task` in code that is not
`Main` and not a test.

## Common mistakes
```csharp
public Order Get(int id)
{
    return repository.GetAsync(id).Result;
}
```

## Better
```csharp
public async Task<Order> GetAsync(int id)
{
    return await repository.GetAsync(id);
}
```

## Try it yourself
What else could run on this thread while the task is pending?
