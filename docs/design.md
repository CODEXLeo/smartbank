# Design decisions

Each decision with the problem it solves, the alternative, and what it costs. "Why did you
do it this way?" is the most common follow-up question in a technical interview.

## Architecture

**One Spring Boot application (a modular monolith), split into packages by feature.**
Packages: `customer` (registration, login), `account`, `ledger`, `security`, `common`.
- *Why:* a transfer (week 2) must change two accounts and write two ledger entries, all or
  nothing. With one database that is one `@Transactional` method and the database
  guarantees it (ACID). Microservices solve problems this project does not have (many
  teams, independent scaling, independent deployments) and would turn every transfer into a
  distributed-consistency problem.
- *Alternative:* microservices, as in Ecom. Right there, because the cross-service problem
  was the point of that project.
- *Cost:* the whole application is deployed and scaled as one unit. The package boundaries
  keep a later split possible.

## Money

**`BigDecimal` in Java, `DECIMAL(19,2)` in MySQL. Never `double`.**
- *Why:* `double` is binary floating point and cannot represent 0.1 exactly:
  `0.1 + 0.2 == 0.30000000000000004`. For money that is a real error. `BigDecimal` is exact
  decimal arithmetic. A unit test shows both.
- Amounts must be greater than zero and have at most 2 decimal places (paise), and are
  normalised to 2 places, so 100 and 100.00 are stored identically.
- `DECIMAL(19,2)`: 17 digits before the point, 2 after. Far beyond any balance here.

**The balance has no setter.** It only changes through `Account.credit(...)` (and `debit`
from week 2), which returns the matching `LedgerEntry`.
- *Why:* if any code could set the balance, the balance and the ledger could disagree.
  Making the account produce the entry for each change keeps them in step by design.
- Validation first, state change last: a rejected credit leaves the balance untouched
  (see problems-and-fixes, entry 7).

**A ledger table, insert-only, with `balance_after` on each row.**
- *Why:* the ledger is the history, and the balance is a summary of it. Rows are never
  updated or deleted (no setters on the entity, `updatable = false` on every column); a
  correction would be a new, opposite entry. `balance_after` gives a statement a running
  balance without recomputing it.
- *Alternative:* computing the balance as `SUM(amount)` every time. Always right, but slower
  as history grows; storing both, kept in one transaction, is how banks do it.

**Database constraints as the last line of defence.** `CHECK (balance >= 0)` on accounts,
`CHECK (amount > 0)` on ledger entries, unique email, unique account number, foreign keys.
- *Why:* Java validates first, but if a bug ever slipped through, MySQL (which enforces
  `CHECK` constraints since 8.0.16) refuses the row. Defence in depth.

## Persistence

**Flyway owns the schema; Hibernate only validates it** (`ddl-auto=validate`).
- *Why:* the schema is versioned SQL in the repository (`V1__init.sql`), applied the same way
  to every database: a developer's, the test container, production. Hibernate checks at
  start-up that every entity matches the tables and refuses to start if not.
- *Alternative:* `ddl-auto=update`, where Hibernate changes tables itself. Convenient, but
  unreviewed and unrepeatable; it never drops or renames anything safely.
- Rule: a schema change is a new file (`V2__...`), never an edit to one already applied.

**Enums stored as `VARCHAR`, not MySQL `ENUM` columns** (`@JdbcTypeCode(SqlTypes.VARCHAR)`).
- *Why:* adding a value to a MySQL `ENUM` needs `ALTER TABLE`; a `VARCHAR` does not. Hibernate
  maps Java enums to MySQL `ENUM` by default, so the annotation is needed for `validate` to
  accept the `VARCHAR` columns.

**`spring.jpa.open-in-view=false`.**
- *Why:* with it on (Spring's default), a lazy relationship can be loaded from the database
  while the controller writes JSON, outside any service, which hides N+1 queries. Off means
  every database read happens in a `@Transactional` service method, on purpose.

**Long `AUTO_INCREMENT` IDs internally; the API exposes account numbers, not IDs.**
- Account numbers are random 12-digit numbers from `SecureRandom`, so one number reveals
  nothing about others. The unique constraint is the real guarantee; the generator checks
  for a clash first and retries.

**`@Version` on accounts (optimistic locking).**
- *Why:* if two requests load the same account and both save, the second save fails instead
  of silently overwriting the first ("lost update"). Week 2 adds pessimistic row locks for
  transfers, where waiting is better than failing.

## Security

**Stateless JWT authentication with Spring Security's resource-server support.**
- Login checks the BCrypt password hash and returns a token signed with HMAC-SHA256
  (HS256). The token carries the customer ID as `sub`, plus issuer, issue time and expiry
  (15 minutes).
- Every other request sends `Authorization: Bearer <token>`. The filter chain checks the
  signature, expiry and issuer before any controller runs. No server-side session.
- *Why HS256:* one application both issues and checks tokens, so one shared secret is
  enough. If separate services had to verify tokens without being able to issue them, an
  asymmetric algorithm (RS256, as in Ecom) would be right.
- *Cost:* a token cannot be revoked before it expires. Hence the short lifetime; refresh
  tokens and revocation are a later improvement.

**The customer ID comes from the verified token, never from the request.**
- Controllers call `CurrentCustomer.id(jwt)`. A customer cannot reach someone else's data by
  changing an ID in the URL or the body.

**Someone else's account returns 404, not 403.**
- *Why:* 403 would confirm that the account number exists. 404 reveals nothing.

**Same 401 message for a wrong password and an unknown email.**
- *Why:* different messages would let anyone test which emails are registered.

**CSRF protection is off.**
- *Why:* CSRF works by making a browser send a request with cookies attached automatically.
  This API authenticates with a header that the client must add itself; a forged cross-site
  request has nothing to borrow. (Ecom keeps tokens in cookies, so it needs CSRF protection.)

**BCrypt for passwords, maximum 72 characters.**
- BCrypt is deliberately slow and salted, so a stolen hash table is expensive to crack.
  It only uses the first 72 bytes of a password, so longer passwords are refused rather than
  silently cut.

**`register` is not `@Transactional`.**
- Two requests with the same new email can both pass the "already exists?" check; the unique
  constraint then rejects the second insert. Inside an outer transaction that failure marks
  the transaction rollback-only and surfaces later as an unrelated error at commit. Without
  one, `saveAndFlush` runs in its own transaction and the failure is caught and returned as
  a clean 409.

## API

**Problem-details error format (RFC 9457)** for every error, with a field-by-field `errors`
map for validation failures. One shape for clients to handle.

**Our own `InvalidRequestException` for business-rule violations**, not
`IllegalArgumentException`. Only our rule violations become 400; a programming error
elsewhere still shows up as a 500 instead of being disguised as bad input.

**Our own `StatementResponse` instead of returning Spring's `Page` object.** The JSON shape is
decided by us and stays stable across framework upgrades.

**Statement days are in IST** (`smartbank.time-zone=Asia/Kolkata`); timestamps are stored in
UTC. "1 December" means 00:00 to 24:00 in Kolkata, not in UTC (where it would start at 05:30).

## Testing

- **Unit tests** for domain rules: fast, no Spring, no database.
- **Integration tests with Testcontainers**: the real MySQL version, the real Flyway schema,
  the real security filter chain. An in-memory database such as H2 would be faster but
  behaves differently from MySQL (types, constraints, SQL dialect), so it can pass tests
  that production would fail.
- The test database keeps its data directory in memory (tmpfs), which cut container
  start-up from over two minutes to 20 seconds on Windows (problems-and-fixes, entry 6).

## Data sources (planned, week 3)

**Importing a downloaded bank statement file (CSV) instead of connecting to a bank.**
- *Why:* real banks let customers download their own statements, so the AI categorisation can
  run on realistic transaction text without any regulated connection. Connecting to real
  accounts is only possible for regulated institutions (Account Aggregator framework for
  data, NPCI for payments), so it is out of scope by design.
- Demos and tests use a made-up sample file that looks like a real statement. A real personal
  statement never goes into the repository.
- Because the model runs locally (Ollama), imported transactions never leave the machine.
