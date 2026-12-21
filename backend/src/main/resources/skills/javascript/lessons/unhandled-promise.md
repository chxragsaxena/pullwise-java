# Give every promise somewhere to send its failure

## Why it exists
A promise that rejects with nobody listening becomes an unhandled rejection. In Node it can crash the process; in
a browser it fails silently and the user sees nothing happen.

## The rule
Every promise needs a `.catch(...)`, an `await` inside `try`/`catch`, or a caller that handles it. Report only a
promise whose result is dropped and whose failure is visibly unhandled in the code shown.

## Common mistakes
```js
function save(order) {
  api.post("/orders", order).then(() => toast("Saved")); // a failed request vanishes
}
```

## Better
```js
async function save(order) {
  try {
    await api.post("/orders", order);
    toast("Saved");
  } catch (err) {
    toast(`Could not save: ${err.message}`);
  }
}
```

## Try it yourself
If the request in your change failed right now, what would the user see?
