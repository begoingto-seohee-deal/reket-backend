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

    /**
     * 상점 삭제용. 상점 행을 배타 잠금으로 읽는다. 같은 상점의 이벤트 등록(공유 잠금)과 줄을 세운다. (#65)
     */
    Optional<Store> findByIdForUpdate(@Param("storeId") Long storeId);

    /**
     * 소유자 확인용(이벤트·상품 등록·수정·삭제). 상점 행을 공유 잠금으로 읽어, 확인한 트랜잭션이 끝날 때까지
     * 상점이 삭제되지 않게 한다. 공유 잠금끼리는 서로 막지 않는다. (#65, 회의록 12/23 요청 2 합의)
     */
    Optional<Store> findByIdForShare(@Param("storeId") Long storeId);

    List<Store> findAll(@Param("categoryId") Integer categoryId,
                        @Param("offset") long offset,
                        @Param("size") int size);

    long countAll(@Param("categoryId") Integer categoryId);

    List<Store> findAllByUserId(@Param("userId") Long userId);

    int update(Store store);

    int softDelete(@Param("storeId") Long storeId);
}
