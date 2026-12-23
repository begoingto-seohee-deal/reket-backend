package com.goingon.reketbackend.domain.ai.entity;

/**
 * 소개글 말투. 프롬프트에 넣을 설명을 함께 가진다.
 */
public enum DescriptionTone {

    FRIENDLY("친근하고 다정한 '~해요'체"),
    CLEAN("군더더기 없이 깔끔하고 정중한 '~합니다'체"),
    EMOTIONAL("계절과 분위기가 느껴지는 감성적인 '~해요'체");

    private final String guide;

    DescriptionTone(String guide) {
        this.guide = guide;
    }

    public String getGuide() {
        return guide;
    }
}
