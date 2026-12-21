# One query per item turns a page into hundreds of queries

## Why it exists
Calling an association inside a loop makes ActiveRecord run one query for the list and one more for each item. A
page that shows 100 rows then makes 101 queries, and slows down as the data grows.

## The rule
Load the associations up front with `includes`, `preload` or `eager_load`. Report a loop over records that reads
an association or runs a query on each pass, where the code does not load it beforehand.

## Common mistakes
```ruby
Order.all.each do |order|
  puts order.customer.name   # a query per order
end
```

## Better
```ruby
Order.includes(:customer).each do |order|
  puts order.customer.name
end
```

## Try it yourself
How many queries does this run for 1 order? For 1,000?
