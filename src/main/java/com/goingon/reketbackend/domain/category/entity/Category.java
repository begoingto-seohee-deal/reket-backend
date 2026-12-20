package com.goingon.reketbackend.domain.category.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 카테고리는 infra/mysql/init/02-seed.sql로만 관리한다. (조회 전용)
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Category {

    private Integer categoryId;
    private String name;
}
