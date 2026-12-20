package com.goingon.reketbackend.domain.store.mapper;

import com.goingon.reketbackend.domain.store.entity.Store;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

@Mapper
public interface StoreMapper {

    int insert(Store store);

    Optional<Store> findById(@Param("storeId") Long storeId);

    List<Store> findAll(@Param("categoryId") Integer categoryId,
                        @Param("offset") long offset,
                        @Param("size") int size);

    long countAll(@Param("categoryId") Integer categoryId);

    List<Store> findAllByUserId(@Param("userId") Long userId);

    int update(Store store);

    int softDelete(@Param("storeId") Long storeId);
}
