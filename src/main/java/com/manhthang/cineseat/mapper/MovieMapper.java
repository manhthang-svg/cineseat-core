package com.manhthang.cineseat.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.ReportingPolicy;
import com.manhthang.cineseat.dto.request.CreateMovieRequest;
import com.manhthang.cineseat.dto.request.UpdateMovieRequest;
import com.manhthang.cineseat.dto.response.MovieResponse;
import com.manhthang.cineseat.entity.Movie;

@Mapper(
        componentModel = "spring",
        nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE,
        unmappedTargetPolicy = ReportingPolicy.IGNORE
)
public interface MovieMapper {
    MovieResponse toResponse(Movie movie);

    Movie toEntity(CreateMovieRequest request);

    void updateEntityFromDto(UpdateMovieRequest request, @MappingTarget Movie movie);
}
