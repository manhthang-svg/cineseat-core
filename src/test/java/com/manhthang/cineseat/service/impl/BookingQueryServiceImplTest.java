package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.BookingDetailResponse;
import com.manhthang.cineseat.dto.response.PageResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.BookingSeat;
import com.manhthang.cineseat.entity.Cinema;
import com.manhthang.cineseat.entity.Movie;
import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.entity.Room;
import com.manhthang.cineseat.entity.Seat;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.BookingSeatRepository;
import com.manhthang.cineseat.repository.PaymentRepository;
import com.manhthang.cineseat.security.user.CustomUserDetails;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingQueryServiceImplTest {

    private static final Long USER_ID = 42L;
    private static final PageRequest NEWEST_FIRST = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "id"));

    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private BookingSeatRepository bookingSeatRepository;
    @Mock
    private PaymentRepository paymentRepository;

    @InjectMocks
    private BookingQueryServiceImpl service;

    @BeforeEach
    void signIn() {
        Users user = Users.builder().username("customer").email("customer@example.com").password("x").build();
        user.setId(USER_ID);
        CustomUserDetails principal = new CustomUserDetails(user);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getMyBookings_LoadsSeatsAndPaymentsForThePageInOneQueryEach() {
        Booking paid = booking(1L, BookingStatus.CONFIRMED);
        Booking cancelled = booking(2L, BookingStatus.CANCELLED);
        when(bookingRepository.findPageWithShowtimeByUserId(USER_ID, NEWEST_FIRST))
                .thenReturn(new PageImpl<>(List.of(paid, cancelled), NEWEST_FIRST, 2));
        when(bookingSeatRepository.findWithSeatByBookingIdIn(List.of(1L, 2L)))
                .thenReturn(List.of(bookingSeat(paid, 11L, "A", 1), bookingSeat(paid, 12L, "A", 2),
                        bookingSeat(cancelled, 13L, "B", 3)));
        Instant paidAt = Instant.parse("2026-11-23T10:05:00Z");
        when(paymentRepository.findByBookingIdInAndStatusAndDeletedFalse(List.of(1L, 2L), PaymentStatus.SUCCESS))
                .thenReturn(List.of(payment(paid, paidAt)));

        PageResponse<BookingDetailResponse> page = service.getMyBookings(0, 10);

        assertThat(page.totalElements()).isEqualTo(2);
        BookingDetailResponse first = page.content().get(0);
        assertThat(first.bookingId()).isEqualTo(1L);
        assertThat(first.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(first.movieTitle()).isEqualTo("Dune");
        assertThat(first.cinemaName()).isEqualTo("CineSeat Q1");
        assertThat(first.roomName()).isEqualTo("Room 1");
        assertThat(first.seats()).extracting(seat -> seat.rowLabel() + seat.seatNumber()).containsExactly("A1", "A2");
        assertThat(first.paymentMethod()).isEqualTo(PaymentMethod.E_WALLET);
        assertThat(first.paidAt()).isEqualTo(paidAt);

        BookingDetailResponse second = page.content().get(1);
        assertThat(second.seats()).extracting(seat -> seat.rowLabel() + seat.seatNumber()).containsExactly("B3");
        assertThat(second.paymentMethod()).isNull();
    }

    @Test
    void getMyBookings_EmptyPage_SkipsSeatAndPaymentQueries() {
        when(bookingRepository.findPageWithShowtimeByUserId(USER_ID, NEWEST_FIRST))
                .thenReturn(Page.empty(NEWEST_FIRST));

        assertThat(service.getMyBookings(0, 10).content()).isEmpty();
        verifyNoInteractions(bookingSeatRepository, paymentRepository);
    }

    @Test
    void getMyBooking_OfAnotherUser_IsNotFound() {
        when(bookingRepository.findDetailByIdAndUserId(any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getMyBooking(5L))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_FOUND);
    }

    @Test
    void getMyBooking_ReturnsItsSeats() {
        Booking pending = booking(5L, BookingStatus.PENDING);
        when(bookingRepository.findDetailByIdAndUserId(5L, USER_ID)).thenReturn(Optional.of(pending));
        when(bookingSeatRepository.findWithSeatByBookingIdIn(List.of(5L)))
                .thenReturn(List.of(bookingSeat(pending, 11L, "C", 4)));

        BookingDetailResponse response = service.getMyBooking(5L);

        assertThat(response.status()).isEqualTo(BookingStatus.PENDING);
        assertThat(response.seats()).singleElement().satisfies(seat -> assertThat(seat.seatId()).isEqualTo(11L));
        assertThat(response.paidAt()).isNull();
    }

    private Booking booking(Long id, BookingStatus status) {
        Cinema cinema = new Cinema();
        cinema.setName("CineSeat Q1");
        Room room = new Room();
        room.setName("Room 1");
        room.setCinema(cinema);
        Movie movie = new Movie();
        movie.setId(3L);
        movie.setTitle("Dune");
        Showtime showtime = new Showtime();
        showtime.setId(7L);
        showtime.setMovie(movie);
        showtime.setRoom(room);
        Booking booking = new Booking();
        booking.setId(id);
        booking.setStatus(status);
        booking.setShowtime(showtime);
        booking.setTotalAmount(BigDecimal.valueOf(90_000));
        return booking;
    }

    private BookingSeat bookingSeat(Booking booking, Long seatId, String row, int number) {
        Seat seat = new Seat();
        seat.setId(seatId);
        seat.setRowLabel(row);
        seat.setSeatNumber(number);
        BookingSeat bookingSeat = new BookingSeat();
        bookingSeat.setBooking(booking);
        bookingSeat.setSeat(seat);
        bookingSeat.setPrice(BigDecimal.valueOf(90_000));
        return bookingSeat;
    }

    private Payment payment(Booking booking, Instant paidAt) {
        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setPaymentMethod(PaymentMethod.E_WALLET);
        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setPaidAt(paidAt);
        return payment;
    }
}
