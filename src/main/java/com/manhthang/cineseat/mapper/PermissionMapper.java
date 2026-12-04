package com.manhthang.cineseat.mapper;

import org.mapstruct.Mapper;
import com.manhthang.cineseat.dto.response.PermissionResponse;
import com.manhthang.cineseat.entity.Permissions;

@Mapper(componentModel = "spring")
public interface PermissionMapper {
    PermissionResponse toPermissionResponse(Permissions permissions);
}
