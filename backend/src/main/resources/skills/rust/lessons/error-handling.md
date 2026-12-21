# unwrap is a panic waiting for the unlucky input

## Why it exists
`unwrap()` and `expect()` turn an `Err` or `None` into a panic that ends the thread or the program. In a service,
one bad request or one missing file then takes down more than it should.

## The rule
Propagate errors with `?`, handle them with `match`, or give a default with `unwrap_or`. Report `unwrap` or
`expect` on a `Result` or `Option` that depends on input, I/O, parsing or the network, in non-test code. Tests, and
values that were just checked on the line above, are fine.

## Common mistakes
```rust
let port: u16 = std::env::var("PORT").unwrap().parse().unwrap();
```

## Better
```rust
let port: u16 = std::env::var("PORT")
    .map_err(|_| Error::MissingPort)?
    .parse()
    .map_err(|_| Error::BadPort)?;
```

## Try it yourself
What input would make this `unwrap` panic, and who controls it?
