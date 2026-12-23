package com.goingon.reketbackend.domain.ai.client;

/**
 * 외부 AI에 글 생성을 요청하는 공통 창구. 기능별 프롬프트와 입력은 부르는 Service가 만든다.
 */
public interface AiTextClient {

    /**
     * 트랜잭션 밖에서 부른다. 응답까지 몇 초가 걸려, 안에서 부르면 그동안 DB 연결을 붙잡는다.
     *
     * @param instructions 역할과 규칙
     * @param input        사용자가 입력했거나 서버가 집계한 데이터
     * @return 비어 있지 않은 응답 글. 실패하면 AI_GENERATION_FAILED
     */
    String generate(String instructions, String input);
}
