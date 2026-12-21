# Escape data on its way into HTML

## Why it exists
Echoing request data straight into a page lets an attacker add their own markup and scripts (cross-site
scripting). The browser cannot tell your HTML from theirs.

## The rule
Escape output with `htmlspecialchars($value, ENT_QUOTES, 'UTF-8')`, or use a template engine that escapes by
default. Report request data (`$_GET`, `$_POST`, `$_REQUEST`, cookies, or values read back from the database that
users wrote) printed into HTML without escaping.

## Common mistakes
```php
echo "<h1>Hello " . $_GET['name'] . "</h1>";
```

## Better
```php
echo "<h1>Hello " . htmlspecialchars($_GET['name'], ENT_QUOTES, 'UTF-8') . "</h1>";
```

## Try it yourself
What would the page do if `name` were `<script>alert(1)</script>`?
