package com.codexleo.smartbank;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The whole application against a real MySQL 8.4 in Docker (Testcontainers), with the
 * real Flyway schema, the real security filter chain and real JWTs. Docker must be running.
 *
 * <p>All tests share one database, so each one registers customers with fresh emails.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BankingFlowIntegrationTest {

    private static final String PASSWORD = "correct-horse-1";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @DisplayName("Register, log in, open an account with a deposit, then read it back and its statement")
    void happyPath() throws Exception {
        String email = freshEmail();
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("Leo", email, PASSWORD)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        String token = login(email, PASSWORD);

        String created = mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"SAVINGS\",\"initialDeposit\":1000.50}"))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.balance").value(1000.5))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();
        String accountNumber = JsonPath.read(created, "$.accountNumber");

        mvc.perform(get("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].accountNumber").value(accountNumber));

        mvc.perform(get("/api/accounts/" + accountNumber).header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(1000.5));

        mvc.perform(get("/api/accounts/" + accountNumber + "/statement")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEntries").value(1))
                .andExpect(jsonPath("$.entries[0].type").value("CREDIT"))
                .andExpect(jsonPath("$.entries[0].amount").value(1000.5))
                .andExpect(jsonPath("$.entries[0].balanceAfter").value(1000.5))
                .andExpect(jsonPath("$.entries[0].description").value("Opening deposit"));
    }

    @Test
    @DisplayName("An account opened without a deposit has balance 0.00 and an empty statement")
    void accountWithoutDeposit() throws Exception {
        String token = registerAndLogin();

        String created = mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"CURRENT\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.balance").value(0.0))
                .andReturn().getResponse().getContentAsString();
        String accountNumber = JsonPath.read(created, "$.accountNumber");

        mvc.perform(get("/api/accounts/" + accountNumber + "/statement")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEntries").value(0))
                .andExpect(jsonPath("$.entries", hasSize(0)));
    }

    @Test
    @DisplayName("The same email cannot register twice, whatever its letter case")
    void duplicateEmailIsRejected() throws Exception {
        String email = freshEmail();
        register(email);

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("Someone", email.toUpperCase(), PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Email is already registered"));
    }

    @Test
    @DisplayName("A wrong password and an unknown email give the same 401, revealing nothing")
    void badLoginsLookTheSame() throws Exception {
        String email = freshEmail();
        register(email);

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(email, "wrong-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(freshEmail(), PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }

    @Test
    @DisplayName("Another customer's account looks exactly like one that does not exist: 404")
    void cannotSeeSomeoneElsesAccount() throws Exception {
        String ownerToken = registerAndLogin();
        String created = mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(ownerToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"SAVINGS\",\"initialDeposit\":500}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String accountNumber = JsonPath.read(created, "$.accountNumber");

        String strangerToken = registerAndLogin();

        mvc.perform(get("/api/accounts/" + accountNumber).header(HttpHeaders.AUTHORIZATION, bearer(strangerToken)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/accounts/" + accountNumber + "/statement")
                        .header(HttpHeaders.AUTHORIZATION, bearer(strangerToken)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(strangerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    @DisplayName("No token, a garbage token or a forged token: 401 before any controller runs")
    void requestsWithoutAValidTokenAreRejected() throws Exception {
        mvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/accounts").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());

        // Take a real token and change its payload: the signature no longer matches.
        String[] parts = registerAndLogin().split("\\.");
        String forged = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "AA." + parts[2];
        mvc.perform(get("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(forged)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Invalid input is a 400 with the field that is wrong")
    void invalidInputIsRejected() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("Leo", "not-an-email", "short")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists());

        String token = registerAndLogin();
        mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"SAVINGS\",\"initialDeposit\":-5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.initialDeposit").exists());
        mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"SAVINGS\",\"initialDeposit\":10.005}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.initialDeposit").exists());
        mvc.perform(post("/api/accounts").header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"GOLD\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/accounts/000000000000/statement?from=2026-12-31&to=2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ helpers

    private static String freshEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private static String registerJson(String name, String email, String password) {
        return "{\"fullName\":\"" + name + "\",\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private static String loginJson(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private void register(String email) throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson("Test User", email, PASSWORD)))
                .andExpect(status().isCreated());
    }

    private String login(String email, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(email, password)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private String registerAndLogin() throws Exception {
        String email = freshEmail();
        register(email);
        return login(email, PASSWORD);
    }
}
