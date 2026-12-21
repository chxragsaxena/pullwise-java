# Rescue what you can handle, not everything

## Why it exists
`rescue Exception` also catches `SystemExit`, `Interrupt` and `NoMemoryError`, so the program cannot be stopped
cleanly. A bare `rescue` with an empty body hides the failure and lets the code carry on as if it had worked.

## The rule
Rescue the specific error classes you can handle, usually `StandardError` subclasses, and log or re-raise.
Report `rescue Exception`, or a rescue whose body does nothing with the error.

## Common mistakes
```ruby
begin
  sync_orders
rescue Exception
end
```

## Better
```ruby
begin
  sync_orders
rescue Net::ReadTimeout => e
  logger.warn("order sync timed out: #{e.message}")
  retry_later
end
```

## Try it yourself
If this rescue fired in production, where would the error show up?
