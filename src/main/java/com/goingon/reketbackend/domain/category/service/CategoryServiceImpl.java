package com.goingon.reketbackend.domain.category.service;

import com.goingon.reketbackend.domain.category.dto.response.CategoryResponse;
import com.goingon.reketbackend.domain.category.exception.CategoryErrorCode;
import com.goingon.reketbackend.domain.category.mapper.CategoryMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CategoryServiceImpl implements CategoryService {

    private final CategoryMapper categoryMapper;

    @Override
    public List<CategoryResponse> getCategories() {
        return categoryMapper.findAll().stream()
                .map(CategoryResponse::from)
                .toList();
    }

    @Override
    public void validateExists(Integer categoryId) {
        if (!categoryMapper.existsById(categoryId)) {
            throw new BusinessException(CategoryErrorCode.CATEGORY_NOT_FOUND);
        }
    }
}
