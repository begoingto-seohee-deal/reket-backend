package com.goingon.reketbackend.domain.user.mapper;

import com.goingon.reketbackend.domain.user.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

@Mapper
public interface UserMapper {
    Optional<User> findById(@Param("userId") Long userId);

    Optional<User> findByEmail(@Param("email") String email);

    int insert(User user);

    int updateProfile(User user);
}
