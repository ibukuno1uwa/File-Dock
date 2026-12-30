package com.cloudstoragesystem.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import com.cloudstoragesystem.data.FileRecord;
import com.cloudstoragesystem.data.FileRepository;
import com.cloudstoragesystem.data.UserAccount;
import com.cloudstoragesystem.data.UserRepository;

import software.amazon.awssdk.services.s3.S3Client;

// Runs the whole app against the real database; every change is rolled back. S3 is faked.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccountTests {

    private static final String PASSWORD = "correct horse";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private FileRepository files;
    @MockitoBean
    private S3Client s3;

    private final String email = UUID.randomUUID() + "@example.com";
    // Each test has its own address, so the limits of one do not affect another.
    private String address = UUID.randomUUID().toString();

    private RequestPostProcessor fromAddress() {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private ResultActions signup(String email, String password) throws Exception {
        return mvc.perform(post("/auth/signup").with(csrf()).with(fromAddress()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/auth/login").with(csrf()).with(fromAddress()).param("email", email).param("password", password));
    }

    @Test
    void signsUpLogsInAndLogsOut() throws Exception {
        signup(email, PASSWORD).andExpect(status().isCreated());
        String hash = users.findByEmail(email).orElseThrow().getPasswordHash();
        assertTrue(hash.startsWith("{bcrypt}"));

        // Emails are not case-sensitive.
        MockHttpSession session = (MockHttpSession) login(email.toUpperCase(), PASSWORD)
            .andExpect(status().isNoContent())
            .andReturn().getRequest().getSession();
        mvc.perform(get("/auth/me").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value(email));

        mvc.perform(post("/auth/logout").with(csrf()).session(session)).andExpect(status().isNoContent());
        assertTrue(session.isInvalid());
    }

    @Test
    void refusesWrongPasswordAndUnknownEmailAlike() throws Exception {
        signup(email, PASSWORD);
        login(email, "wrong password").andExpect(status().isUnauthorized());
        login("nobody-" + email, PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void refusesBadSignups() throws Exception {
        signup("not-an-email", PASSWORD).andExpect(status().isBadRequest());
        signup(email, "short").andExpect(status().isBadRequest());
        signup(email, "a".repeat(73)).andExpect(status().isBadRequest());
        assertFalse(users.findByEmail(email).isPresent());

        signup(email, PASSWORD).andExpect(status().isCreated());
        signup(email.toUpperCase(), PASSWORD).andExpect(status().isConflict());
    }

    @Test
    void limitsPasswordGuessing() throws Exception {
        signup(email, PASSWORD).andExpect(status().isCreated());
        for (int i = 0; i < 9; i++) login(email, "wrong password").andExpect(status().isUnauthorized());
        // Logging in correctly clears the earlier mistakes.
        login(email, PASSWORD).andExpect(status().isNoContent());

        for (int i = 0; i < 10; i++) login(email, "wrong password").andExpect(status().isUnauthorized());
        login(email, PASSWORD).andExpect(status().isTooManyRequests());
        login(email.toUpperCase(), PASSWORD).andExpect(status().isTooManyRequests());

        // The owner can still log in from somewhere else.
        address = UUID.randomUUID().toString();
        login(email, PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void limitsTryingManyAccounts() throws Exception {
        for (int i = 0; i < 50; i++) login(i + email, PASSWORD).andExpect(status().isUnauthorized());
        login("another-" + email, PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void limitsNewAccountsPerAddress() throws Exception {
        for (int i = 0; i < 3; i++) signup("not-an-email", PASSWORD).andExpect(status().isBadRequest());
        for (int i = 0; i < 5; i++) signup(i + email, PASSWORD).andExpect(status().isCreated());
        signup("sixth-" + email, PASSWORD).andExpect(status().isTooManyRequests());
        assertFalse(users.findByEmail("sixth-" + email).isPresent());
    }

    @Test
    void filesNeedLogin() throws Exception {
        mvc.perform(get("/files")).andExpect(status().isUnauthorized());
        mvc.perform(get("/files/download-url").param("key", "x")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/files").with(csrf()).param("key", "x")).andExpect(status().isUnauthorized());
    }

    @Test
    void changesNeedCsrfToken() throws Exception {
        CurrentUser me = new CurrentUser(users.saveAndFlush(new UserAccount(email, "hash")));
        mvc.perform(delete("/files").with(user(me)).param("key", "x")).andExpect(status().isForbidden());
    }

    @Test
    void usersCannotReachEachOthersFiles() throws Exception {
        UserAccount owner = users.saveAndFlush(new UserAccount(email, "hash"));
        CurrentUser other = new CurrentUser(users.saveAndFlush(new UserAccount("other-" + email, "hash")));
        String key = "uploads/" + UUID.randomUUID() + "/a.txt";
        FileRecord file = new FileRecord(key, "a.txt", "text/plain", 5, owner.getId());
        file.markUploaded(Instant.now());
        files.saveAndFlush(file);

        mvc.perform(get("/files").with(user(new CurrentUser(owner)))).andExpect(jsonPath("$[0].key").value(key));

        mvc.perform(get("/files").with(user(other))).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/files/download-url").with(user(other)).param("key", key)).andExpect(status().isNotFound());
        mvc.perform(post("/files/complete").with(user(other)).with(csrf()).param("key", key))
            .andExpect(status().isNotFound());
        mvc.perform(delete("/files").with(user(other)).with(csrf()).param("key", key))
            .andExpect(status().isNoContent());
        assertTrue(files.findByS3Key(key).isPresent());
        verifyNoInteractions(s3);
    }
}
