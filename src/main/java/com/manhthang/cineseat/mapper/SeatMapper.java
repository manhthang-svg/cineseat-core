package com.manhthang.cineseat.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.ReportingPolicy;
import com.manhthang.cineseat.dto.request.CreateSeatRequest;
import com.manhthang.cineseat.dto.request.UpdateSeatRequest;
import com.manhthang.cineseat.dto.response.SeatResponse;
import com.manhthang.cineseat.entity.Seat;

@Mapper(
        componentModel = "spring",
        nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE,
        unmappedTargetPolicy = ReportingPolicy.IGNORE
)
public interface SeatMapper {
    @Mapping(source = "room.id", target = "roomId")
    @Mapping(target = "seatCode", expression = "java(seat.getRowLabel() + seat.getSeatNumber())")
    SeatResponse toResponse(Seat seat);

    Seat toEntity(CreateSeatRequest request);

    void updateEntityFromDto(UpdateSeatRequest request, @MappingTarget Seat seat);
}
