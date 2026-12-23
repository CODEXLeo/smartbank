package com.codexleo.smartbank.transfer;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.codexleo.smartbank.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Transfers through the real HTTP API, security and MySQL (Testcontainers). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TransferIntegrationTest {

    private static final String PASSWORD = "correct-horse-1";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @DisplayName("A transfer moves the money, and both statements show it with the same reference")
    void transferMovesMoneyBetweenCustomers() throws Exception {
        String alice = registerAndLogin();
        String bob = registerAndLogin();
        String aliceAccount = openAccount(alice, "1000.00");
        String bobAccount = openAccount(bob, "0");

        String body = transfer(alice, newKey(), aliceAccount, bobAccount, "250.50", "Rent share")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(250.5))
                .andExpect(jsonPath("$.fromBalanceAfter").value(749.5))
                .andExpect(jsonPath("$.note").value("Rent share"))
                .andReturn().getResponse().getContentAsString();
        String reference = JsonPath.read(body, "$.reference");

        balance(alice, aliceAccount).andExpect(jsonPath("$.balance").value(749.5));
        balance(bob, bobAccount).andExpect(jsonPath("$.balance").value(250.5));

        mvc.perform(get("/api/accounts/" + aliceAccount + "/statement").header(HttpHeaders.AUTHORIZATION, bearer(alice)))
                .andExpect(jsonPath("$.entries[0].type").value("DEBIT"))
                .andExpect(jsonPath("$.entries[0].transferReference").value(reference))
                .andExpect(jsonPath("$.entries[0].description").value("Transfer to " + bobAccount + " - Rent share"));
        mvc.perform(get("/api/accounts/" + bobAccount + "/statement").header(HttpHeaders.AUTHORIZATION, bearer(bob)))
                .andExpect(jsonPath("$.entries", hasSize(1)))
                .andExpect(jsonPath("$.entries[0].type").value("CREDIT"))
                .andExpect(jsonPath("$.entries[0].transferReference").value(reference))
                .andExpect(jsonPath("$.entries[0].balanceAfter").value(250.5));
    }

    @Test
    @DisplayName("A retry with the same Idempotency-Key returns the original transfer and moves nothing")
    void retryWithSameKeyIsReplayed() throws Exception {
        String alice = registerAndLogin();
        String from = openAccount(alice, "1000.00");
        String to = openAccount(registerAndLogin(), "0");
        String key = newKey();

        String first = transfer(alice, key, from, to, "100.00", null)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        transfer(alice, key, from, to, "100.00", null)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.reference").value((String) JsonPath.read(first, "$.reference")))
                .andExpect(jsonPath("$.fromBalanceAfter").value(900.0));

        balance(alice, from).andExpect(jsonPath("$.balance").value(900.0)); // debited once, not twice
    }

    @Test
    @DisplayName("The same Idempotency-Key with a different amount is a conflict, and nothing moves")
    void sameKeyDifferentRequestIsConflict() throws Exception {
        String alice = registerAndLogin();
        String from = openAccount(alice, "1000.00");
        String to = openAccount(registerAndLogin(), "0");
        String key = newKey();
        transfer(alice, key, from, to, "100.00", null).andExpect(status().isCreated());

        transfer(alice, key, from, to, "999.00", null)
                .andExpect(status().isConflict());

        balance(alice, from).andExpect(jsonPath("$.balance").value(900.0));
    }

    @Test
    @DisplayName("Not enough money: 422, and neither balance changes")
    void insufficientFundsIsRefused() throws Exception {
        String alice = registerAndLogin();
        String bob = registerAndLogin();
        String from = openAccount(alice, "100.00");
        String to = openAccount(bob, "0");

        transfer(alice, newKey(), from, to, "100.01", null)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail").value("Insufficient funds in account " + from));

        balance(alice, from).andExpect(jsonPath("$.balance").value(100.0));
        balance(bob, to).andExpect(jsonPath("$.balance").value(0.0));
    }

    @Test
    @DisplayName("You can only send from your own account; someone else's is a 404")
    void cannotSendFromSomeoneElsesAccount() throws Exception {
        String alice = registerAndLogin();
        String mallory = registerAndLogin();
        String aliceAccount = openAccount(alice, "1000.00");
        String malloryAccount = openAccount(mallory, "0");

        transfer(mallory, newKey(), aliceAccount, malloryAccount, "500.00", null)
                .andExpect(status().isNotFound());

        balance(alice, aliceAccount).andExpect(jsonPath("$.balance").value(1000.0));
    }

    @Test
    @DisplayName("Bad requests are refused before anything moves")
    void invalidTransfersAreRejected() throws Exception {
        String alice = registerAndLogin();
        String from = openAccount(alice, "1000.00");
        String to = openAccount(registerAndLogin(), "0");

        transfer(alice, newKey(), from, from, "10.00", null).andExpect(status().isBadRequest()); // same account
        transfer(alice, newKey(), from, "999999999999", "10.00", null).andExpect(status().isNotFound()); // unknown
        transfer(alice, newKey(), from, to, "0", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.amount").exists());
        transfer(alice, newKey(), from, to, "10.005", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.amount").exists());
        transfer(alice, newKey(), from, "12345", "10.00", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.toAccountNumber").exists());
        transfer(alice, null, from, to, "10.00", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Idempotency-Key header is required"));

        balance(alice, from).andExpect(jsonPath("$.balance").value(1000.0));
    }

    @Test
    @DisplayName("No token: 401")
    void transferNeedsAToken() throws Exception {
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", newKey())
                        .content(transferJson("111111111111", "222222222222", "10.00", null)))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions transfer(String token, String key, String from, String to, String amount, String note)
            throws Exception {
        var request = post("/api/transfers").header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(transferJson(from, to, amount, note));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }

    private static String transferJson(String from, String to, String amount, String note) {
        return "{\"fromAccountNumber\":\"" + from + "\",\"toAccountNumber\":\"" + to + "\",\"amount\":" + amount
                + (note == null ? "" : ",\"note\":\"" + note + "\"") + "}";
    }

    private ResultActions balance(String token, String accountNumber) throws Exception {
        return mvc.perform(get("/api/accounts/" + accountNumber).header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk());
    }

    private String openAccount(String token, String deposit) throws Exception {
        String body = mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"SAVINGS\",\"initialDeposit\":" + deposit + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accountNumber");
    }

    private String registerAndLogin() throws Exception {
        String email = "user-" + UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Test User\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isCreated());
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
