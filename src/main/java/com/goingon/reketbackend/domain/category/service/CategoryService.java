package com.goingon.reketbackend.domain.category.service;

import com.goingon.reketbackend.domain.category.dto.response.CategoryResponse;

import java.util.List;

public interface CategoryService {

    List<CategoryResponse> getCategories();

    /**
     * 다른 도메인(상점 등)에서 카테고리 존재를 확인할 때 사용한다.
     * 없으면 BusinessException(CATEGORY_NOT_FOUND).
     */
    void validateExists(Integer categoryId);
}
