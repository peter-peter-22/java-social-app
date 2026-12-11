# General AI agent benchmarks

- [BARE refactoring benchmark](https://www.blueoptima.com/resources/llm-rankings)
- [Openrouter usage top list](https://openrouter.ai/rankings)
- [Openrouter cost per session](https://openrouter.ai/rankings#session-cost)
- [Openrouter model comparison](https://openrouter.ai/compare/xiaomi/mimo-v2.6-pro/deepseek/deepseek-v4.1-flash-1017)

# Promising but untested models
- Tencent-hy4-flash: cheap and performant
- Mimo-v2.6-flash: smaller mimo-v2.6-pro
- Kimi 3.1 pro: high intelligence score, slightly cheaper than other frontier models
- GLM 5.3: intelligent, significantly more costly than the flash models

# Recorded capabilities

---

## Grok-4.7

- Strong planning and refactoring skills.
- Can handle long horizon planning and complex problems.
- Cannot handle long context when acting.
- Expensive.

### Details

Created the full refactoring of the media service prototype without significant issues.

When implementing a plan and the context reaches 200k-300k total tokens, the model
makes many mistakes.

Tested with high reasoning, default compaction, and the Cline CLI.
Using it on medium/low reasoning, reducing the compaction threshold
could, or using the Grok build CLI would possibly improve the long context issue.

Fixing complex errors those require repeated attempts, e.g., docker permission issues
cost a lot and the result is often un-maintainable overcomplicated code that needs refactoring.

### Acts 

- Planning and implementation in the media service prototype. (success)
- Planning in the media service. (success, created the largest plan about the full refactor)
- Coding in the media service. (fail, writes messy code when the context is long)

---

## Mimo-v2.6-pro

- Surprisingly good coding and planning skills.
- Cheap.
- Can handle long context.

### Details

Rarely adds over-complicated tests or needless features.
Apart from the manual image format validation in the image transformer tests, there are
no recorded mistakes.

Used with high and medium reasoning.

### Acts

- Planning in the media service. (success)
- Coding in the media service. (success, minor over-complications)
- Simplifying and refactoring. (success)
- Refactoring a problematic update in the media service. The largest session so far that crashed Cline. 1.8M in, 42k out, $1.58 cost. (success)

---

## Deepseek-v4.1-1017

- The same as Mimo v2.6 with minor differences.
- Long messages, but high reasoning must be used regardless. It does too much mistakes at medium.
- Multiple critical mistakes when planning database schema.
- Notices the issues when questioned, higher reasoning reduces the mistake rate.

### Details

Repeatedly tried to add needless overcomplication by retrying the transformation worker
with message outbox records when the upload session already failed.

The sessions seem slightly faster than Mimo-v2.6-pro but no reliable measuring was made.

The tokens are cheaper than mimo-v2.6-pro, but the long outputs negate this. 

### Acts
- Planning in the media service. (success, tends to pick up needless objectives)
- Coding in the media service. (success)
- Simplifying and refactoring. (success)
- Adding the message queue to the media service. 570k in, 69k out, $2.18 cost. (success) 
- Planning the post+user+media database schema and domain models. Assumed each variant is a separate attachment, used a shared domain model for posts+replies+quotes. Identified and fixed the problems when questioned. Medium reasoning. (works only if I know what is wrong)

---

## Muse-spark-1.3-contributor
- The same as mimo-v2.6-pro with minor differences.
- Short messages (on medium reasoning)
- All chats are recorded, limited to open source projects.

### Details

No recorded mistakes yet.

The short plans and responses are faster to read.

### Acts
- Planning in the media service. (success)
- Coding in the media service. (success)
- Refactoring the image transformation tests. (success)

---

## Gpt-6.1-sol
- Tends to overcomplicate planning without focusing on the goal.
- Can implement plans but has significant issues with clean code.

### Acts
- Used for one planning session where it produced a critically overcomplicated plan that does not address the main goal. 
- Implemented the plan about fixing the shared content types in the media service. (success, minor clean code issues: hard-coded the default content type 2 times, failed to recognize the shared logic with the default content type of the upload, causing 3 hard-coded default content types.)

---

## Kimi-3.1-pro
- Good at planning, knows the clean coding and database conventions without reading them.
- Minor inaccuracies.
- Writes short plans and summaries.

### Acts
- Created a plan for the user+post+media database schema and domain models. The plan found the correct user and media schema. The reposts were considered textless quotes instead of a separate edge table, this would cause complications. (mostly success) 
  - The post, reply, and quote shared the domain model. The nullability was checked by factory methods, causing unwanted nullable fields on read. (fail)
  - This was made in an empty chat without inspecting the project.
- Planned the user and post read shape. (success)
---
