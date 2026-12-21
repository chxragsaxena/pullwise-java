# Let an object own its memory

## Why it exists
When a raw pointer from `new` or `malloc` is freed by hand, every early return, `throw` and forgotten branch is a
chance to leak it or free it twice. The compiler cannot help.

## The rule
In C++, hold heap memory in `std::unique_ptr`, `std::shared_ptr` or a container, so it is released automatically.
Report `new`/`delete` or `malloc`/`free` pairs managed by hand in C++ code, or a path that leaves allocated memory
unreleased.

## Common mistakes
```cpp
Widget* w = new Widget();
if (!w->init()) return false;   // leaks w
delete w;
```

## Better
```cpp
auto w = std::make_unique<Widget>();
if (!w->init()) return false;   // released automatically
```

## Try it yourself
List every way this function can exit. Does each one release the memory?
