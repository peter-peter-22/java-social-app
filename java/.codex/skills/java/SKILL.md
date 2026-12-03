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