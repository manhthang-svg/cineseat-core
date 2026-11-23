package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.request.CreateShowtimeRequest;
import com.manhthang.cineseat.dto.response.CreateShowtimeResponse;
import com.manhthang.cineseat.dto.response.ShowtimeSeatMapResponse;
import com.manhthang.cineseat.dto.response.ShowtimeViewResponse;

import java.time.Instant;
import java.util.List;

public interface ShowtimeService {
    CreateShowtimeResponse createShowtime(CreateShowtimeRequest request);

    List<ShowtimeViewResponse> getMovieShowtimes(Long movieId, Instant from, Instant to);

    ShowtimeSeatMapResponse getShowtimeSeats(Long showtimeId);
}
