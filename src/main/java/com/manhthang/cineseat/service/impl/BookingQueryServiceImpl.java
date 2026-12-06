package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.BookedSeatResponse;
import com.manhthang.cineseat.dto.response.BookingDetailResponse;
import com.manhthang.cineseat.dto.response.PageResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.BookingSeat;
import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.entity.Seat;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.BookingSeatRepository;
import com.manhthang.cineseat.repository.PaymentRepository;
import com.manhthang.cineseat.service.BookingQueryService;
import com.manhthang.cineseat.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BookingQueryServiceImpl implements BookingQueryService {

    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final PaymentRepository paymentRepository;

    @Override
    public PageResponse<BookingDetailResponse> getMyBookings(int page, int size) {
        Long userId = SecurityUtils.getRequiredCurrentUser().getId();
        Page<Booking> bookings = bookingRepository.findPageWithShowtimeByUserId(
                userId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")));

        List<Long> bookingIds = bookings.getContent().stream().map(Booking::getId).toList();
        Map<Long, List<BookedSeatResponse>> seatsByBooking = seatsByBooking(bookingIds);
        Map<Long, Payment> paymentByBooking = successfulPayments(bookingIds);

        return PageResponse.from(bookings.map(booking -> toResponse(
                booking, seatsByBooking.getOrDefault(booking.getId(), List.of()), paymentByBooking.get(booking.getId()))));
    }

    @Override
    public BookingDetailResponse getMyBooking(Long bookingId) {
        Long userId = SecurityUtils.getRequiredCurrentUser().getId();
        Booking booking = bookingRepository.findDetailByIdAndUserId(bookingId, userId)
                .orElseThrow(() -> new AppException(ErrorCode.BOOKING_NOT_FOUND));
        List<Long> ids = List.of(bookingId);
        return toResponse(booking, seatsByBooking(ids).getOrDefault(bookingId, List.of()),
                successfulPayments(ids).get(bookingId));
    }

    private Map<Long, List<BookedSeatResponse>> seatsByBooking(List<Long> bookingIds) {
        if (bookingIds.isEmpty()) {
            return Map.of();
        }
        return bookingSeatRepository.findWithSeatByBookingIdIn(bookingIds).stream()
                .collect(Collectors.groupingBy(bookingSeat -> bookingSeat.getBooking().getId(),
                        Collectors.mapping(BookingQueryServiceImpl::toSeatResponse, Collectors.toList())));
    }

    private Map<Long, Payment> successfulPayments(List<Long> bookingIds) {
        if (bookingIds.isEmpty()) {
            return Map.of();
        }
        return paymentRepository.findByBookingIdInAndStatusAndDeletedFalse(bookingIds, PaymentStatus.SUCCESS).stream()
                .collect(Collectors.toMap(payment -> payment.getBooking().getId(), Function.identity(), (a, b) -> a));
    }

    private static BookedSeatResponse toSeatResponse(BookingSeat bookingSeat) {
        Seat seat = bookingSeat.getSeat();
        return new BookedSeatResponse(seat.getId(), seat.getRowLabel(), seat.getSeatNumber(),
                seat.getSeatType(), bookingSeat.getPrice());
    }

    private static BookingDetailResponse toResponse(Booking booking, List<BookedSeatResponse> seats, Payment payment) {
        Showtime showtime = booking.getShowtime();
        return new BookingDetailResponse(
                booking.getId(),
                booking.getStatus(),
                booking.getTotalAmount(),
                booking.getCreatedAt(),
                booking.getExpiresAt(),
                showtime.getId(),
                showtime.getStartTime(),
                showtime.getEndTime(),
                showtime.getMovie().getId(),
                showtime.getMovie().getTitle(),
                showtime.getMovie().getPosterUrl(),
                showtime.getRoom().getCinema().getName(),
                showtime.getRoom().getCinema().getAddress(),
                showtime.getRoom().getName(),
                seats,
                payment == null ? null : payment.getPaymentMethod(),
                payment == null ? null : payment.getPaidAt()
        );
    }
}
