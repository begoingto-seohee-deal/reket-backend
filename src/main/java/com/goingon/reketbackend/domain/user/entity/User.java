package com.goingon.reketbackend.domain.user.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    private Long userId;
    private String email;
    private String password;
    private String name;
    private String phoneNumber;
    private boolean isDeleted;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    private User(String email, String encodedPassword, String name, String phoneNumber) {
        this.email = email;
        this.password = encodedPassword;
        this.name = name;
        this.phoneNumber = phoneNumber;
    }

    /**
     * 신규 회원 생성. password는 반드시 PasswordEncoder로 해싱된 값을 넘긴다.
     * userId, createdAt, updatedAt은 DB가 채운다.
     */
    public static User create(String email, String encodedPassword, String name, String phoneNumber) {
        return new User(email, encodedPassword, name, phoneNumber);
    }

    /**
     * 내 정보 수정. 이메일(로그인 ID)과 비밀번호는 바꾸지 않는다.
     */
    public void updateProfile(String name, String phoneNumber) {
        this.name = name;
        this.phoneNumber = phoneNumber;
    }
}
