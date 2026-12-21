# Compare with === unless you mean to coerce

## Why it exists
`==` converts its operands before comparing: `0 == ""`, `"1" == 1` and `null == undefined` are all true. The
result depends on rules few people remember, so a comparison can pass or fail for the wrong reason.

## The rule
Use `===` and `!==`. Report a `==` or `!=` between values that could have different types. `x == null` used on
purpose to test for both null and undefined is a known idiom; do not report it.

## Common mistakes
```js
if (req.query.page == 0) { /* also true for "" and "0" */ }
```

## Better
```js
if (Number(req.query.page) === 0) { /* explicit about the conversion */ }
```

## Try it yourself
What are the types on each side of the comparison? Would any other type give the same answer?
