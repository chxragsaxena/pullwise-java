# A base class that is deleted through a pointer needs a virtual destructor

## Why it exists
If you delete a derived object through a base pointer and the base destructor is not virtual, only the base part is
destroyed. The derived part's destructor never runs, which leaks resources and is undefined behaviour.

## The rule
Declare `virtual ~Base() = default;` in any class that has virtual functions and is used polymorphically. Report a
class with virtual functions and a non-virtual (or missing) public destructor, when derived classes exist or the
class is clearly meant as a base.

## Common mistakes
```cpp
struct Shape {
    virtual double area() const = 0;
};
```

## Better
```cpp
struct Shape {
    virtual ~Shape() = default;
    virtual double area() const = 0;
};
```

## Try it yourself
If someone does `delete shapePtr`, which destructors run?
