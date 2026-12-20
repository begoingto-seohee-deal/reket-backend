package com.goingon.reketbackend.domain.category.dto.response;

import com.goingon.reketbackend.domain.category.entity.Category;

public record CategoryResponse(
        Integer categoryId,
        String name
) {

    public static CategoryResponse from(Category category) {
        return new CategoryResponse(category.getCategoryId(), category.getName());
    }
}
