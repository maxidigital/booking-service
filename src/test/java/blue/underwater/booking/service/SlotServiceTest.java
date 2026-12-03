package blue.underwater.booking.service;

import blue.underwater.booking.dto.BookSlotRequest;
import blue.underwater.booking.dto.CreateSlotRequest;
import blue.underwater.booking.dto.SlotResponse;
import blue.underwater.booking.support.FakeHttpServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class SlotServiceTest {

    private static final String SLOT_JSON =
        "{\"id\":\"evt123\",\"dateTime\":\"2026-05-20T10:00:00\",\"booked\":false}";
    private static final String BOOKED_JSON =
        "{\"id\":\"evt123\",\"dateTime\":\"2026-05-20T10:00:00\",\"booked\":true,"
            + "\"clientName\":\"Juan\",\"clientEmail\":\"juan@example.com\"}";

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private FakeHttpServer calendar;
    private EmailNotificationService email;
    private SlotService service;

    @BeforeEach
    void setUp() throws Exception {
        calendar = new FakeHttpServer();
        email = mock(EmailNotificationService.class);
        service = new SlotService(email, mapper);
        ReflectionTestUtils.setField(service, "calendarServiceBase", calendar.baseUrl());
        ReflectionTestUtils.setField(service, "durationMinutes", 120);
        ReflectionTestUtils.setField(service, "calendarAccount", "maxi");
        ReflectionTestUtils.setField(service, "calendarName", "masajes");
    }

    @AfterEach
    void tearDown() {
        calendar.close();
    }

    // --- listar ---

    @Test
    void getAvailableAsksCalendarForFreeSlotsOnly() {
        calendar.respond(200, "[" + SLOT_JSON + "]");

        List<SlotResponse> slots = service.getAvailable();

        assertThat(slots).hasSize(1);
        assertThat(slots.get(0).getId()).isEqualTo("evt123");
        assertThat(slots.get(0).getDateTime()).isEqualTo(LocalDateTime.of(2026, 5, 20, 10, 0));
        assertThat(slots.get(0).isBooked()).isFalse();
        FakeHttpServer.Request req = calendar.lastRequest();
        assertThat(req.method()).isEqualTo("GET");
        assertThat(req.uri()).isEqualTo("/slots?account=maxi&calendar=masajes&all=false");
    }

    @Test
    void getAllAsksCalendarForAllSlots() {
        calendar.respond(200, "[" + SLOT_JSON + "," + BOOKED_JSON + "]");

        List<SlotResponse> slots = service.getAll();

        assertThat(slots).hasSize(2);
        assertThat(slots.get(1).isBooked()).isTrue();
        assertThat(slots.get(1).getClientName()).isEqualTo("Juan");
        assertThat(calendar.lastRequest().uri()).endsWith("&all=true");
    }

    @Test
    void getAvailableFailsWith500WhenCalendarFails() {
        calendar.respond(503, "");

        assertStatus(() -> service.getAvailable(), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void getAvailableFailsWith500OnInvalidJson() {
        calendar.respond(200, "not json");

        assertStatus(() -> service.getAvailable(), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void getAvailableFailsWith500WhenCalendarIsUnreachable() {
        calendar.close();

        assertStatus(() -> service.getAvailable(), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    // --- crear ---

    @Test
    void createSendsStartAndEndUsingSessionDuration() throws Exception {
        calendar.respond(201, SLOT_JSON);
        CreateSlotRequest req = new CreateSlotRequest();
        req.setDateTime(LocalDateTime.of(2026, 5, 20, 10, 0));

        SlotResponse slot = service.create(req);

        assertThat(slot.getId()).isEqualTo("evt123");
        FakeHttpServer.Request sent = calendar.lastRequest();
        assertThat(sent.method()).isEqualTo("POST");
        assertThat(sent.uri()).isEqualTo("/slots");
        assertThat(sent.contentType()).isEqualTo("application/json");
        JsonNode body = mapper.readTree(sent.body());
        assertThat(body.get("account").asText()).isEqualTo("maxi");
        assertThat(body.get("calendar").asText()).isEqualTo("masajes");
        assertThat(body.get("start").asText()).isEqualTo("2026-05-20T10:00");
        assertThat(body.get("end").asText()).isEqualTo("2026-05-20T12:00");
        assertThat(body.get("timeZone").asText()).isEqualTo("Europe/Berlin");
    }

    @Test
    void createRespectsConfiguredDuration() throws Exception {
        ReflectionTestUtils.setField(service, "durationMinutes", 90);
        calendar.respond(201, SLOT_JSON);
        CreateSlotRequest req = new CreateSlotRequest();
        req.setDateTime(LocalDateTime.of(2026, 5, 20, 23, 0));

        service.create(req);

        JsonNode body = mapper.readTree(calendar.lastRequest().body());
        assertThat(body.get("end").asText()).isEqualTo("2026-05-21T00:30");
    }

    @Test
    void createReturns409WhenSlotAlreadyExists() {
        calendar.respond(409, "");
        CreateSlotRequest req = new CreateSlotRequest();
        req.setDateTime(LocalDateTime.of(2026, 5, 20, 10, 0));

        assertStatus(() -> service.create(req), HttpStatus.CONFLICT);
    }

    @Test
    void createReturns500OnUnexpectedStatus() {
        calendar.respond(200, SLOT_JSON);
        CreateSlotRequest req = new CreateSlotRequest();
        req.setDateTime(LocalDateTime.of(2026, 5, 20, 10, 0));

        assertStatus(() -> service.create(req), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void createReturns500WithoutDateTime() {
        assertStatus(() -> service.create(new CreateSlotRequest()), HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(calendar.requests()).isEmpty();
    }

    // --- borrar ---

    @Test
    void deleteCallsCalendarWithIdAndCalendar() {
        calendar.respond(204, "");

        service.delete("evt123");

        FakeHttpServer.Request req = calendar.lastRequest();
        assertThat(req.method()).isEqualTo("DELETE");
        assertThat(req.uri()).isEqualTo("/slots/evt123?account=maxi&calendar=masajes");
    }

    @Test
    void deleteReturns409ForBookedSlot() {
        calendar.respond(409, "");

        assertStatus(() -> service.delete("evt123"), HttpStatus.CONFLICT);
    }

    @Test
    void deleteReturns404ForUnknownSlot() {
        calendar.respond(404, "");

        assertStatus(() -> service.delete("nope"), HttpStatus.NOT_FOUND);
    }

    // --- reservar ---

    @Test
    void bookSendsClientDataAndNotifiesByEmail() throws Exception {
        calendar.respond(200, BOOKED_JSON);
        BookSlotRequest req = bookRequest("Juan Pérez", "juan@example.com", "en");

        SlotResponse slot = service.book("evt123", req);

        assertThat(slot.isBooked()).isTrue();
        FakeHttpServer.Request sent = calendar.lastRequest();
        assertThat(sent.method()).isEqualTo("POST");
        assertThat(sent.uri()).isEqualTo("/slots/evt123/book");
        JsonNode body = mapper.readTree(sent.body());
        assertThat(body.get("account").asText()).isEqualTo("maxi");
        assertThat(body.get("calendar").asText()).isEqualTo("masajes");
        assertThat(body.get("name").asText()).isEqualTo("Juan Pérez");
        assertThat(body.get("email").asText()).isEqualTo("juan@example.com");
        verify(email).notifyBooking("Juan Pérez", "juan@example.com",
            LocalDateTime.of(2026, 5, 20, 10, 0), "en");
    }

    @Test
    void bookEscapesQuotesAndBackslashesInName() throws Exception {
        calendar.respond(200, BOOKED_JSON);

        service.book("evt123", bookRequest("Juan \"el\" \\ Pérez", "juan@example.com", null));

        JsonNode body = mapper.readTree(calendar.lastRequest().body());
        assertThat(body.get("name").asText()).isEqualTo("Juan \"el\" \\ Pérez");
    }

    @Test
    void bookDefaultsLanguageToSpanish() {
        calendar.respond(200, BOOKED_JSON);

        service.book("evt123", bookRequest("Juan", "juan@example.com", null));

        verify(email).notifyBooking(anyString(), anyString(), any(), org.mockito.ArgumentMatchers.eq("es"));
    }

    @Test
    void bookReturns409WhenAlreadyBookedAndDoesNotSendEmail() {
        calendar.respond(409, "");

        assertStatus(() -> service.book("evt123", bookRequest("Juan", "juan@example.com", "es")),
            HttpStatus.CONFLICT);
        verify(email, never()).notifyBooking(any(), any(), any(), any());
    }

    @Test
    void bookReturns404ForUnknownSlot() {
        calendar.respond(404, "");

        assertStatus(() -> service.book("nope", bookRequest("Juan", "juan@example.com", "es")),
            HttpStatus.NOT_FOUND);
        verify(email, never()).notifyBooking(any(), any(), any(), any());
    }

    @Test
    void bookReturns500OnCalendarError() {
        calendar.respond(500, "");

        assertStatus(() -> service.book("evt123", bookRequest("Juan", "juan@example.com", "es")),
            HttpStatus.INTERNAL_SERVER_ERROR);
        verify(email, never()).notifyBooking(any(), any(), any(), any());
    }

    private static BookSlotRequest bookRequest(String name, String mail, String lang) {
        BookSlotRequest req = new BookSlotRequest();
        req.setName(name);
        req.setEmail(mail);
        req.setLang(lang);
        return req;
    }

    private static void assertStatus(Runnable call, HttpStatus expected) {
        assertThatThrownBy(call::run)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(expected));
    }
}
