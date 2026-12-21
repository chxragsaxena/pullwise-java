# Do not hold a lock while you wait

## Why it exists
A `std::sync::Mutex` guard held across an `.await` stays locked while the task is suspended. Other tasks that need
the lock block their threads, which can deadlock the runtime, and the guard usually makes the future non-`Send`.

## The rule
Copy what you need out of the lock and drop the guard before awaiting, or use an async-aware mutex such as
`tokio::sync::Mutex` when you must hold it across a wait. Report a guard that is still alive at an `.await`.

## Common mistakes
```rust
let mut state = self.state.lock().unwrap();
let data = fetch(url).await;      // the lock is held during the network call
state.cache.insert(url, data);
```

## Better
```rust
let data = fetch(url).await;
self.state.lock().unwrap().cache.insert(url, data);
```

## Try it yourself
Between the `lock()` and the end of the scope, is there an `.await`?
