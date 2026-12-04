package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.request.CreateCinemaRequest;
import com.manhthang.cineseat.dto.request.UpdateCinemaRequest;
import com.manhthang.cineseat.dto.response.CinemaResponse;

import java.util.List;

public interface CinemaService {
    List<CinemaResponse> getActiveCinemas();

    CinemaResponse getCinemaById(Long id);

    CinemaResponse createCinema(CreateCinemaRequest request);

    CinemaResponse updateCinema(Long id, UpdateCinemaRequest request);

    void deleteCinema(Long id);
}
