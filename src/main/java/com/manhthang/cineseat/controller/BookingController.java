package com.manhthang.cineseat.controller;

import com.manhthang.cineseat.dto.request.CreateBookingRequest;
import com.manhthang.cineseat.dto.request.PayBookingRequest;
import com.manhthang.cineseat.dto.response.ApiResponse;
import com.manhthang.cineseat.dto.response.BookingDetailResponse;
import com.manhthang.cineseat.dto.response.BookingResponse;
import com.manhthang.cineseat.dto.response.PageResponse;
import com.manhthang.cineseat.service.BookingQueryService;
import com.manhthang.cineseat.service.BookingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
@Tag(name = "Bookings", description = "Hold seats as a pending booking, then pay or cancel (signed-in users)")
public class BookingController {

    private final BookingService bookingService;
    private final BookingQueryService bookingQueryService;

    @GetMapping("/me")
    @Operation(summary = "Bookings of the signed-in user, newest first")
    public ApiResponse<PageResponse<BookingDetailResponse>> getMyBookings(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size
    ) {
        return ApiResponse.success(bookingQueryService.getMyBookings(page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "One booking of the signed-in user, with seats and payment")
    public ApiResponse<BookingDetailResponse> getMyBooking(@PathVariable Long id) {
        return ApiResponse.success(bookingQueryService.getMyBooking(id));
    }

    @PostMapping
    @Operation(summary = "Hold seats and create a pending booking that expires in 10 minutes (requires login and CSRF token)")
    public ResponseEntity<ApiResponse<BookingResponse>> createBooking(
            @Valid @RequestBody CreateBookingRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(bookingService.createBooking(request.showtimeId(), request.seatIds())));
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel a pending booking and free its seats (requires login and CSRF token). Idempotent.")
    public ResponseEntity<Void> cancelBooking(@PathVariable Long id) {
        bookingService.cancelBooking(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/pay")
    @Operation(summary = "Mock payment: confirm a pending booking and sell its seats. Set simulate=FAILED to test a failed payment. Idempotent.")
    public ResponseEntity<ApiResponse<BookingResponse>> payBooking(
            @PathVariable Long id,
            @Valid @RequestBody PayBookingRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.success(
                bookingService.payBooking(id, request.paymentMethod(), request.shouldFail())));
    }
}
