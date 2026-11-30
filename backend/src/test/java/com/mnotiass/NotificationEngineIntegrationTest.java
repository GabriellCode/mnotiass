package com.mnotiass;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestPropertySource(properties = {
        "app.retry.initial-delay-ms=80",
        "app.retry.backoff-multiplier=1.5",
        "app.retry.max-delay-ms=200",
        "app.security.rate-limit.requests-per-minute=1000",
        "app.security.rate-limit.burst-capacity=1000",
        "app.security.rate-limit.auth-requests-per-minute=100"
})
class NotificationEngineIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String login(String username, String password) throws Exception {
        String body = """
                {"username":"%s","password":"%s"}
                """.formatted(username, password);
        String resp = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(resp).get("token").asText();
    }

    @Test
    void shouldRetryTransientFailureAndDeliver() throws Exception {
        String adminToken = login("admin", "Admin@123");

        String payload = """
                {
                  "channel": "EMAIL",
                  "recipient": "ops@empresa.com.br",
                  "subject": "Teste Retry Transitorio",
                  "payload": "Evento com 2 falhas antes do sucesso",
                  "maxAttempts": 3,
                  "simulateFailures": 2
                }
                """;

        String created = mockMvc.perform(post("/api/notifications")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        String id = objectMapper.readTree(created).get("id").asText();

        JsonNode detail = waitForStatus(id, adminToken, "DELIVERED", 4000);
        assertThat(detail.get("notification").get("status").asText()).isEqualTo("DELIVERED");
        assertThat(detail.get("notification").get("attemptCount").asInt()).isEqualTo(3);
        assertThat(detail.get("attempts").size()).isEqualTo(3);
    }

    @Test
    void shouldRouteToDlqAndReprocessSuccessfully() throws Exception {
        String adminToken = login("admin", "Admin@123");

        String payload = """
                {
                  "channel": "WEBHOOK",
                  "recipient": "https://parceiro.exemplo.br/hook",
                  "subject": "Teste DLQ e Reprocessamento",
                  "payload": "{\\"pedido\\": 9981}",
                  "maxAttempts": 3,
                  "simulateFailures": -1
                }
                """;

        String created = mockMvc.perform(post("/api/notifications")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        String id = objectMapper.readTree(created).get("id").asText();

        JsonNode dlqDetail = waitForStatus(id, adminToken, "DLQ", 4000);
        assertThat(dlqDetail.get("notification").get("status").asText()).isEqualTo("DLQ");
        assertThat(dlqDetail.get("notification").get("attemptCount").asInt()).isEqualTo(3);

        mockMvc.perform(post("/api/dlq/" + id + "/reprocess")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clearSimulatedFailure\": true}"))
                .andExpect(status().isAccepted());

        JsonNode reprocessed = waitForStatus(id, adminToken, "DELIVERED", 4000);
        assertThat(reprocessed.get("notification").get("status").asText()).isEqualTo("DELIVERED");
        assertThat(reprocessed.get("notification").get("reprocessCount").asInt()).isEqualTo(1);
    }

    @Test
    void shouldBlockIdorAndInvalidIdProbesAndPrivilegeEscalation() throws Exception {
        String cli1Token = login("cliente1", "Cli1@123");
        String cli2Token = login("cliente2", "Cli2@123");

        String payload = """
                {
                  "channel": "SMS",
                  "recipient": "+5511999990001",
                  "subject": "Codigo Confidencial",
                  "payload": "OTP 482910"
                }
                """;

        String created = mockMvc.perform(post("/api/notifications")
                        .header("Authorization", "Bearer " + cli1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        String cli1NotificationId = objectMapper.readTree(created).get("id").asText();

        // IDOR: cliente2 tentando acessar notificacao do cliente1
        mockMvc.perform(get("/api/notifications/" + cli1NotificationId)
                        .header("Authorization", "Bearer " + cli2Token))
                .andExpect(status().isForbidden());

        // Sondagem com ID sequencial invalido
        mockMvc.perform(get("/api/notifications/1")
                        .header("Authorization", "Bearer " + cli2Token))
                .andExpect(status().isBadRequest());

        // Escalacao de privilegio: cliente2 tentando acessar DLQ
        mockMvc.perform(get("/api/dlq")
                        .header("Authorization", "Bearer " + cli2Token))
                .andExpect(status().isForbidden());
    }

    private JsonNode waitForStatus(String id, String token, String expectedStatus, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            String resp = mockMvc.perform(get("/api/notifications/" + id)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            last = objectMapper.readTree(resp);
            if (expectedStatus.equals(last.get("notification").get("status").asText())) {
                return last;
            }
            Thread.sleep(60);
        }
        return last;
    }
}
