# Presenting smartbank

This file grows every week. Practise the pitches out loud; read the answers, then say them
in your own words rather than memorising them.

## The 30-second version (week 1)

> smartbank is a banking backend in Spring Boot. Customers register, log in with a JWT, open
> accounts and see their balance and statement. The core idea is that money is handled
> exactly: BigDecimal everywhere, a ledger table with one row per movement, and a balance
> that can only change through a method that also writes the ledger row, in the same
> transaction, so the two can never disagree. MySQL constraints back that up. It is tested
> against a real MySQL in Docker with Testcontainers. Next I am adding transfers, and then AI
> to categorise transactions, using a local model and only where rules fail.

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
that cannot drift from the balance, ownership checks and, next, concurrent transfers. In a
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

## Known weaknesses (say them before they are found)

- Tokens cannot be revoked before they expire (15 minutes). Refresh tokens with rotation,
  and a revocation list, would come next.
- No rate limiting on login, so passwords could be guessed repeatedly. Account lockout after
  failed attempts (as in Ecom) is an easy addition.
- The JWT secret has a development default in `application.properties`. A real deployment
  must set `SMARTBANK_JWT_SECRET`.
- No deposits other than the opening deposit yet, and no transfers: that is week 2.
- No test yet sends a correctly signed token with the wrong issuer, so removing the issuer
  check would not be caught. A test for it is a small addition.
