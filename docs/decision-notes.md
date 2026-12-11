# Decision notes

**Coordinate through PostgreSQL.** A campaign row lock serializes competing writes to its balance. An amount check followed by an unlocked update can approve two holds against the same funds. A JVM lock covers one process only. Row locking limits write throughput on a hot campaign but permits writes on unrelated campaigns to progress independently.

**Use a globally unique reservation ID.** A retry must replay the outcome even if a response was lost. Use a primary key on the ID and `INSERT ... ON CONFLICT DO NOTHING`. This lets a losing cross-campaign insert read the committed winner without continuing in a failed SQL transaction. The first successful insert binds the immutable campaign and amount. A decline binds the ID too.

**Keep the balances and reservation records in one transaction.** Stored counters give a constant-cost balance read. Constraints enforce the balance bounds, while tests reconcile the counters independently against held and captured records. The first write rolls back if the second fails. A transaction commits before the API acknowledges success. After a lost response, a retry sees the committed outcome and leaves the balances unchanged.

**Acquire the campaign lock before reading the state for a transition.** The initial lookup gives the immutable campaign ID. After locking the campaign, re-read the reservation. A concurrent capture and release serialize at the lock, so the second action sees the terminal state and conflicts. Repeating the winning action is safe.

**Use Spring JDBC and Flyway.** JDBC makes the SQL, lock order and affected rows visible. Flyway serializes schema changes and runs seed data once. A Hibernate implementation could use the same locking protocol with pessimistic locks and careful flush timing. Calculating totals directly from records is another option that avoids stored counters at the cost of larger reads as history grows.

**Test the boundary that matters.** Use PostgreSQL and two independently running backends for concurrency. To distinguish client overlap from actual database contention, hold a test lock and inspect both backend sessions in PostgreSQL before releasing it. Test rollback by injecting failures after the transaction's first write and test replay across backends after restarting both processes.

**Expose a read-only operator dashboard.** A server-rendered page shows balances and filterable reservation records in one consistent database snapshot. Operators can use the documented HTTP commands for writes. The demo assumes a fixed budget per campaign, full-amount capture, and a trusted localhost operator.

**Measure before changing the concurrency model.** If a single campaign saturates its row lock, measure lock wait and transaction duration first. Batching may reduce lock acquisitions. Any partitioned or escrow-based design must prevent overspending across partitions and still enforce global ID uniqueness.
