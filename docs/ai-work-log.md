# AI work log

## Implementation chat

The user's prompt, following the shared chat link and the attached plan, was:

> can you implement it? let me know if you have any questions?

The user also said to distinguish instructions in attached documents from their request. The attachment served as the requirements and design reference. The shared chat was reviewed after the initial implementation and confirmed the requested ZIP delivery.

Codex's first response in the implementation chat:

> I’ll read the implementation plan and shared chat, then check the workspace to see how the requested changes fit.

Codex generated the initial implementation, tests, and project documentation in this chat. The plan's proposal for Java 21, Spring JDBC, PostgreSQL, Flyway, Compose, and Thymeleaf was retained. The executable acceptance harness uses Python's standard library and Compose's PostgreSQL client in place of the proposed Java harness, so running the end-to-end tests requires no host JDK. It runs in an isolated Compose project and checks database state directly.

The implementation chat contains the original prompt, tool actions, test results, and final response. This file records what was used and changed during this implementation pass. The [shared planning chat](https://chatgpt.com/share/6b1baafb-f370-83e8-9500-47214872c241) preserves the earlier discussion about requirements, Spring and PostgreSQL, JDBC versus JPA, and how to reset the demo and the test stack.

## Verification during implementation

- The Maven Wrapper ran six validation tests and nine PostgreSQL integration tests, including injected write failures and a real lock timeout.
- The Compose acceptance run passed all eleven concurrency scenarios and verified real PostgreSQL lock waits for both backend sessions. It also passed the lost-response test after restarting both backends with the database volume intact.
- The original assignment PDF was inspected after implementation to cross-check the required business behavior, acceptance scenarios, and interview deliverables.
