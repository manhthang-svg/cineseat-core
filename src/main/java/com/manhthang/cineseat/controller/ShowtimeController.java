package com.manhthang.cineseat.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.manhthang.cineseat.dto.request.HoldSeatRequest;
import com.manhthang.cineseat.dto.response.ApiResponse;
import com.manhthang.cineseat.dto.response.HoldSeatResponse;
import com.manhthang.cineseat.dto.response.ShowtimeSeatMapResponse;
import com.manhthang.cineseat.service.ShowtimeSeatService;
import com.manhthang.cineseat.service.ShowtimeService;

@Validated
@RestController
@RequestMapping("/api/showtimes")
@RequiredArgsConstructor
@Tag(name = "Showtimes", description = "Showtime seat map (public) and seat holds (signed-in users)")
public class ShowtimeController {

    private final ShowtimeService showtimeService;
    private final ShowtimeSeatService showtimeSeatService;

    @GetMapping("/{id}/seats")
    @Operation(summary = "Get seat map and availability for a showtime")
    public ApiResponse<ShowtimeSeatMapResponse> getShowtimeSeats(@PathVariable Long id) {
        return ApiResponse.success(showtimeService.getShowtimeSeats(id));
    }

    @PostMapping("/{id}/holds")
    @Operation(summary = "Hold seats of a showtime for 10 minutes (requires login and CSRF token)")
    public ResponseEntity<ApiResponse<HoldSeatResponse>> holdSeats(
            @PathVariable Long id,
            @Valid @RequestBody HoldSeatRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(showtimeSeatService.holdSeats(id, request.seatIds())));
    }

    @DeleteMapping("/{id}/holds/{holdToken}")
    @Operation(summary = "Release a seat hold before it expires (requires login and CSRF token). Idempotent.")
    public ResponseEntity<Void> releaseHold(
            @PathVariable Long id,
            @PathVariable @NotBlank @Size(max = 64) String holdToken
    ) {
        showtimeSeatService.releaseHold(id, holdToken);
        return ResponseEntity.noContent().build();
    }
}
