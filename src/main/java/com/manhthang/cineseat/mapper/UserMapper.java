package com.manhthang.cineseat.mapper;

import org.mapstruct.Mapper;
import com.manhthang.cineseat.dto.response.UserResponse;
import com.manhthang.cineseat.entity.Users;

@Mapper(componentModel = "spring",uses = RoleMapper.class)
public interface UserMapper {
    UserResponse toUserResponse(Users users);
}
