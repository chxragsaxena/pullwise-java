# Never hand untrusted text to code or markup APIs

## Why it exists
`innerHTML`, `document.write` and `eval` treat a string as markup or code. If any part of it comes from a user, a
URL or a request, an attacker can run script in your page (cross-site scripting) or on your server.

## The rule
Untrusted data goes in with `textContent`, DOM APIs or a templating layer that escapes. Report only a flow you
can see in the code: data from a request, URL, form or storage reaching one of these sinks.

## Common mistakes
```js
el.innerHTML = `<p>Hello ${params.get("name")}</p>`;
```

## Better
```js
const p = document.createElement("p");
p.textContent = `Hello ${params.get("name")}`;
el.append(p);
```

## Try it yourself
Where does each interpolated value come from? Could a stranger control it?
