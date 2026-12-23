package com.codexleo.smartbank.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.codexleo.smartbank.TestcontainersConfiguration;
import com.codexleo.smartbank.account.AccountService;
import com.codexleo.smartbank.account.AccountType;
import com.codexleo.smartbank.account.dto.OpenAccountRequest;
import com.codexleo.smartbank.common.error.InsufficientFundsException;
import com.codexleo.smartbank.customer.AuthService;
import com.codexleo.smartbank.customer.dto.RegisterRequest;
import com.codexleo.smartbank.transfer.dto.TransferRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Many transfers at the same moment, from real threads, against a real MySQL. These tests
 * call the service directly (no HTTP) because what they check is the locking in the
 * database transaction, and threads hitting the service is the most direct way to race it.
 *
 * <p>Each test starts all its threads at once with a latch, so the transfers really overlap.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TransferConcurrencyIntegrationTest {

    private static final int THREADS = 8;

    @Autowired
    private AuthService authService;

    @Autowired
    private AccountService accountService;

    @Autowired
    private TransferService transferService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("40 transfers in both directions at once: no deadlock, no money lost or created")
    void oppositeTransfersAtTheSameTime() throws Exception {
        Long alice = newCustomer();
        Long bob = newCustomer();
        String aliceAccount = openAccount(alice, "10000.00");
        String bobAccount = openAccount(bob, "10000.00");

        // Half go A -> B, half go B -> A, interleaved. Without a fixed lock order, a transfer
        // A->B (locks A, wants B) and a transfer B->A (locks B, wants A) can deadlock.
        List<Callable<TransferResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            if (i % 2 == 0) {
                tasks.add(() -> send(alice, aliceAccount, bobAccount, "100.00"));
            } else {
                tasks.add(() -> send(bob, bobAccount, aliceAccount, "100.00"));
            }
        }

        Outcome outcome = runAllAtOnce(tasks);

        assertThat(outcome.failures()).as("failures").isEmpty();
        assertThat(outcome.successes()).isEqualTo(40);
        // 20 transfers each way of the same amount: both balances end where they started.
        assertThat(balance(alice, aliceAccount)).isEqualByComparingTo("10000.00");
        assertThat(balance(bob, bobAccount)).isEqualByComparingTo("10000.00");
        // And the ledger agrees with the stored balances, entry for entry.
        assertThat(ledgerTotal(aliceAccount)).isEqualByComparingTo(balance(alice, aliceAccount));
        assertThat(ledgerTotal(bobAccount)).isEqualByComparingTo(balance(bob, bobAccount));
        assertThat(entryCount(aliceAccount)).isEqualTo(1 + 40); // opening deposit + 20 out + 20 in
    }

    @Test
    @DisplayName("10 transfers of 100 at once from an account holding 500: exactly 5 succeed, never below zero")
    void overdraftRace() throws Exception {
        Long alice = newCustomer();
        String from = openAccount(alice, "500.00");
        String to = openAccount(newCustomer(), "0");

        List<Callable<TransferResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> send(alice, from, to, "100.00"));
        }

        Outcome outcome = runAllAtOnce(tasks);

        // Without the row lock, several transfers could all read "500" and all succeed.
        assertThat(outcome.successes()).isEqualTo(5);
        assertThat(outcome.failures()).hasSize(5).allMatch(e -> e instanceof InsufficientFundsException);
        assertThat(balance(alice, from)).isEqualByComparingTo("0.00");
        assertThat(ledgerTotal(from)).isEqualByComparingTo("0.00");
        assertThat(ledgerTotal(to)).isEqualByComparingTo("500.00");
    }

    @Test
    @DisplayName("The same request with the same key, 8 times at once: the money moves exactly once")
    void duplicateRequestsAtTheSameTime() throws Exception {
        Long alice = newCustomer();
        String from = openAccount(alice, "1000.00");
        String to = openAccount(newCustomer(), "0");
        String key = UUID.randomUUID().toString();
        TransferRequest request = new TransferRequest(from, to, new BigDecimal("100.00"), "Once only");

        List<Callable<TransferResult>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> transferService.transfer(alice, request, key));
        }

        Outcome outcome = runAllAtOnce(tasks);

        assertThat(outcome.failures()).isEmpty();
        assertThat(outcome.results()).hasSize(THREADS);
        // Every caller got the same transfer back; exactly one of them actually made it.
        assertThat(outcome.results()).extracting(r -> r.response().reference()).containsOnly(
                outcome.results().get(0).response().reference());
        assertThat(outcome.results()).filteredOn(r -> !r.replayed()).hasSize(1);
        assertThat(balance(alice, from)).isEqualByComparingTo("900.00");
        assertThat(ledgerTotal(to)).isEqualByComparingTo("100.00");
    }

    // ------------------------------------------------------------------ helpers

    private record Outcome(List<TransferResult> results, List<Throwable> failures) {
        int successes() {
            return results.size();
        }
    }

    /** Starts every task at the same instant and collects what each one returned or threw. */
    private static Outcome runAllAtOnce(List<Callable<TransferResult>> tasks) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<TransferResult>> futures = new ArrayList<>();
            for (Callable<TransferResult> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();

            List<TransferResult> results = new ArrayList<>();
            List<Throwable> failures = new ArrayList<>();
            for (Future<TransferResult> future : futures) {
                try {
                    results.add(future.get(60, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                } catch (java.util.concurrent.TimeoutException e) {
                    failures.add(e);
                }
            }
            return new Outcome(results, failures);
        } finally {
            pool.shutdownNow();
        }
    }

    private TransferResult send(Long customer, String from, String to, String amount) {
        return transferService.transfer(customer,
                new TransferRequest(from, to, new BigDecimal(amount), null),
                UUID.randomUUID().toString());
    }

    private Long newCustomer() {
        return authService.register(new RegisterRequest(
                "Test User", "user-" + UUID.randomUUID() + "@example.com", "correct-horse-1")).id();
    }

    private String openAccount(Long customer, String deposit) {
        return accountService.open(customer,
                new OpenAccountRequest(AccountType.SAVINGS, new BigDecimal(deposit))).accountNumber();
    }

    private BigDecimal balance(Long customer, String accountNumber) {
        return accountService.getMine(customer, accountNumber).balance();
    }

    /** Credits minus debits, straight from the ledger table. Must equal the stored balance. */
    private BigDecimal ledgerTotal(String accountNumber) {
        BigDecimal total = jdbc.queryForObject("""
                select coalesce(sum(case e.entry_type when 'CREDIT' then e.amount else -e.amount end), 0)
                from ledger_entries e join accounts a on a.id = e.account_id
                where a.account_number = ?
                """, BigDecimal.class, accountNumber);
        return total;
    }

    private int entryCount(String accountNumber) {
        return jdbc.queryForObject("""
                select count(*) from ledger_entries e join accounts a on a.id = e.account_id
                where a.account_number = ?
                """, Integer.class, accountNumber);
    }
}
