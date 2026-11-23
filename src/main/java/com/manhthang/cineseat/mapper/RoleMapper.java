package com.manhthang.cineseat.mapper;

import org.mapstruct.Mapper;
import com.manhthang.cineseat.dto.response.RoleResponse;
import com.manhthang.cineseat.entity.Roles;

@Mapper(componentModel = "spring" ,uses = PermissionMapper.class)
public interface RoleMapper {
    RoleResponse toRoleResponse(Roles roles);
}
