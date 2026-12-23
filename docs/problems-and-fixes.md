# Problems and fixes

Every problem met while building smartbank, in the order it happened: what was seen, the
evidence, the cause, the fix and why it works. Each entry ends with how to tell it in an
interview. Interviewers ask "what went wrong and how did you find it?" far more often than
"what did you build?", and an answer backed by evidence is the strongest one you can give.

---

## 1. Setting up: the project unzip failed, and the next commands ran anyway

**Seen.** The setup command downloaded the Spring Initializr zip, then printed
`tar: This does not look like a tar archive`, then `cd: smartbank: No such file or directory`,
and then `git init` and `git commit` still ran, in the parent folder `D:\SpringAI`. They
committed 775 files there, including Eclipse's `.metadata` folder.

**Cause.** Two separate things:
- The `tar` in MSYS2 is GNU tar, which does not read zip files. (Windows' own `tar.exe` does;
  the MSYS2 one comes first on the PATH.)
- The command lines were joined with newlines, not `&&`, so each line ran even after the
  one before it failed. `cd` failed, so `git init` ran in whatever folder the shell was in.

**Fix.** Deleted only the accidental `D:\SpringAI\.git` (checked first: one commit, no
remote, so nothing had left the machine; JavaAiCli's own repository untouched), extracted
the zip with Python's `zipfile` module, and created the repository inside `smartbank`.

**Lesson.** In a script, a step that depends on the one before it must be chained with `&&`
or the script must stop on the first error (`set -e`). And check *where* you are before
running anything that writes, such as `git init`.

**Interview angle.** "A setup script I ran kept going after a failed `cd` and initialised git
in the parent folder. I checked the damage before fixing it: one local commit, no remote, so
nothing had been pushed. Since then I chain dependent shell steps with `&&`."

---

## 2. Docker image pinned instead of `latest`

**Seen.** Spring Initializr generated `image: 'mysql:latest'` in `compose.yaml` and in the
Testcontainers configuration.

**Why it is a problem.** `latest` means "whatever is newest on the day you pull". The same
code can then behave differently next month, when a new MySQL major version is published.
A build that passes today and fails later, with no code change, is very hard to debug.

**Fix.** Pinned both to `mysql:8.4`, the same version Ecom uses (also already cached locally).

**Interview angle.** "Reproducible builds: I pin image versions, so a test run today and in
three months uses the same database."

---

## 3. `mvnw` stored as executable from the first commit

**Background.** In Ecom, the first CI runs on Linux failed with exit code 126, because git
had stored `mvnw` without the executable bit. Windows ignores that bit; Linux does not.

**Fix here.** The first commit stores `mvnw` as mode 755
(`git update-index --chmod=+x mvnw`), with `core.fileMode=false` so that Windows does not
mark every file as executable.

**Interview angle.** "I carried a lesson from my previous project into this one before it
could bite again."

---

## 4. All integration tests failed: "Could not find a valid Docker environment"

**Seen.** 11 unit tests passed; all 7 integration tests and `contextLoads` failed.

**Evidence.** The log said
`Loaded NpipeSocketClientProviderStrategy ... will try it first` and then
`Could not find a valid Docker environment. Attempted configurations were:` followed by an
**empty list**. Everything after that (Flyway, `entityManagerFactory`, "failure threshold
exceeded") was a consequence.

**Cause.** Docker Desktop was not running. On Windows, Testcontainers talks to Docker
through a named pipe (`\\.\pipe\docker_engine`), and it only *attempts* that method if the
pipe exists. An empty "attempted" list therefore means no pipe at all: no Docker engine.

**Fix.** Start Docker Desktop and confirm with `docker version` that a `Server:` section
appears (only `Client:` means the engine is not up).

**Lesson.** Read the first error, not the last. A long stack trace about Flyway and Hibernate
was really "the database container never started".

**Interview angle.** "The stack trace was 3,000 lines about Flyway and JPA. The real cause
was one line near the top: Testcontainers found no Docker engine."

---

## 5. Another project's containers were crash-looping and taking the machine's resources

**Seen.** `docker ps` showed smartbank's MySQL container, but also nine containers from
Ecom. Four of them showed `Up 4 seconds` to `Up 13 seconds`, while others from the same
stack had been up for 6 minutes.

**Reading it.** Containers started together should have similar uptimes. A short uptime
means a container keeps crashing and being restarted. Ecom's MySQL container was not in the
list, so its services could not reach their database, failed at startup, and were started
again by their `restart: on-failure` policy: a full JVM boot every few seconds.

**Fix.** `docker compose stop` in the Ecom folder. That stops the containers without deleting
anything (unlike `down -v`, which would also delete its database volume).

**Lesson.** Docker Desktop is one machine with one pool of CPU and memory. A test that is
slow may be slow because of something else entirely.

---

## 6. MySQL container took longer than Testcontainers would wait (the real root cause)

**Seen.** With Docker running, all 7 integration tests still failed, this time after
**385 seconds**, with `Container is started, but cannot be accessed by (JDBC URL: ...)`.

**Evidence.** Testcontainers made 3 attempts. Each waited **exactly 120 seconds**
(17:21:29 to 17:23:29, 17:23:36 to 17:25:36, 17:25:41 to 17:27:42) and was then killed. The
container logs printed after each attempt showed where MySQL had got to:

| Step inside the MySQL container (attempt 2) | Time |
|---|---|
| `Initializing database files` | 11:53:35 |
| `Initialization - end` | 11:55:14 (about 100 s) |
| temporary server `ready for connections ... port: 0` | 11:55:34 (20 s more) |
| real server on port 3306 | not reached before the 120 s limit |

**Cause.** A fresh MySQL container first builds its system tables and syncs them to disk,
then starts a temporary server with networking off (`port: 0`) to create the test database
and user, and only then starts the real server. On Docker Desktop for Windows the disk part
alone took about 100 seconds, so the whole start-up took longer than the 120 seconds
Testcontainers waits for a database container by default. Attempts 2 and 3 ran after Ecom
had been stopped, so it was not just the crash loop from problem 5.

**Fix** (test configuration only, `TestcontainersConfiguration`):
```java
new MySQLContainer(DockerImageName.parse("mysql:8.4"))
        .withTmpFs(Map.of("/var/lib/mysql", "rw"))   // data directory in RAM
        .withStartupTimeoutSeconds(300);             // safety margin
```
- `withTmpFs` mounts MySQL's data directory in memory, which removes the slow disk work.
  Safe for tests: test data is thrown away when the container stops anyway. The real
  application (`compose.yaml`) still uses an on-disk database.
- `withStartupTimeoutSeconds(300)` gives a slow machine room instead of failing at 120 s.

**Result.** The container started in **20 seconds** instead of not being ready after 120,
and all 19 tests passed (`Tests run: 19, Failures: 0, Errors: 0`).

**Lesson.** Measure before you change things. The timestamps in the container logs showed
exactly which step was slow, which pointed straight at disk I/O, and the fix targeted that.

**Interview angle.** "My integration tests timed out on Windows. Testcontainers printed the
container logs, and the timestamps showed MySQL spending 100 seconds just writing its system
tables, against a 120-second limit. I moved the test database's data directory into memory
with tmpfs: start-up went from over two minutes to 20 seconds. Raising the timeout alone
would have hidden the problem; tmpfs removed it."

---

## 7. Caught in review: a failed credit could still change the balance

**Seen.** While writing `Account.credit`, the first version changed the balance *before*
creating the ledger entry. Creating the entry validates the description, so a blank
description would throw an exception **after** the balance had already gone up.

**Why it matters.** Inside a database transaction the change would be rolled back, but the
object in memory would be wrong, and a domain object should never be left half-changed. The
rule: validate everything first, change state last.

**Fix.** Build the entry with the new balance first, then assign the balance:
```java
BigDecimal newBalance = this.balance.add(money);
LedgerEntry entry = LedgerEntry.record(this, EntryType.CREDIT, money, newBalance, description);
this.balance = newBalance;   // only reached if the entry is valid
```
A unit test now checks that a rejected credit leaves the balance at 0.00.

**Interview angle.** "Order of operations: all validation first, state change last, so a
failure can never leave an object half-updated. I pinned it with a test."

---

## 8. First push: "Repository not found"

**Seen.** `git push -u origin main` answered `ERROR: Repository not found.`

**Reading it.** That message comes from GitHub *after* it has accepted the SSH key. A key
problem would say `Permission denied (publickey)` instead. So authentication worked; the
repository simply did not exist yet. `git push` cannot create a GitHub repository; it has to
be created on github.com first (empty, so its history does not clash with the local one).

**Fix.** Created `CODEXLeo/smartbank` on GitHub with no README, `.gitignore` or licence.

---

## 9. Second push: "the receiving end does not support this repository's hash algorithm"

**Seen.** After creating the repository, the push failed with that message.

**Evidence.** `git rev-parse --show-object-format` in the local repository printed `sha1`
(commit IDs are 40 hex characters). The GitHub repository had been created with the
**SHA-256** object format option.

**Cause.** Git names every commit, tree and file by a hash of its content. A SHA-1
repository and a SHA-256 repository name the same content differently, so one cannot push
into the other, and a repository cannot be converted in place.

**Fix.** Deleted the empty GitHub repository and created it again with the default SHA-1
format. The push then succeeded (97 objects).

**Why SHA-1 and not SHA-256.** SHA-256 is the newer, stronger format, but tool support for it
is still incomplete (some hosting features, CI tools and older clients cannot read it). Git
already protects SHA-1 repositories against the known collision attack, and every other
repository I have is SHA-1, so SHA-1 is the practical choice for now.

**Interview angle.** "I hit a git object-format mismatch: my local repo was SHA-1 and I had
created the remote as SHA-256. `git rev-parse --show-object-format` confirmed it; since the
remote was empty, I recreated it as SHA-1."

---

## 10. Week 2: every integration test failed again, Docker was not running

**Seen.** The first run of the week 2 tests: the unit tests passed and every Spring test
failed with `Could not find a valid Docker environment`.

**Evidence and cause.** The same message as entry 4, with the same empty list of
configurations tried: Docker Desktop had not been started after the machine restarted.

**Fix.** Started Docker Desktop, waited until `docker version` showed a `Server:` section,
ran the tests again: 35 of 35 passed.

**Lesson.** Recognising a known failure by its exact message saves the time of diagnosing it
again. Before a test run: is Docker up?

---

## 11. Planted bug 2 failed differently from my prediction: foreign-key locks cause deadlocks

**What I did.** To prove the row locks matter, I replaced `findByIdForUpdate` (which takes
`SELECT ... FOR UPDATE`) with a plain `findById`, keeping `@Version`.

**My prediction.** The opposite-transfers test would fail mostly with optimistic-lock
failures (two transactions read the same version, the second update matches zero rows), and
the overdraft test would fail because several threads read the same balance.

**What happened.**
- `oppositeTransfersAtTheSameTime` failed, but most failures were **deadlocks** (MySQL error
  1213), on `update accounts ... where id=? and version=?` and on `insert into transfers`.
  Only 4 were `ObjectOptimisticLockingFailureException`.
- `overdraftRace` failed: expected 5 successful withdrawals, got 2. Fewer, not more, because
  most of the losers died of deadlocks or version conflicts instead of succeeding.
- The duplicate-request test passed (the unique key still protects it).

So the prediction was right that the test fails, and wrong about why.

**Root cause.** In InnoDB, inserting a row with a foreign key puts a **shared (S) lock** on
the referenced parent row, so the parent cannot be deleted before the insert commits. The
transfer row refers to both accounts, so:

1. T1 and T2 read both accounts without locks.
2. Each inserts its transfer row: each now holds S locks on both account rows (S locks do
   not conflict with each other).
3. Each runs `update accounts ...`, which needs an exclusive (X) lock, and an X lock must
   wait until no other transaction holds an S lock on that row.
4. T1 waits for T2's S lock, T2 waits for T1's: a cycle. InnoDB rolls one back with 1213.

The optimistic-lock failures were the cases where one transaction committed before the other
reached its update, so there was no cycle, only a stale version.

**Why the real code does not have this.** `FOR UPDATE` takes the X lock on both accounts at
the start (in a fixed order). The S lock that the later insert asks for is on a row the
transaction already holds exclusively, so it never waits.

**Lesson.** Locks come from more places than the statements you write: foreign-key checks,
unique-index checks and gap locks all lock rows. "Read, then update" is a deadlock risk in
InnoDB whenever something in between takes shared locks. Lock what you will change, first,
in a fixed order. And when a prediction is wrong, the gap is worth understanding, not hiding.

**Interview angle.** "I removed the row lock to prove it mattered and predicted optimistic-lock
failures. Instead I mostly got deadlocks. The log showed them on the account update after the
transfer insert, which led me to InnoDB's shared locks for foreign-key checks: both
transactions held shared locks and both wanted to upgrade. `FOR UPDATE` avoids that by taking
the exclusive lock up front."
