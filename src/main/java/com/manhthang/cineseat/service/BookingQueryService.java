package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.response.BookingDetailResponse;
import com.manhthang.cineseat.dto.response.PageResponse;

public interface BookingQueryService {

    PageResponse<BookingDetailResponse> getMyBookings(int page, int size);

    BookingDetailResponse getMyBooking(Long bookingId);
}
