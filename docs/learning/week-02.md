# Week 2: the concepts behind the code

Week 2 adds transfers between accounts. A transfer looks simple (take money from one account,
add it to another), but it is where most of the hard problems of a banking backend appear:
several requests at the same moment, retries after a timeout, and partial failures. This
file explains each concept the code uses, in the order a request meets them.

## 1. What a transfer request goes through

```
POST /api/transfers   Authorization: Bearer ...   Idempotency-Key: 6f1c...
{"fromAccountNumber":"...","toAccountNumber":"...","amount":250.00,"note":"rent"}
```

1. Spring Security checks the JWT; the customer ID comes from the token.
2. Bean Validation checks the body: 12-digit account numbers, amount positive with at most
   two decimals, note at most 100 characters. Failure is a 400.
3. `TransferService` checks the `Idempotency-Key` header (required, at most 64 characters).
4. `TransferService` asks `TransferExecutor.findExisting`: has this customer already used this
   key? If so, return the stored result (a replay) without moving money again.
5. Otherwise `TransferExecutor.execute` runs **one database transaction**:
   - find the two account IDs (the source must belong to the caller, or it is a 404),
   - lock both account rows, **lower ID first**,
   - insert the `transfers` row and flush it (the unique key on the idempotency key is
     checked here, before any money moves),
   - debit the source (422 if the balance is too low), credit the destination,
   - two ledger entries, both pointing at the transfer.
6. If another request with the same key won a race, the insert fails with a duplicate key;
   `TransferService` catches it and returns the winner's result as a replay.
7. Response: 201 for a new transfer, 200 plus `Idempotent-Replayed: true` for a replay.

## 2. `@Transactional` and why it lives in a separate bean

`@Transactional` does not change your method. Spring wraps the bean in a **proxy**; the proxy
starts the transaction, calls your method, then commits (or rolls back on a runtime
exception). This has two consequences that interviewers like to ask about:

- **Self-invocation skips the proxy.** If `TransferService.transfer()` called its own
  `this.execute()`, the call would go straight to the object, not through the proxy, and no
  transaction would start. That is why the transactional work is in its own bean,
  `TransferExecutor`, which `TransferService` calls from outside.
- **The method must be public** (and the class not final) for the proxy to intercept it.

Why is `TransferService` itself *not* transactional? Because it has to catch the duplicate-key
error and then read the winner's transfer. If the catch were inside the same transaction,
that transaction would already be marked rollback-only by the failed insert, and the read
would happen inside a broken transaction. Catching outside means the failed transaction is
fully rolled back first, and `findExisting` runs in a fresh one.

## 3. Race conditions: lost updates and check-then-act

Two requests run at the same time, each on its own thread and database connection:

```
T1: read balance 500        T2: read balance 500
T1: 500 >= 400, ok          T2: 500 >= 400, ok
T1: write 100               T2: write 100        -> 800 paid out of 500
```

This is a **check-then-act race**: the check ("enough money?") and the action ("subtract")
are separate steps, and another transaction acts in between. The same pattern appears in the
idempotency check ("has this key been used?" then "insert"). Only two things fix it: make the
others wait (a lock), or let the database reject the loser (a constraint).

## 4. Pessimistic locking: `SELECT ... FOR UPDATE`

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select a from Account a where a.id = :id")
Optional<Account> findByIdForUpdate(Long id);
```

Hibernate turns this into `select ... from accounts where id=? for update`. MySQL (InnoDB)
gives the transaction an **exclusive (X) lock** on that row until commit or rollback. Any
other transaction that asks for the same lock waits. So T2 reads the balance only after T1
has committed, sees 100, and fails with "insufficient funds". The overdraft test proves it:
500 in the account, ten threads each take 100, exactly five succeed.

**Pessimistic** means "assume a conflict and wait first". It is the right choice when
conflicts are likely and a retry is expensive or confusing for the user (a payment).

## 5. Optimistic locking: `@Version`

`Account` also has a `@Version` column. Every update becomes
`update accounts set balance=?, version=version+1 where id=? and version=?`. If another
transaction changed the row since we read it, zero rows match and Hibernate throws
`ObjectOptimisticLockingFailureException`. Nothing waits; the loser fails and must retry.

**Optimistic** means "assume no conflict and check at the end". It suits rarely contested
data. Here it is a safety net: the row lock already serialises transfers, and the version
check catches any future code path that changes an account without taking the lock. Its
failure is mapped to 409 "please retry".

## 6. Deadlocks and lock ordering

A transfer locks two rows. Suppose A sends to B while B sends to A:

```
T1 (A->B): lock A ... wants B        T2 (B->A): lock B ... wants A
```

Each holds what the other needs; neither can continue. InnoDB detects the cycle, rolls one
transaction back with error 1213 ("Deadlock found when trying to get lock"), and Spring
throws `CannotAcquireLockException`.

The fix is a **global lock order**: every transaction locks the lower account ID first. Then
T1 and T2 both start with A; the second one waits at its first lock and never holds B.
A cycle needs someone to hold a "later" lock while waiting for an "earlier" one, which the
rule makes impossible. This is the textbook deadlock-prevention technique (it breaks the
"circular wait" condition), and the planted-bug check showed what happens without it: half of
40 opposite transfers died.

## 7. Foreign keys also lock (the surprise of week 2)

Planted bug 2 removed `FOR UPDATE` but kept `@Version`. I expected optimistic-lock failures.
Most failures were deadlocks instead. The reason:

- When you insert a row that has a foreign key (`transfers.from_account_id` and
  `transfers.to_account_id` refer to `accounts`), InnoDB checks that the parent row exists
  and puts a **shared (S) lock** on it, so it cannot be deleted before you commit.
- Two transfers between the same accounts both get S locks on both account rows (S locks do
  not block each other).
- Each then runs `update accounts ...`, which needs an X lock. An X lock must wait for every
  other transaction's S lock to go away. Each waits for the other: a deadlock.

`FOR UPDATE` avoids it because it takes the X lock **at the start**, before the insert; the
later S lock on a row you already hold exclusively costs nothing. Lesson: in InnoDB,
"read, then update" is a deadlock risk whenever something in between takes shared locks.
Lock what you are going to change, first.

## 8. Idempotency keys

A mobile client sends a transfer; the network drops before the response arrives. Did the
money move? The client cannot know, so it retries. Without protection, the customer pays
twice.

The client generates a unique key (a UUID) per *intended* transfer and sends it in the
`Idempotency-Key` header, the same key on every retry. The server:

- stores the key with the transfer, with `UNIQUE (customer_id, idempotency_key)`,
- on a repeat with the same request, returns the original result (200, replayed),
- on a repeat with a **different** request (other amount or account), answers 409: the key
  has been reused by mistake, and silently returning the old transfer would hide that.

The key is unique **per customer**, so two customers who pick the same key do not collide.
Two layers make it correct: the `findExisting` lookup handles normal retries cheaply, and the
unique constraint plus the catch handles retries that arrive at the same moment (planted bug 3
showed the lookup alone is not enough).

## 9. N+1 queries and fetch joins

A statement page shows 20 ledger entries, each with its transfer reference. With a lazy
`@ManyToOne transfer`, Hibernate runs 1 query for the page, then 1 more for each entry's
transfer: 21 queries. That is the **N+1 problem**.

`left join fetch e.transfer` loads the entries and their transfers in one query (`left`,
because deposits have no transfer). With paging, Spring Data also needs a `countQuery`
without the fetch, because "count(*) ... join fetch" is not valid.

## 10. Status codes: 400, 404, 409, 422

- **400** the request itself is malformed (missing field, wrong format, same account twice).
- **404** an account that does not exist *or belongs to someone else* (no information leak).
- **409** a conflict with the current state: an idempotency key reused for a different
  request, or a concurrent change (please retry).
- **422** the request is well-formed but the business rule says no: insufficient funds.
  Retrying the same request will not help until the balance changes.

## 11. How the concurrency tests work

```java
ExecutorService pool = Executors.newFixedThreadPool(8);
CountDownLatch start = new CountDownLatch(1);
// each task: start.await(); then call transferService.transfer(...)
start.countDown();   // release all threads at once
```

- The latch makes all threads start together, so they really overlap. Without it, threads
  start one after another and the race rarely happens.
- Each task records success or the exception; the test asserts on the collected results
  (no exception allowed, exactly five failures, exactly one non-replay, and so on).
- After the threads finish, the test reads the database with `JdbcTemplate` and checks the
  invariants directly: the sum of ledger entries equals the balance, and the balances are
  what arithmetic says. Checking invariants catches bugs that the individual results miss.
- The tests are **not** `@Transactional`: a test transaction would hold every change on one
  connection, and the threads would not see each other's work.
- A concurrency test can pass by luck. Planted bugs answered that worry: each of the three
  races was caught on the first run.
