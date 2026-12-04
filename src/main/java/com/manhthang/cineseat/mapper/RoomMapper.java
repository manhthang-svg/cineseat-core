package com.manhthang.cineseat.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.ReportingPolicy;
import com.manhthang.cineseat.dto.request.CreateRoomRequest;
import com.manhthang.cineseat.dto.request.UpdateRoomRequest;
import com.manhthang.cineseat.dto.response.RoomResponse;
import com.manhthang.cineseat.entity.Room;

@Mapper(
        componentModel = "spring",
        nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE,
        unmappedTargetPolicy = ReportingPolicy.IGNORE
)
public interface RoomMapper {
    @Mapping(source = "cinema.id", target = "cinemaId")
    @Mapping(source = "cinema.name", target = "cinemaName")
    RoomResponse toResponse(Room room);

    Room toEntity(CreateRoomRequest request);

    void updateEntityFromDto(UpdateRoomRequest request, @MappingTarget Room room);
}
