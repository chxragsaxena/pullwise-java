# Know how big the destination is before you copy

## Why it exists
`strcpy`, `strcat`, `sprintf` and `gets` write until the source ends, not until the destination is full. A longer
input overwrites neighbouring memory, which is how most remote code execution bugs begin.

## The rule
Use bounded functions (`snprintf`, `strncpy` with explicit termination, `strlcpy`) or `std::string` and
`std::vector`, and check lengths first. Report an unbounded copy into a fixed-size buffer when the source can be
longer than the buffer (input, arguments, files, the network).

## Common mistakes
```c
char name[16];
strcpy(name, argv[1]);
```

## Better
```c
char name[16];
snprintf(name, sizeof name, "%s", argv[1]);
```

## Try it yourself
What is the longest the source can be, and how large is the destination?
