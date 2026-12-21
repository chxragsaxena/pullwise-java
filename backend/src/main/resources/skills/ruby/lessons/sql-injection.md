# Never build SQL by interpolating values

## Why it exists
When a query is assembled with `#{}` or `+`, a value that contains SQL becomes part of the command. A name like
`x'; DROP TABLE users; --` then runs as code instead of being stored as data.

## The rule
Use placeholders or hash conditions and let the database layer quote the values. Report SQL (in `where`,
`find_by_sql`, `execute`) built by interpolating or concatenating a variable that can come from a request.

## Common mistakes
```ruby
User.where("name = '#{params[:name]}'")
```

## Better
```ruby
User.where("name = ?", params[:name])
User.where(name: params[:name])
```

## Try it yourself
Where does each interpolated value come from? Could a stranger control it?
