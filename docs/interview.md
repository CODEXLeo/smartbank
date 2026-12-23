# Presenting smartbank

This file grows every week. Practise the pitches out loud; read the answers, then say them
in your own words rather than memorising them.

## The 30-second version (week 1)

> smartbank is a banking backend in Spring Boot. Customers register, log in with a JWT, open
> accounts and see their balance and statement. The core idea is that money is handled
> exactly: BigDecimal everywhere, a ledger table with one row per movement, and a balance
> that can only change through a method that also writes the ledger row, in the same
> transaction, so the two can never disagree. MySQL constraints back that up. It is tested
> against a real MySQL in Docker with Testcontainers. Transfers lock both accounts in a fixed
> order and need an idempotency key, so two requests at the same moment cannot overdraw an
> account or pay twice, and concurrency tests with 8 threads prove it. Next is AI to
> categorise transactions, using a local model and only where rules fail.

## The two-minute version

1. **Problem.** A bank app must never lose or invent money, and customers must only ever see
   their own data.
2. **Money.** `BigDecimal` and `DECIMAL(19,2)`, never `double`. The balance has no setter:
   `credit` validates the amount, builds the ledger entry with the new balance, and only then
   changes the balance. Ledger rows are insert-only, with the balance after each one.
3. **Safety in the database too.** `CHECK (balance >= 0)`, `CHECK (amount > 0)`, unique email
   and account number. If Java ever had a bug, MySQL would refuse the row.
4. **Security.** BCrypt passwords; a signed JWT with the customer ID; Spring Security checks
   it on every request. The customer ID always comes from the token, never the URL.
   Someone else's account is a 404, so the API never confirms an account exists, and a bad
   login gives the same message for a wrong password and an unknown email.
5. **Schema.** Flyway migrations own the schema; Hibernate only validates it at start-up.
6. **Tests.** Unit tests for the rules, and integration tests of the whole application against
   MySQL 8.4 in Docker, including a forged token and someone else's account.
7. **A real problem I solved.** On Windows, the test database container took longer to start
   than Testcontainers waits. The container log timestamps showed 100 seconds of disk work;
   putting the test database in memory took start-up from over two minutes to 20 seconds.

## Questions you should expect (week 1)

**Why BigDecimal and not double?**
`double` is binary floating point; it cannot store 0.1 exactly, so `0.1 + 0.2` gives
`0.30000000000000004`. For money that is a real error that adds up. `BigDecimal` stores exact
decimal values. I also limit amounts to two decimal places and normalise them, so 100 and
100.00 are the same. My unit test shows both results side by side.

**Why is there no `setBalance`?**
Because then any code could change the balance without a ledger entry, and the two could
disagree. The only way to change it is `credit` (and `debit` next), which returns the ledger
entry for that change. The service saves both in one transaction.

**Why store the balance at all, if the ledger has every movement?**
Reading a balance is the most common operation; summing the whole history each time gets
slower as it grows. Storing both is standard, and keeping them in one transaction keeps them
consistent. `balance_after` on each entry also gives statements a running balance for free.

**What does `@Transactional` do in `open`?**
It runs the method in one database transaction: inserting the account and its opening
deposit entry either both happen or neither does. If anything throws a runtime exception,
Spring rolls the transaction back. Spring does this through a proxy around the service, so
it only applies when the method is called from outside the class.

**Why is `register` NOT transactional?**
Two sign-ups with the same email can both pass the "exists?" check. The database's unique
constraint stops the second insert. Inside a transaction, that failure would mark the whole
transaction rollback-only and appear as a confusing error at commit. Without one, the
repository call has its own transaction, so I can catch the failure right there and return
a clean 409.

**Why Flyway, and why `ddl-auto=validate`?**
Flyway applies versioned SQL scripts from the repository, so every database (mine, the test
container, production) ends up with exactly the same schema, and the history is reviewable.
`validate` makes Hibernate check at start-up that the entities match the tables, and refuse
to start if they don't, instead of silently changing tables like `update` would.

**How does your JWT authentication work?**
At login I check the password against its BCrypt hash and issue a token signed with HMAC-SHA256.
It contains the customer ID, the issuer, and an expiry 15 minutes later. On every other
request, Spring Security's resource-server filter verifies the signature, expiry and issuer
before my controller runs. The server keeps no session.

**Is the JWT encrypted? Can a customer change it?**
Not encrypted: the payload is only Base64URL-encoded, so anyone can read it, which is why it
holds no secrets. But it is signed. Changing any character breaks the signature, and the
server rejects it with 401. I have a test that takes a real token, edits its payload and
checks for the 401.

**Why HS256 and not RS256?**
HS256 uses one shared secret to sign and to verify. Here the same application does both, so
that is enough. RS256 uses a private key to sign and a public key to verify, which is right
when other services must verify tokens without being able to create them. That is what my
Ecom project does.

**Why do you disable CSRF?**
CSRF exploits the browser automatically attaching cookies to a request from another site. My
API reads the token from the `Authorization` header, which a browser never adds on its own,
so a forged request has no credentials. In Ecom, tokens are in cookies, so CSRF protection is on.

**Why 404 and not 403 for someone else's account?**
A 403 confirms that the account number exists. A 404 looks exactly like a number that does
not exist, so the API reveals nothing. Same idea for login: one message for a wrong password
and an unknown email.

**How do you stop a customer reading another customer's account?**
The customer ID is never taken from the request. It comes from the verified token, and the
query itself filters by it: `findByAccountNumberAndCustomerId`. There is no code path that
loads an account by number alone for a customer request. A test logs in as a second customer
and gets 404 for the first customer's account and statement.

**What is `@Version` for?**
Optimistic locking. Hibernate adds `WHERE version = ?` to the update and increments it. If
two requests loaded the same account and both try to save, the second update matches no row
and fails, instead of overwriting the first one's change silently.

**What is `open-in-view` and why turn it off?**
With it on, Spring keeps the database session open until the response is written, so lazy
relationships can trigger queries from the controller or JSON serialisation, which hides N+1
problems. Off, every query happens inside a service method, where I can see it.

**Why Testcontainers instead of H2?**
H2 is a different database. It accepts things MySQL rejects and the other way round (types,
`CHECK` constraints, SQL syntax), so tests can pass on H2 and fail in production.
Testcontainers runs the real MySQL 8.4 in Docker, so my tests use the same database, the same
Flyway scripts and the same constraints as the real application.

**What was the hardest problem this week?**
The integration tests kept timing out on Windows. I read the first error rather than the
last: first, no Docker engine at all; then, with Docker running, the container was "started
but not accessible". Testcontainers printed the container logs, and their timestamps showed
MySQL spending 100 seconds just writing its system tables, against a 120-second limit. I put
the test database's data directory in memory with tmpfs: start-up went from over two minutes
to 20 seconds. Only raising the timeout would have hidden the cause; the timestamps showed me
what to fix.

**Is this a real bank? Does it connect to real bank accounts?**
No. It is a simulated core-banking backend: the kind of system a bank runs internally, with
its own database, and the money in it is not real. It cannot touch real accounts, and should
not: in India, account data is shared through RBI's Account Aggregator framework, where a
licensed aggregator carries the data with the customer's consent between regulated
institutions only, and payments need a bank or a licensed payment provider on NPCI's network.
What the project does model is the hard part of a bank's own system: exact money, a ledger
that cannot drift from the balance, ownership checks and concurrent transfers. In a
real deployment the transactions would come from the bank's core system, or, for a fintech,
from Account Aggregator data with the customer's consent.

**Then what real problem does it solve?**
The engineering problems every bank has: money must be exact; the balance and the history
must always agree; customers must only ever see their own data; a failure must never leave
money half-moved; two operations at the same moment must not overdraw an account. And, with
the AI part, a problem customers see every day: statement lines like
`UPI/P2M/4829XX/ZOMATO-PG` are unreadable, so the app turns them into categories and answers
questions such as "how much did I spend on food last month?"

**How do you know your tests actually test anything?**
I planted bugs, one at a time, predicted which tests would fail, and checked:
- Ownership filter removed (any customer could read any account by its number): only
  `cannotSeeSomeoneElsesAccount` failed, 200 instead of 404. All unit tests passed, because
  the bug is in the query, which only the integration test exercises.
- Zero amounts allowed in `credit`: only the two zero cases of the unit test failed. All
  integration tests passed, because the API never sends a zero to `credit` and MySQL's
  `CHECK (amount > 0)` would reject one anyway. So the unit test is the only layer that
  checks that rule directly.
- Password check removed from login: only `badLoginsLookTheSame` failed, 200 instead of 401.
  Every other test uses the right password, so without that one negative test the bug
  would have shipped with every test green.

Each prediction matched. Together they show why I keep both kinds of test: each bug was
caught by exactly one layer, and a different layer each time.

## Questions you should expect (week 2: transfers)

**Walk me through a transfer.**
The controller passes the request and the `Idempotency-Key` header to `TransferService`. It
first checks whether this customer already used the key; if so it returns the stored result.
Otherwise `TransferExecutor` runs one transaction: it resolves both account numbers (the
source must be the caller's, or 404), locks both rows lower ID first, inserts the transfer
row and flushes it, debits the source, credits the destination and writes two ledger
entries pointing at the transfer. Any exception rolls all of it back. A new transfer is a
201; a replay is a 200 with `Idempotent-Replayed: true`.

**Why is the transactional code in a separate class?**
`@Transactional` is applied by a proxy around the bean. A method calling another method of
the same object (`this.execute()`) bypasses the proxy, so no transaction starts and no error
tells you. Putting it in `TransferExecutor` means the call goes through the proxy. Other
fixes exist (injecting the bean into itself, `TransactionTemplate`), but a separate bean is
the clearest.

**What happens if two withdrawals hit the same account at the same moment?**
Without protection both read the same balance, both pass the "enough money?" check, and
both subtract: a check-then-act race that overdraws the account. I lock the account row with
`SELECT ... FOR UPDATE` before reading the balance, so the second transaction waits until
the first commits and then sees the real balance. The test: 500 in the account, 10 threads
each take 100 at once, exactly 5 succeed, 5 get "insufficient funds", final balance 0, and
the ledger total matches.

**Pessimistic or optimistic locking: which and why?**
Pessimistic (`FOR UPDATE`) for transfers: conflicts on a busy account are likely, and making
users retry a payment is worse than a few milliseconds of waiting. Optimistic (`@Version`)
stays on as a safety net for any code path that forgets the lock; its failure becomes a 409
"please retry". Optimistic fits data that is rarely edited at the same time, like a profile.

**What is a deadlock and how do you prevent it here?**
Two transactions each hold a lock the other needs, so neither can continue; MySQL detects it
and rolls one back (error 1213). A->B and B->A at the same time would do exactly that if
each locked its own source first. I always lock the lower account ID first, so both
transactions queue on the same first lock and no cycle can form. Without that rule, 20 of 40
opposite transfers in my test died of deadlocks.

**What is an idempotency key and why does a transfer need one?**
If the response to a transfer is lost (timeout, dropped connection), the client cannot tell
whether the money moved and will retry. The client generates a UUID once per intended
transfer and sends it on every retry. The server stores it with a unique constraint per
customer; a repeat returns the original result instead of moving money again. The same key
with a different amount or account is a 409, because that is a client bug, not a retry.

**Two identical requests with the same key arrive at the exact same moment. What happens?**
Both look up the key and find nothing, so both try to execute. The transfer row is inserted
and flushed before any money moves, and the unique constraint lets only one insert succeed.
The loser gets a duplicate-key error, its transaction rolls back (no money moved), and
`TransferService` catches `DataIntegrityViolationException`, reads the winner's transfer and
returns it as a replay. The test sends 8 identical requests at once: one reference, exactly
one non-replay, balance reduced once.

**Why not just check if the key exists before inserting?**
That check is itself a check-then-act race: two requests can both see "not there". Only the
database constraint is atomic. The lookup is still useful as the fast path for ordinary,
sequential retries, but correctness comes from the constraint. A planted bug showed it: with
the catch removed, 7 of the 8 simultaneous requests failed with a duplicate-key error.

**Why is insufficient funds a 422 and not a 400?**
400 means the request is malformed. This request is valid; the account's current state makes
it impossible. 422 (Unprocessable Content) says exactly that, and tells the client that
resending the same request will not help until the balance changes.

**What is the N+1 problem and where did you avoid it?**
Loading a list, then lazily loading a relation for each item: 1 query plus N. A statement
page of 20 entries, each showing its transfer reference, would be 21 queries. I use
`left join fetch e.transfer` (left, because deposits have no transfer) and a separate count
query for paging, because a count with a fetch join is invalid.

**How do you test concurrency?**
An `ExecutorService` with 8 threads and a `CountDownLatch` as a start gate, so all threads
start at the same instant and really overlap. Each records success or its exception. After
they finish I check the results and, with `JdbcTemplate`, the invariants in the database:
ledger total equals the balance, money neither created nor lost. The test class is not
`@Transactional`, so each thread uses its own connection, like real requests.

**A concurrency test might pass by luck. How do you know yours work?**
I planted three bugs, one at a time, predicted the result, ran the suite and reverted:
- **Locks taken in request order (source first) instead of lower ID first.** Predicted: only
  the opposite-transfers test fails, with deadlocks. Result: exactly that; 20 of 40
  transfers failed with MySQL 1213. Everything else passed, because other tests never send
  money in both directions at once.
- **Row lock removed (`findById` instead of `findByIdForUpdate`), `@Version` kept.**
  Predicted: the opposite-transfers and overdraft tests fail, mostly with optimistic-lock
  failures. Result: both failed, but mostly with **deadlocks**, plus only 4 optimistic-lock
  failures; the overdraft test got 2 successes instead of 5. My prediction about the cause
  was wrong. The reason: inserting the transfer row puts InnoDB shared locks on both account
  rows (foreign-key check), and two transactions that both hold shared locks and both want
  exclusive locks for the update deadlock. `FOR UPDATE` takes the exclusive lock first and
  avoids it. (problems-and-fixes, entry 11)
- **Duplicate-key race not handled** (catching the wrong exception). Predicted: only the
  simultaneous-duplicates test fails, with 7 duplicate-key errors, and money stays correct.
  Result: exactly that; 34 of 35 passed. The sequential retry test still passed, because the
  lookup handles it, which is why the concurrent test is needed.

Each bug was caught on the first run by the test I expected, and the wrong prediction
taught me something real about InnoDB locking.

**What would change if accounts lived in separate services?**
The transfer could no longer be one ACID transaction. It would need a saga: debit, then
credit, with a compensating credit if the second step fails, idempotency on every step, and
handling of unknown outcomes after timeouts. That is the problem my Ecom project deals with;
here a single database makes it one transaction, which is why I kept it a monolith.

## Known weaknesses (say them before they are found)

- Tokens cannot be revoked before they expire (15 minutes). Refresh tokens with rotation,
  and a revocation list, would come next.
- No rate limiting on login, so passwords could be guessed repeatedly. Account lockout after
  failed attempts (as in Ecom) is an easy addition.
- The JWT secret has a development default in `application.properties`. A real deployment
  must set `SMARTBANK_JWT_SECRET`.
- No deposits other than the opening deposit yet (transfers move money, nothing adds it).
- Idempotency keys are kept forever. A real system would expire them (for example after
  24 hours) with a scheduled clean-up, to keep the table small.
- Transfers on one hot account run strictly one after another because of the row lock.
  Correct for money, but a very busy account (a merchant) would need a different design,
  such as batching or splitting the balance into sub-accounts.
- Only transfers between existing smartbank accounts; no external payments (by design, see
  the README).
- No test yet sends a correctly signed token with the wrong issuer, so removing the issuer
  check would not be caught. A test for it is a small addition.
