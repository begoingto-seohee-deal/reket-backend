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

    /**
     * 탈퇴 처리 전 사용자 행을 잠근다. 같은 사용자의 탈퇴·정보 수정 요청을 줄 세운다.
     */
    Optional<User> findByIdForUpdate(@Param("userId") Long userId);

    /**
     * 소프트 삭제. 이미 탈퇴했으면 0건.
     */
    int softDelete(@Param("userId") Long userId);
}
