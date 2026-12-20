package com.goingon.reketbackend.domain.category.mapper;

import com.goingon.reketbackend.domain.category.entity.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface CategoryMapper {

    List<Category> findAll();

    boolean existsById(@Param("categoryId") Integer categoryId);
}
