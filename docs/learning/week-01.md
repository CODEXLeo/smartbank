# Week 1: the concepts behind the code

Read this next to the code. Each section explains one idea from the ground up, then points to
where it is used.

## 1. What happens when a request arrives

Take `GET /api/accounts/123456789012` with a token:

1. **Tomcat** (embedded in Spring Boot) receives the HTTP request.
2. **Spring Security's filter chain** runs before any of our code. The bearer-token filter
   finds `Authorization: Bearer ...`, and the `JwtDecoder` bean from `SecurityConfig` checks
   the signature, the expiry and the issuer. If anything is wrong, the response is 401 and
   the request stops here.
3. If valid, an authentication object holding the decoded `Jwt` is stored for this request.
4. **`DispatcherServlet`** picks the controller method by path and HTTP method:
   `AccountController.getMine`.
5. Spring fills the parameters: `@AuthenticationPrincipal Jwt jwt` (the token from step 3)
   and `@PathVariable String accountNumber`.
6. The controller calls `AccountService.getMine(customerId, number)`. The service method is
   `@Transactional(readOnly = true)`, so a database transaction is opened around it.
7. The repository runs `SELECT ... FROM accounts WHERE account_number = ? AND customer_id = ?`.
   No row: `NotFoundException`. Found: an `Account` entity.
8. The entity is converted to an `AccountResponse` record and the transaction ends.
9. **Jackson** turns the record into JSON. If an exception happened anywhere in steps 4 to 8,
   `GlobalExceptionHandler` turns it into a problem-details JSON body with the right status.

## 2. Flyway and schema migrations

The schema is SQL in `src/main/resources/db/migration`, named `V<version>__<description>.sql`.
At start-up Flyway looks at its table `flyway_schema_history` in the database, sees which
versions are already applied, and runs the missing ones in order. Your test log shows it:
`Migrating schema test to version "1 - init"`.

Rules: never edit a file that has been applied anywhere (Flyway stores a checksum and refuses
to start if it changed); every change is a new file. Then `ddl-auto=validate` makes Hibernate
compare each entity with the real tables and stop the application on a mismatch.

## 3. JPA entities in this project

- `@Entity` + `@Table(name = "accounts")`: this class maps to that table.
- `@Id @GeneratedValue(strategy = IDENTITY)`: MySQL's `AUTO_INCREMENT` creates the ID on insert.
  Hibernate must insert immediately to learn it, which is why `save(account)` hits the
  database straight away.
- `@ManyToOne(fetch = LAZY)`: an account belongs to one customer. Lazy means the customer row
  is only loaded if the code touches it. The default for `@ManyToOne` is EAGER, which loads it
  every time, so LAZY is set explicitly.
- `@Column(updatable = false)`: Hibernate never includes the column in an `UPDATE`. Used for
  everything in a ledger entry.
- A `protected` no-argument constructor exists only because JPA needs it. Real objects are
  made with factory methods (`Account.open`, `Customer.register`) that enforce the rules.
- **Dirty checking:** in `open`, after `save(account)`, `credit` changes the balance in memory.
  No second `save` is needed: at commit, Hibernate compares the managed entity with its
  original state and issues the `UPDATE` itself.

## 4. `@Transactional`

A transaction groups statements so they all succeed or all fail (ACID: Atomic, Consistent,
Isolated, Durable). `@Transactional` on a service method makes Spring wrap it: begin before,
commit after, roll back if a runtime exception escapes.

Spring does this with a **proxy**: other beans receive a wrapper around `AccountService`, and
the wrapper handles the transaction. A call from one method of the class to another
(`this.method()`) skips the wrapper, so its annotation has no effect.

`readOnly = true` tells Spring and Hibernate no changes are expected, which skips dirty
checking. MySQL's default isolation level is REPEATABLE READ (visible in your test log).

## 5. BigDecimal and money

- Create from strings or other BigDecimals: `new BigDecimal("0.10")`. `new BigDecimal(0.1)`
  copies the inexact `double` value: 0.1000000000000000055511151231257827...
- `scale` is the number of digits after the point: `100.50` has scale 2.
- `equals` compares the value *and* the scale (`100.0` is not equal to `100.00`);
  `compareTo` compares only the value. Normalising every amount to scale 2 means `equals`
  behaves as expected throughout.
- `stripTrailingZeros().scale() > 2` is how we detect more than two real decimal places
  (`5.50000` is fine, `5.505` is not).

## 6. Spring Security, JWT and BCrypt

**A JWT** is three Base64URL parts separated by dots: header (`{"alg":"HS256"}`), payload
(claims: `sub`, `iss`, `iat`, `exp`, `email`) and signature. The signature is
`HMAC-SHA256(header + "." + payload, secret)`. Anyone can decode and read the payload; only
someone with the secret can produce a valid signature. Change one character, and the
signature no longer matches.

**`SecurityFilterChain`** in `SecurityConfig` says: login and register are open, the health
endpoint is open, everything else needs a valid JWT; no sessions; CSRF off (see design.md).
`oauth2ResourceServer().jwt()` plugs in the filter that reads and verifies the bearer token
using our `JwtDecoder` bean.

**BCrypt** turns a password into a hash like `$2a$10$<salt><hash>`: `10` is the cost (2^10
rounds), the salt is random per password, so two customers with the same password get
different hashes. `passwordEncoder.matches(raw, hash)` re-hashes with the stored salt and
compares. The password itself is never stored.

## 7. Validation and errors

`@Valid` on a `@RequestBody` makes Spring check the record's annotations (`@NotBlank`,
`@Email`, `@Size`, `@PositiveOrZero`, `@Digits`) before the controller runs. On failure it
throws `MethodArgumentNotValidException`, which `GlobalExceptionHandler` turns into a 400 with
an `errors` map. Unreadable JSON, or an unknown enum value like `"GOLD"`, becomes
`HttpMessageNotReadableException`, also a 400.

`@RestControllerAdvice` + `@ExceptionHandler` methods catch exceptions thrown from any
controller. Returning a `ProblemDetail` sets both the body and the HTTP status.

## 8. Testing

- **Unit tests** (`AccountTest`): plain JUnit 5 + AssertJ. `@ParameterizedTest` with
  `@ValueSource` runs one test per bad amount.
- **Integration tests** (`BankingFlowIntegrationTest`): `@SpringBootTest` starts the whole
  application context. `@Import(TestcontainersConfiguration.class)` adds a MySQL container
  bean; `@ServiceConnection` tells Spring Boot to point the datasource and Flyway at that
  container automatically, with no URL or password in any config file.
- **MockMvc** sends requests through the full Spring MVC and security stack without opening
  a real network port. `apply(springSecurity())` makes it include the security filter chain.
- One container and one application context are shared by all tests in the class, so each
  test uses fresh random emails instead of cleaning the database.
- **Ryuk** is a helper container Testcontainers starts to delete the test containers when the
  JVM exits, even after a crash.
- **tmpfs** mounts a folder in memory instead of on disk. The test database uses it for
  `/var/lib/mysql`, which is why it starts in about 20 seconds (problems-and-fixes, entry 6).

## 9. Docker Compose support

The `spring-boot-docker-compose` dependency makes `spring-boot:run` start the services in
`compose.yaml` (here, MySQL 8.4) and connect to them automatically.
`lifecycle-management=start-only` leaves the container running when the application stops,
so data survives restarts. In tests this is skipped; Testcontainers is used instead.
