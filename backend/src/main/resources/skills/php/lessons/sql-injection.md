# Never build SQL from request data

## Why it exists
When a query is assembled with `.` or string interpolation, a value that contains SQL becomes part of the
command. `x' OR '1'='1` then returns every row, and worse input can change or delete data.

## The rule
Use prepared statements with bound parameters (PDO or mysqli) and pass values separately. Report SQL built by
concatenating or interpolating `$_GET`, `$_POST`, `$_REQUEST`, a cookie or another variable that traces back to
the request.

## Common mistakes
```php
$result = $db->query("SELECT * FROM users WHERE email = '" . $_POST['email'] . "'");
```

## Better
```php
$stmt = $db->prepare("SELECT * FROM users WHERE email = ?");
$stmt->execute([$_POST['email']]);
```

## Try it yourself
Where does each value in the query string come from?
