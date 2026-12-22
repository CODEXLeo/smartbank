# smartbank

[![CI](https://github.com/CODEXLeo/smartbank/actions/workflows/ci.yml/badge.svg)](https://github.com/CODEXLeo/smartbank/actions/workflows/ci.yml)

A small banking backend in Spring Boot, built to show two things: correct handling of money
(exact amounts, a ledger that cannot drift from the balance, one transaction per change) and,
from week 3, AI used only where it helps and never where money is decided.

Java 25 · Spring Boot 4.2 · Spring Security 7 (JWT) · Spring Data JPA / Hibernate 7 ·
MySQL 8.4 · Flyway · Testcontainers · Spring AI 2.1 with a local Ollama model (from week 3)

## Status

| Week | Scope | State |
|---|---|---|
| 1 | Customers, login with JWT, accounts, opening deposit, balance, paged statement | done, 19 tests |
| 2 | Transfers between accounts (`@Transactional`, row locks), debit, overdraft rules | next |
| 3 | AI transaction categorisation (structured output, mapping table first) | planned |
| 4 | Questions in plain English (the model picks a Java method, Java computes) | planned |

## Why a single application, not microservices

A transfer must debit one account, credit another and write two ledger entries, all or
nothing. In one application with one database that is a single ACID transaction. Splitting
accounts and ledger into separate services would turn it into a distributed problem
(idempotency keys, compensation, unknown outcomes after timeouts), which is the right cost
for my [Ecom](https://github.com/CODEXLeo/ecom) project but not for this one. The code is
split into packages by feature (`customer`, `account`, `ledger`, `security`), so a later
split would follow those lines. See [docs/design.md](docs/design.md).

## Run it

Requires Docker Desktop (running) and JDK 25.

```bash
sh ./mvnw spring-boot:run
```

Spring Boot starts the MySQL container from `compose.yaml` by itself, Flyway creates the
tables, and the API listens on `http://localhost:8080`.

```bash
# register and log in
curl -s -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"fullName":"Leo","email":"leo@example.com","password":"correct-horse-1"}'
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"leo@example.com","password":"correct-horse-1"}' | sed 's/.*"accessToken":"\([^"]*\)".*/\1/')

# open an account with an opening deposit, then read it back
curl -s -X POST localhost:8080/api/accounts -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"type":"SAVINGS","initialDeposit":1000.50}'
curl -s localhost:8080/api/accounts -H "Authorization: Bearer $TOKEN"
```

## API (week 1)

| Method and path | Auth | What it does |
|---|---|---|
| `POST /api/auth/register` | none | Creates a customer. 409 if the email is taken (any letter case). |
| `POST /api/auth/login` | none | Returns a signed JWT, valid 15 minutes. Same 401 for wrong password and unknown email. |
| `POST /api/accounts` | JWT | Opens a SAVINGS or CURRENT account, optional opening deposit. |
| `GET /api/accounts` | JWT | The caller's accounts. |
| `GET /api/accounts/{number}` | JWT | One of the caller's accounts. Someone else's is a 404. |
| `GET /api/accounts/{number}/statement?from=&to=&page=&size=` | JWT | Ledger entries, newest first. Defaults: last 30 days, 20 per page. Days are IST. |

Errors are RFC 9457 problem details: `{"status":400,"title":"Bad Request","detail":"...","errors":{...}}`.

## Tests

```bash
sh ./mvnw test      # Docker must be running
```

- `AccountTest`: 11 unit tests of the account rules (exact money, rejected amounts change nothing).
- `BankingFlowIntegrationTest`: 7 tests of the whole application against a real MySQL 8.4 in
  Docker, with the real schema, security filter chain and tokens: the happy path, empty
  accounts, duplicate email, uniform login errors, another customer's account (404), missing
  or forged tokens (401) and invalid input (400).

To check that the tests catch real mistakes, three bugs were planted one at a time: no
ownership filter on account lookups, zero amounts allowed, and login without a password
check. Each was caught by exactly the test predicted beforehand, and a different layer
caught each one (two by integration tests, one only by a unit test). Details in
[docs/interview.md](docs/interview.md).

## Documentation

- [docs/design.md](docs/design.md): every decision and its trade-off
- [docs/interview.md](docs/interview.md): how to present the project, likely questions with answers
- [docs/problems-and-fixes.md](docs/problems-and-fixes.md): what went wrong while building it, how it was diagnosed and fixed
- [docs/learning/week-01.md](docs/learning/week-01.md): the concepts behind the week 1 code

## Licence

MIT, see [LICENSE](LICENSE).
