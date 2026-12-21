# Let the language close what you open

## Why it exists
Streams, readers, connections and statements hold operating-system resources. If an exception skips the
`close()` call, they leak until the process runs out of handles.

## The rule
Open anything that implements `AutoCloseable` in a try-with-resources statement. Report a resource that is
opened and closed manually, or not closed at all, in the code shown.

## Common mistakes
```java
BufferedReader in = new BufferedReader(new FileReader(path));
String line = in.readLine(); // an exception here leaves the file open
in.close();
```

## Better
```java
try (BufferedReader in = new BufferedReader(new FileReader(path))) {
    String line = in.readLine();
}
```

## Try it yourself
Add a `throw` right after the resource is opened. Does it still get closed?
