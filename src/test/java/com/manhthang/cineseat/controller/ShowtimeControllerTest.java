package com.manhthang.cineseat.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.manhthang.cineseat.dto.response.ShowtimeSeatMapResponse;
import com.manhthang.cineseat.dto.response.ShowtimeSeatResponse;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.SeatType;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.exceptions.GlobalException;
import com.manhthang.cineseat.dto.response.HoldSeatResponse;
import com.manhthang.cineseat.service.ShowtimeSeatService;
import com.manhthang.cineseat.service.ShowtimeService;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ShowtimeControllerTest {

    private MockMvc mockMvc;

    @Mock
    private ShowtimeService showtimeService;

    @Mock
    private ShowtimeSeatService showtimeSeatService;

    @InjectMocks
    private ShowtimeController showtimeController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(showtimeController)
                .setControllerAdvice(new GlobalException())
                .build();
    }

    @Test
    void getShowtimeSeats_Success_Returns200AndSeatMap() throws Exception {
        ShowtimeSeatResponse seat1 = ShowtimeSeatResponse.builder()
                .id(101L)
                .seatId(12L)
                .rowLabel("A")
                .seatNumber(1)
                .seatType(SeatType.REGULAR)
                .price(BigDecimal.valueOf(90000))
                .status(ShowtimeSeatStatus.AVAILABLE)
                .build();

        ShowtimeSeatResponse seat2 = ShowtimeSeatResponse.builder()
                .id(102L)
                .seatId(13L)
                .rowLabel("A")
                .seatNumber(2)
                .seatType(SeatType.VIP)
                .price(BigDecimal.valueOf(120000))
                .status(ShowtimeSeatStatus.SOLD)
                .build();

        ShowtimeSeatMapResponse mapResponse = ShowtimeSeatMapResponse.builder()
                .showtimeId(1L)
                .movieTitle("Khoảng Trời Rực Rỡ")
                .cinemaName("CGV Landmark 81")
                .roomName("Screen 01")
                .startTime(Instant.parse("2026-09-20T19:00:00Z"))
                .endTime(Instant.parse("2026-09-20T21:15:00Z"))
                .totalSeats(2)
                .availableSeats(1)
                .seats(List.of(seat1, seat2))
                .build();

        when(showtimeService.getShowtimeSeats(1L)).thenReturn(mapResponse);

        mockMvc.perform(get("/api/showtimes/1/seats")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.showtimeId").value(1))
                .andExpect(jsonPath("$.data.movieTitle").value("Khoảng Trời Rực Rỡ"))
                .andExpect(jsonPath("$.data.cinemaName").value("CGV Landmark 81"))
                .andExpect(jsonPath("$.data.roomName").value("Screen 01"))
                .andExpect(jsonPath("$.data.totalSeats").value(2))
                .andExpect(jsonPath("$.data.availableSeats").value(1))
                .andExpect(jsonPath("$.data.seats[0].id").value(101))
                .andExpect(jsonPath("$.data.seats[0].seatId").value(12))
                .andExpect(jsonPath("$.data.seats[0].rowLabel").value("A"))
                .andExpect(jsonPath("$.data.seats[0].seatNumber").value(1))
                .andExpect(jsonPath("$.data.seats[0].seatType").value("REGULAR"))
                .andExpect(jsonPath("$.data.seats[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.seats[1].status").value("SOLD"));
    }

    @Test
    void holdSeats_Success_Returns201AndHold() throws Exception {
        Instant expiresAt = Instant.parse("2026-11-23T10:10:00Z");
        when(showtimeSeatService.holdSeats(1L, Set.of(12L)))
                .thenReturn(new HoldSeatResponse("token:42", 1L, List.of(12L), BigDecimal.valueOf(90000), expiresAt));

        mockMvc.perform(post("/api/showtimes/1/holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":[12]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.holdToken").value("token:42"))
                .andExpect(jsonPath("$.data.showtimeId").value(1))
                .andExpect(jsonPath("$.data.seatIds[0]").value(12))
                .andExpect(jsonPath("$.data.totalPrice").value(90000));
    }

    @Test
    void holdSeats_EmptySeatIds_Returns400() throws Exception {
        mockMvc.perform(post("/api/showtimes/1/holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":[]}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(showtimeSeatService);
    }

    @Test
    void holdSeats_SeatTaken_Returns409() throws Exception {
        when(showtimeSeatService.holdSeats(1L, Set.of(12L)))
                .thenThrow(new AppException(ErrorCode.SEAT_ALREADY_BOOKED));

        mockMvc.perform(post("/api/showtimes/1/holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":[12]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SEAT_004"));
    }

    @Test
    void releaseHold_Success_Returns204() throws Exception {
        mockMvc.perform(delete("/api/showtimes/1/holds/3f1c-uuid:42"))
                .andExpect(status().isNoContent());

        verify(showtimeSeatService).releaseHold(1L, "3f1c-uuid:42");
    }

    @Test
    void getShowtimeSeats_NotFound_Returns404() throws Exception {
        when(showtimeService.getShowtimeSeats(99L))
                .thenThrow(new AppException(ErrorCode.SHOWTIME_NOT_FOUND));

        mockMvc.perform(get("/api/showtimes/99/seats")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SHOWTIME_004"));
    }
}
