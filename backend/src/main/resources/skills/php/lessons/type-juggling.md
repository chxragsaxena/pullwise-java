# == converts types before comparing

## Why it exists
PHP's `==` coerces its operands, so values you would expect to differ can compare equal (`"abc" == 0` was true in
older PHP, `"1e3" == "1000"` is true). That has caused real authentication bypasses, such as comparing password
hashes with `==`.

## The rule
Use `===` and `!==`, and `hash_equals` for secrets and hashes. Report `==` or `!=` between values whose types can
differ, especially tokens, hashes, passwords or IDs from the request.

## Common mistakes
```php
if ($_GET['token'] == $storedToken) { grantAccess(); }
```

## Better
```php
if (hash_equals($storedToken, (string) $_GET['token'])) { grantAccess(); }
```

## Try it yourself
Could a differently typed or formatted value make this comparison true?
