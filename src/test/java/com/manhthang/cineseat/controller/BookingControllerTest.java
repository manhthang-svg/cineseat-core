package com.manhthang.cineseat.controller;

import com.manhthang.cineseat.dto.response.BookedSeatResponse;
import com.manhthang.cineseat.dto.response.BookingDetailResponse;
import com.manhthang.cineseat.dto.response.BookingResponse;
import com.manhthang.cineseat.dto.response.PageResponse;
import com.manhthang.cineseat.dto.response.VnpayPaymentUrlResponse;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.exceptions.GlobalException;
import com.manhthang.cineseat.enums.SeatType;
import com.manhthang.cineseat.service.BookingQueryService;
import com.manhthang.cineseat.service.BookingService;
import com.manhthang.cineseat.service.VnpayService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class BookingControllerTest {

    private MockMvc mockMvc;

    @Mock
    private BookingService bookingService;
    @Mock
    private BookingQueryService bookingQueryService;
    @Mock
    private VnpayService vnpayService;

    @InjectMocks
    private BookingController bookingController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(bookingController)
                .setControllerAdvice(new GlobalException())
                .build();
    }

    @Test
    void createBooking_Success_Returns201AndPendingBooking() throws Exception {
        Instant expiresAt = Instant.parse("2026-11-23T10:10:00Z");
        when(bookingService.createBooking(1L, Set.of(12L)))
                .thenReturn(new BookingResponse(5L, 1L, BookingStatus.PENDING, List.of(12L),
                        BigDecimal.valueOf(90000), expiresAt));

        mockMvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"showtimeId\":1,\"seatIds\":[12]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.bookingId").value(5))
                .andExpect(jsonPath("$.data.showtimeId").value(1))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.seatIds[0]").value(12))
                .andExpect(jsonPath("$.data.totalAmount").value(90000));
    }

    @Test
    void createBooking_EmptySeatIds_Returns400() throws Exception {
        mockMvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"showtimeId\":1,\"seatIds\":[]}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(bookingService);
    }

    @Test
    void createBooking_MissingShowtime_Returns400() throws Exception {
        mockMvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":[12]}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(bookingService);
    }

    @Test
    void createBooking_SeatTaken_Returns409() throws Exception {
        when(bookingService.createBooking(1L, Set.of(12L)))
                .thenThrow(new AppException(ErrorCode.SEAT_ALREADY_BOOKED));

        mockMvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"showtimeId\":1,\"seatIds\":[12]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SEAT_004"));
    }

    @Test
    void cancelBooking_Success_Returns204() throws Exception {
        mockMvc.perform(post("/api/bookings/5/cancel"))
                .andExpect(status().isNoContent());

        verify(bookingService).cancelBooking(5L);
    }

    @Test
    void cancelBooking_NotFound_Returns404() throws Exception {
        doThrow(new AppException(ErrorCode.BOOKING_NOT_FOUND)).when(bookingService).cancelBooking(5L);

        mockMvc.perform(post("/api/bookings/5/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_001"));
    }

    @Test
    void cancelBooking_AlreadyPaid_Returns409() throws Exception {
        doThrow(new AppException(ErrorCode.BOOKING_NOT_PENDING)).when(bookingService).cancelBooking(5L);

        mockMvc.perform(post("/api/bookings/5/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_002"));
    }

    @Test
    void payBooking_Success_Returns200AndConfirmedBooking() throws Exception {
        when(bookingService.payBooking(5L, PaymentMethod.E_WALLET, false))
                .thenReturn(new BookingResponse(5L, 1L, BookingStatus.CONFIRMED, List.of(12L),
                        BigDecimal.valueOf(90000), Instant.parse("2026-11-23T10:10:00Z")));

        mockMvc.perform(post("/api/bookings/5/pay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"E_WALLET\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
    }

    @Test
    void payBooking_SimulateFailed_PassesFailureFlagAndReturns402() throws Exception {
        when(bookingService.payBooking(5L, PaymentMethod.CREDIT_CARD, true))
                .thenThrow(new AppException(ErrorCode.PAYMENT_FAILED));

        mockMvc.perform(post("/api/bookings/5/pay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"CREDIT_CARD\",\"simulate\":\"FAILED\"}"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PAYMENT_001"));
    }

    @Test
    void payBooking_MissingPaymentMethod_Returns400() throws Exception {
        mockMvc.perform(post("/api/bookings/5/pay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(bookingService);
    }

    @Test
    void payBooking_Expired_Returns409() throws Exception {
        when(bookingService.payBooking(5L, PaymentMethod.E_WALLET, false))
                .thenThrow(new AppException(ErrorCode.BOOKING_EXPIRED));

        mockMvc.perform(post("/api/bookings/5/pay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"E_WALLET\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_003"));
    }

    @Test
    void getMyBookings_ReturnsPageOfBookings() throws Exception {
        BookingDetailResponse booking = new BookingDetailResponse(5L, BookingStatus.CONFIRMED, BigDecimal.valueOf(90000),
                Instant.parse("2026-11-23T10:00:00Z"), Instant.parse("2026-11-23T10:10:00Z"), 1L,
                Instant.parse("2026-11-24T12:00:00Z"), Instant.parse("2026-11-24T14:00:00Z"), 3L, "Dune", null,
                "CineSeat Q1", "1 Le Loi", "Room 1",
                List.of(new BookedSeatResponse(12L, "A", 2, SeatType.REGULAR, BigDecimal.valueOf(90000))),
                PaymentMethod.E_WALLET, Instant.parse("2026-11-23T10:05:00Z"));
        when(bookingQueryService.getMyBookings(0, 10))
                .thenReturn(new PageResponse<>(List.of(booking), 0, 10, 1, 1, true, true));

        mockMvc.perform(get("/api/bookings/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].bookingId").value(5))
                .andExpect(jsonPath("$.data.content[0].movieTitle").value("Dune"))
                .andExpect(jsonPath("$.data.content[0].seats[0].rowLabel").value("A"))
                .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    void getMyBooking_NotFound_Returns404() throws Exception {
        when(bookingQueryService.getMyBooking(5L)).thenThrow(new AppException(ErrorCode.BOOKING_NOT_FOUND));

        mockMvc.perform(get("/api/bookings/5"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_001"));
    }

    @Test
    void createVnpayPaymentUrl_UsesRealIpHeaderFromProxy() throws Exception {
        Instant expiresAt = Instant.parse("2026-12-11T03:10:00Z");
        when(vnpayService.createPaymentUrl(5L, "203.0.113.7"))
                .thenReturn(new VnpayPaymentUrlResponse(5L, "5T1", "https://sandbox.vnpayment.vn/pay?x=1", expiresAt));

        mockMvc.perform(post("/api/bookings/5/vnpay").header("X-Real-IP", "203.0.113.7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.txnRef").value("5T1"))
                .andExpect(jsonPath("$.data.paymentUrl").value("https://sandbox.vnpayment.vn/pay?x=1"));
    }

    @Test
    void createVnpayPaymentUrl_WithoutProxyHeader_UsesRemoteAddress() throws Exception {
        when(vnpayService.createPaymentUrl(5L, "127.0.0.1"))
                .thenReturn(new VnpayPaymentUrlResponse(5L, "5T1", "https://sandbox.vnpayment.vn/pay?x=1", Instant.now()));

        mockMvc.perform(post("/api/bookings/5/vnpay").with(request -> {
                    request.setRemoteAddr("127.0.0.1");
                    return request;
                }))
                .andExpect(status().isOk());

        verify(vnpayService).createPaymentUrl(5L, "127.0.0.1");
    }

    @Test
    void createVnpayPaymentUrl_ExpiredBooking_Returns409() throws Exception {
        when(vnpayService.createPaymentUrl(5L, "127.0.0.1"))
                .thenThrow(new AppException(ErrorCode.BOOKING_EXPIRED));

        mockMvc.perform(post("/api/bookings/5/vnpay"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_003"));
    }
}
