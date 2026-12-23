package com.codexleo.smartbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import com.codexleo.smartbank.common.error.InsufficientFundsException;
import com.codexleo.smartbank.common.error.InvalidRequestException;
import com.codexleo.smartbank.customer.Customer;
import com.codexleo.smartbank.ledger.EntryType;
import com.codexleo.smartbank.ledger.LedgerEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Plain unit tests of the Account rules: no Spring, no database. */
class AccountTest {

    private final Customer owner = Customer.register("Leo", "leo@example.com", "hash");

    private Account newAccount() {
        return Account.open(owner, AccountType.SAVINGS, "123456789012");
    }

    @Test
    @DisplayName("A new account is ACTIVE, in INR, with a balance of exactly 0.00")
    void newAccountStartsEmpty() {
        Account account = newAccount();

        assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(account.getCurrency()).isEqualTo("INR");
        assertThat(account.getBalance()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("Each credit raises the balance and returns an entry carrying the new balance")
    void creditRecordsRunningBalance() {
        Account account = newAccount();

        LedgerEntry first = account.credit(new BigDecimal("1000.50"), "Opening deposit");
        LedgerEntry second = account.credit(new BigDecimal("99.5"), "Cash deposit");

        assertThat(account.getBalance()).isEqualTo(new BigDecimal("1100.00"));
        assertThat(first.getEntryType()).isEqualTo(EntryType.CREDIT);
        assertThat(first.getAmount()).isEqualTo(new BigDecimal("1000.50"));
        assertThat(first.getBalanceAfter()).isEqualTo(new BigDecimal("1000.50"));
        assertThat(second.getAmount()).isEqualTo(new BigDecimal("99.50"));
        assertThat(second.getBalanceAfter()).isEqualTo(new BigDecimal("1100.00"));
        assertThat(second.getAccount()).isSameAs(account);
    }

    @Test
    @DisplayName("BigDecimal keeps money exact where double would not: 0.10 + 0.20 = 0.30")
    void moneyArithmeticIsExact() {
        Account account = newAccount();

        account.credit(new BigDecimal("0.10"), "a");
        account.credit(new BigDecimal("0.20"), "b");

        assertThat(account.getBalance()).isEqualTo(new BigDecimal("0.30"));
        assertThat(0.1 + 0.2).isNotEqualTo(0.3); // the reason money is never a double
    }

    @ParameterizedTest(name = "credit of {0} is refused")
    @ValueSource(strings = {"0", "0.00", "-1", "-0.01", "10.001", "0.005"})
    void invalidAmountsAreRefusedAndChangeNothing(String amount) {
        Account account = newAccount();

        assertThatThrownBy(() -> account.credit(new BigDecimal(amount), "x"))
                .isInstanceOf(InvalidRequestException.class);
        assertThat(account.getBalance()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("A missing amount or a blank description is refused")
    void missingInputIsRefused() {
        Account account = newAccount();

        assertThatThrownBy(() -> account.credit(null, "x"))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> account.credit(BigDecimal.TEN, "  "))
                .isInstanceOf(InvalidRequestException.class);
        assertThat(account.getBalance()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("Whole amounts are stored with two decimal places: 100 becomes 100.00")
    void amountsAreNormalisedToPaise() {
        assertThat(Account.requireValidAmount(new BigDecimal("100"))).isEqualTo(new BigDecimal("100.00"));
        assertThat(Account.requireValidAmount(new BigDecimal("1E+2"))).isEqualTo(new BigDecimal("100.00"));
        assertThat(Account.requireValidAmount(new BigDecimal("5.50000"))).isEqualTo(new BigDecimal("5.50"));
    }

    // ------------------------------------------------------------------ debit (week 2)

    @Test
    @DisplayName("A debit lowers the balance and returns a DEBIT entry carrying the new balance")
    void debitRecordsRunningBalance() {
        Account account = newAccount();
        account.credit(new BigDecimal("1000.00"), "Opening deposit");

        LedgerEntry entry = account.debit(new BigDecimal("250.50"), "Transfer out", null);

        assertThat(account.getBalance()).isEqualTo(new BigDecimal("749.50"));
        assertThat(entry.getEntryType()).isEqualTo(EntryType.DEBIT);
        assertThat(entry.getAmount()).isEqualTo(new BigDecimal("250.50"));
        assertThat(entry.getBalanceAfter()).isEqualTo(new BigDecimal("749.50"));
    }

    @Test
    @DisplayName("The whole balance can be spent, down to exactly 0.00")
    void debitCanEmptyTheAccount() {
        Account account = newAccount();
        account.credit(new BigDecimal("100.00"), "Opening deposit");

        account.debit(new BigDecimal("100"), "Everything", null);

        assertThat(account.getBalance()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("No overdraft: a debit larger than the balance is refused and changes nothing")
    void debitBeyondBalanceIsRefused() {
        Account account = newAccount();
        account.credit(new BigDecimal("100.00"), "Opening deposit");

        assertThatThrownBy(() -> account.debit(new BigDecimal("100.01"), "Too much", null))
                .isInstanceOf(InsufficientFundsException.class)
                .hasMessageContaining("123456789012");
        assertThat(account.getBalance()).isEqualTo(new BigDecimal("100.00"));
    }

    @ParameterizedTest(name = "debit of {0} is refused")
    @ValueSource(strings = {"0", "-5", "1.001"})
    void invalidDebitAmountsAreRefused(String amount) {
        Account account = newAccount();
        account.credit(new BigDecimal("100.00"), "Opening deposit");

        assertThatThrownBy(() -> account.debit(new BigDecimal(amount), "x", null))
                .isInstanceOf(InvalidRequestException.class);
        assertThat(account.getBalance()).isEqualTo(new BigDecimal("100.00"));
    }
}
