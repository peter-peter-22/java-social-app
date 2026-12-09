## Clean code guide

## General principles
These principles apply to any programming language. 
They explain what needs to be achieved from a high level.
SOLID and DOP provide more specific guidelines about how to achieve them.

[Full list of java programming principles.](https://java-design-patterns.com/principles/)

---

### KISS
Keep it simple, stupid.
Most systems work best if they are kept simple rather than made complex.

Why
- Less code takes less time to write, has less bugs, and is easier to modify.
- Simplicity is the ultimate sophistication.
- It seems that perfection is reached not when there is nothing left to add, but when there is nothing left to take away.

---

### YAGNI
YAGNI stands for "you aren't gonna need it": don't implement something until it
is necessary.

Why
- Any work that's only used for a feature that's needed tomorrow, means losing effort from features that need to be done for the current iteration.
- It leads to code bloat; the software becomes larger and more complicated.

How
- Always implement things when you actually need them, never when you just foresee that you need them.

---

### DRY
Don't repeat yourself.

Every piece of knowledge must have a single, unambiguous, authoritative
representation within a system.

Each significant piece of functionality in a program should be implemented in
just one place in the source code. Where similar functions are carried out by
distinct pieces of code, it is generally beneficial to combine them into one by
abstracting out the varying parts.

---

### Minimise Coupling
Coupling between modules/components is their degree of mutual interdependence;
lower coupling is better. In other words, coupling is the probability that code
unit "B" will "break" after an unknown change to code unit "A".

Why
- A change in one module usually forces a ripple effect of changes in other modules.
- Assembly of modules might require more effort and/or time due to the increased inter-module dependency.
- A particular module might be harder to reuse and/or test because dependent modules must be included.
- Developers might be afraid to change code because they aren't sure what might be affected.

---

## SOLID principles

The solid principles tell how to minimize the coupling, how to keep the code changeable without causing too much additional work.

[Full list of SOLID principles with examples.](https://www.baeldung.com/solid-principles)

---

### Single Responsibility
A class should care about a single domain/infrastructure concept.
A class should have only one reason to change.

### Open for Extension, Closed for Modification
Extend a class with inheritance or composition.
Do not modify a class unless the existing functionality needs to be changed.

### Liskov Substitution
A class should be able to replace instances of its subtypes without altering the correctness of the program.
This means if a different subtype does not work, then the method must require only the right subtype.

### Interface Segregation
A class should not be forced to implement interfaces it does not use.
So, larger interfaces should be split into smaller ones when we don't need all of their methods.

### Dependency Inversion
A class should depend on abstractions, instead of concrete (infrastructure) classes where possible.

---

## Data oriented programming (DOP)

---

### Make illegal states unrepresentable
A type that represents multiple kinds of data with different properties by validating the required fields in the constructor or factory methods is illegal.
Use separate types for each kind of data.

Reasons:
- The IDE doesn't know which constructor we used. It will show nullability warnings.
- We blindly trust the correctness of the constructor validations.

Local example:
The post, reply and quote have separate types instead of a shared type with constructor validations.

Source: https://inside.java/2024/06/03/dop-v1-1-illegal-states/

---