package blue.underwater.booking.service;

import blue.underwater.booking.support.FakeHttpServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Calls notifyBooking directly (no Spring proxy), so it runs synchronously.
 */
class EmailNotificationServiceTest {

    private static final LocalDateTime WEDNESDAY = LocalDateTime.of(2026, 5, 20, 10, 0);

    private final ObjectMapper mapper = new ObjectMapper();
    private FakeHttpServer emailServer;
    private EmailNotificationService service;

    @BeforeEach
    void setUp() throws Exception {
        emailServer = new FakeHttpServer();
        emailServer.respond(200, "{}");
        service = new EmailNotificationService();
        ReflectionTestUtils.setField(service, "ownerEmail", "owner@example.com");
        ReflectionTestUtils.setField(service, "emailServiceUrl", emailServer.baseUrl() + "/send/internal");
    }

    @AfterEach
    void tearDown() {
        emailServer.close();
    }

    @Test
    void sendsOwnerNotificationAndClientConfirmation() throws Exception {
        service.notifyBooking("Juan Pérez", "juan@example.com", WEDNESDAY, "es");

        List<JsonNode> mails = sentMails();
        assertThat(mails).hasSize(2);
        assertThat(mails).allSatisfy(m -> {
            assertThat(m.get("app").asText()).isEqualTo("booking-service");
            assertThat(m.get("from").asText()).isEqualTo("noreply@maxibottazzi.de");
            assertThat(m.get("fromName").asText()).isEqualTo("maxibottazzi.de");
        });
        assertThat(emailServer.requests()).allSatisfy(r -> {
            assertThat(r.method()).isEqualTo("POST");
            assertThat(r.uri()).isEqualTo("/send/internal");
            assertThat(r.contentType()).isEqualTo("application/json");
        });
    }

    @Test
    void ownerNotificationIsInSpanishAndIncludesClientEmail() throws Exception {
        service.notifyBooking("Juan Pérez", "juan@example.com", WEDNESDAY, "en");

        JsonNode owner = mailTo("owner@example.com");
        assertThat(owner.get("subject").asText())
            .isEqualTo("Nueva reserva — Juan Pérez, Miércoles 20 de mayo 10:00h");
        assertThat(owner.get("html").asText())
            .contains("// nueva reserva")
            .contains("Juan Pérez")
            .contains("juan@example.com");
    }

    @Test
    void clientConfirmationInSpanish() throws Exception {
        service.notifyBooking("Juan", "juan@example.com", WEDNESDAY, "es");

        JsonNode client = mailTo("juan@example.com");
        assertThat(client.get("subject").asText())
            .isEqualTo("Reserva confirmada — Miércoles 20 de mayo 10:00h");
        assertThat(client.get("html").asText())
            .contains("Muchas gracias por tu reserva.")
            .contains("Nos vemos el miércoles 20 de mayo.")
            .contains("10:00 h")
            .doesNotContain("// email");
    }

    @Test
    void clientConfirmationInEnglish() throws Exception {
        service.notifyBooking("John", "john@example.com", WEDNESDAY, "en");

        JsonNode client = mailTo("john@example.com");
        assertThat(client.get("subject").asText())
            .isEqualTo("Your booking — Wednesday, May 20 10:00h");
        assertThat(client.get("html").asText())
            .contains("// booking confirmed")
            .contains("Thank you for your booking.")
            .contains("See you on Wednesday, May 20.");
    }

    @Test
    void escapesHtmlAndJsonInClientName() throws Exception {
        service.notifyBooking("<b>Juan</b> \"J\" & co", "juan@example.com", WEDNESDAY, "es");

        JsonNode client = mailTo("juan@example.com");
        assertThat(client.get("html").asText())
            .contains("&lt;b>Juan&lt;/b> \"J\" &amp; co")
            .doesNotContain("<b>Juan");
    }

    @Test
    void doesNotThrowWhenEmailServiceIsDown() {
        emailServer.close();

        assertThatCode(() -> service.notifyBooking("Juan", "juan@example.com", WEDNESDAY, "es"))
            .doesNotThrowAnyException();
    }

    private List<JsonNode> sentMails() throws Exception {
        List<JsonNode> out = new java.util.ArrayList<>();
        for (FakeHttpServer.Request r : emailServer.requests()) {
            out.add(mapper.readTree(r.body()));
        }
        return out;
    }

    private JsonNode mailTo(String to) throws Exception {
        return sentMails().stream()
            .filter(m -> m.get("to").asText().equals(to))
            .findFirst()
            .orElseThrow(() -> new AssertionError("No email sent to " + to));
    }
}
