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
Always use the simplest solution.

---

### YAGNI
YAGNI stands for "you aren't gonna need it": don't implement something until it is necessary.
Do not build based on assumptions, do not add functions those aren't used.

---

### Make illegal states unrepresentable
A type that represents multiple kinds of data with different properties by validating the required fields in the constructor or factory methods is illegal.
Use separate types for each kind of data.

Reasons:
- The IDE doesn't know which constructor we used. It will show nullability warnings.
- We blindly trust the correctness of the constructor validations.
