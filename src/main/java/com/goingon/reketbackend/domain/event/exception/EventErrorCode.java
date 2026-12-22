package com.goingon.reketbackend.domain.event.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum EventErrorCode implements ErrorCode{
    EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 판매 이벤트입니다."),
    EMPTY_EVENT_UPDATE(HttpStatus.BAD_REQUEST, "수정할 이벤트 정보가 없습니다."),
    EVENT_UPDATE_RESTRICTED(HttpStatus.CONFLICT, "판매 시작까지 10분 이상 남아 있어야 이벤트 일정을 변경할 수 있습니다."),
    EVENT_DELETE_RESTRICTED(HttpStatus.CONFLICT, "판매 시작까지 10분 이상 남아 있어야 이벤트를 삭제할 수 있습니다."),
    INVALID_EVENT_START_AT(HttpStatus.BAD_REQUEST, "새 판매 시작 시각은 현재 시각으로부터 최소 10분 후여야 합니다."),
    // 판매 시작 시간과 종료 시간이 잘못된 경우
    INVALID_EVENT_PERIOD(
            HttpStatus.BAD_REQUEST,
            "판매 시작 시간은 종료 시간보다 빨라야 합니다."
    ),

    // 이미 종료된 이벤트
    EVENT_ALREADY_ENDED(
            HttpStatus.GONE,
            "이미 종료된 판매 이벤트입니다."
    );

  // HTTP 상태 코드
    private final HttpStatus httpStatus;

    // 사용자에게 전달할 메시지
    private final String message;

    // enum 상수 이름을 문자열 에러 코드로 사용
    @Override
    public String getCode() {
        return name();
    }
}
