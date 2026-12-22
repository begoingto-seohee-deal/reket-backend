package com.goingon.reketbackend.global.time;

import com.goingon.reketbackend.global.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

/**
 * 서버 기준 현재 시각. 프론트 카운트다운이 기기 시계 대신 이 값으로 오차(offset)를 보정한다. (#26)
 * 화면 표시용이며, 구매·대기 신청 허용 여부는 각 Service가 Clock으로 판단한다.
 * <p>
 * 업무 로직 없이 Clock 값을 그대로 돌려주므로 별도 Service를 두지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class ServerTimeController {

    private final Clock clock;

    @GetMapping("/api/v1/time")
    public ResponseEntity<ApiResponse<ServerTimeResponse>> getServerTime() {
        ServerTimeResponse response = new ServerTimeResponse(clock.millis(), clock.getZone().getId());

        // 캐시된 시각을 받으면 보정이 틀어지므로 저장하지 않게 한다.
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(response));
    }
}
