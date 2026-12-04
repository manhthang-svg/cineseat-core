package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.request.CreateMovieRequest;
import com.manhthang.cineseat.dto.request.UpdateMovieRequest;
import com.manhthang.cineseat.dto.response.MovieResponse;
import com.manhthang.cineseat.dto.response.PageResponse;
import com.manhthang.cineseat.enums.MovieSort;

public interface MovieService {
    PageResponse<MovieResponse> browse(String query, int page, int size, MovieSort sort);

    MovieResponse getMovieById(Long id);

    MovieResponse createMovie(CreateMovieRequest request);

    MovieResponse updateMovie(Long id, UpdateMovieRequest request);

    void deleteMovie(Long id);
}
