package blue.underwater.booking.controller;

import blue.underwater.booking.dto.BookSlotRequest;
import blue.underwater.booking.dto.CreateSlotRequest;
import blue.underwater.booking.dto.SlotResponse;
import blue.underwater.booking.service.SlotService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SlotController.class)
@TestPropertySource(properties = "cors.allowed-origins=https://maxibottazzi.de,http://localhost:8000")
class SlotControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private SlotService service;

    @Test
    void getAvailableReturnsSlots() throws Exception {
        when(service.getAvailable()).thenReturn(List.of(slot("evt1", false)));

        mvc.perform(get("/api/slots"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value("evt1"))
            .andExpect(jsonPath("$[0].dateTime").value("2026-05-20T10:00:00"))
            .andExpect(jsonPath("$[0].booked").value(false));
    }

    @Test
    void getAllReturnsBookedSlotsToo() throws Exception {
        SlotResponse booked = slot("evt2", true);
        booked.setClientName("Juan");
        when(service.getAll()).thenReturn(List.of(slot("evt1", false), booked));

        mvc.perform(get("/api/slots/all"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[1].booked").value(true))
            .andExpect(jsonPath("$[1].clientName").value("Juan"));
    }

    @Test
    void createReturns201AndParsesDateTime() throws Exception {
        when(service.create(any())).thenReturn(slot("evt1", false));

        mvc.perform(post("/api/slots")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dateTime\":\"2026-05-20T10:00:00\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value("evt1"));

        ArgumentCaptor<CreateSlotRequest> captor = ArgumentCaptor.forClass(CreateSlotRequest.class);
        verify(service).create(captor.capture());
        assertThat(captor.getValue().getDateTime()).isEqualTo(LocalDateTime.of(2026, 5, 20, 10, 0));
    }

    @Test
    void createWithInvalidDateTimeReturns400() throws Exception {
        mvc.perform(post("/api/slots")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dateTime\":\"mañana\"}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void createPropagatesConflict() throws Exception {
        when(service.create(any())).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));

        mvc.perform(post("/api/slots")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dateTime\":\"2026-05-20T10:00:00\"}"))
            .andExpect(status().isConflict());
    }

    @Test
    void deleteReturns204() throws Exception {
        mvc.perform(delete("/api/slots/evt1"))
            .andExpect(status().isNoContent());

        verify(service).delete("evt1");
    }

    @Test
    void deleteBookedSlotReturns409() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(service).delete("evt1");

        mvc.perform(delete("/api/slots/evt1"))
            .andExpect(status().isConflict());
    }

    @Test
    void bookReturnsBookedSlot() throws Exception {
        when(service.book(eq("evt1"), any())).thenReturn(slot("evt1", true));

        mvc.perform(post("/api/slots/evt1/book")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Juan Pérez\",\"email\":\"juan@example.com\",\"lang\":\"en\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.booked").value(true));

        ArgumentCaptor<BookSlotRequest> captor = ArgumentCaptor.forClass(BookSlotRequest.class);
        verify(service).book(eq("evt1"), captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("Juan Pérez");
        assertThat(captor.getValue().getEmail()).isEqualTo("juan@example.com");
        assertThat(captor.getValue().getLang()).isEqualTo("en");
    }

    @Test
    void bookWithoutLangDefaultsToSpanish() throws Exception {
        when(service.book(eq("evt1"), any())).thenReturn(slot("evt1", true));

        mvc.perform(post("/api/slots/evt1/book")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Juan\",\"email\":\"juan@example.com\"}"))
            .andExpect(status().isOk());

        ArgumentCaptor<BookSlotRequest> captor = ArgumentCaptor.forClass(BookSlotRequest.class);
        verify(service).book(eq("evt1"), captor.capture());
        assertThat(captor.getValue().getLang()).isEqualTo("es");
    }

    @Test
    void bookAlreadyBookedReturns409() throws Exception {
        when(service.book(eq("evt1"), any())).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));

        mvc.perform(post("/api/slots/evt1/book")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Juan\",\"email\":\"juan@example.com\"}"))
            .andExpect(status().isConflict());
    }

    @Test
    void corsAllowsConfiguredOrigin() throws Exception {
        mvc.perform(options("/api/slots")
                .header("Origin", "https://maxibottazzi.de")
                .header("Access-Control-Request-Method", "POST"))
            .andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", "https://maxibottazzi.de"));
    }

    @Test
    void corsRejectsUnknownOrigin() throws Exception {
        mvc.perform(options("/api/slots")
                .header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "POST"))
            .andExpect(status().isForbidden());
    }

    @Test
    void corsRejectsUnsupportedMethod() throws Exception {
        mvc.perform(options("/api/slots/evt1")
                .header("Origin", "https://maxibottazzi.de")
                .header("Access-Control-Request-Method", "PUT"))
            .andExpect(status().isForbidden());
    }

    private static SlotResponse slot(String id, boolean booked) {
        SlotResponse s = new SlotResponse();
        s.setId(id);
        s.setDateTime(LocalDateTime.of(2026, 5, 20, 10, 0));
        s.setBooked(booked);
        return s;
    }
}
