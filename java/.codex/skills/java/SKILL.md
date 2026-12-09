---
name: java
description: "Apply generic Java coding conventions for implementation, refactoring, and review: use Lombok to reduce boilerplate, use JSpecify for null-safety annotations, and prioritize short, simple code."
---

# Java

Apply these conventions to generic Java implementation, refactoring, and code-review tasks.

## Guidelines

- Use Lombok to remove routine boilerplate such as accessors, constructors, builders, and value-object methods when it
  keeps the design clear.
- Use JSpecify annotations, prioritize the usage of package-info.java to apply @Nullmarked to the whole package. Direct @Nullmarked annotation is the second option. Avoid the @Nonnull annotation.
- Prefer the shortest clear implementation. Avoid unnecessary abstractions, indirection, duplication, and ceremony.
- Follow the repository's existing Java, framework, naming, formatting, and dependency conventions when they are more
  specific.
- The code must follow the hexagonal architecture.
- When logging, use the lombok `@Slf4j` annotation. Avoid the manual creation of the logger and `IO.println`. 

## Clean code principles

Only the principles that are easier to miss are listed here.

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

### Make illegal states unrepresentable
A type that represents multiple kinds of data with different properties by validating the required fields in the constructor or factory methods is illegal.
Use separate types for each kind of data.

Reasons:
- The IDE doesn't know which constructor we used. It will show nullability warnings.
- We blindly trust the correctness of the constructor validations.
