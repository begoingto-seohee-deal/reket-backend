package com.goingon.reketbackend.domain.store.controller;

import com.goingon.reketbackend.domain.store.dto.request.StoreRequest;
import com.goingon.reketbackend.domain.store.dto.request.StoreSearchRequest;
import com.goingon.reketbackend.domain.store.dto.response.StoreResponse;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.response.ApiResponse;
import com.goingon.reketbackend.global.response.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class StoreController {

    private final StoreService storeService;

    @PostMapping("/api/v1/stores")
    public ResponseEntity<ApiResponse<StoreResponse>> register(@AuthenticationPrincipal Long userId,
                                                               @Valid @RequestBody StoreRequest request) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.ok(storeService.register(userId, request)));
    }

    @GetMapping("/api/v1/stores")
    public ResponseEntity<ApiResponse<PageResponse<StoreResponse>>> getStores(
            @Valid @ModelAttribute StoreSearchRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(storeService.getStores(request)));
    }

    @GetMapping("/api/v1/stores/{storeId}")
    public ResponseEntity<ApiResponse<StoreResponse>> getStore(@PathVariable Long storeId) {
        return ResponseEntity.ok(ApiResponse.ok(storeService.getStore(storeId)));
    }

    @GetMapping("/api/v1/users/me/stores")
    public ResponseEntity<ApiResponse<List<StoreResponse>>> getMyStores(@AuthenticationPrincipal Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(storeService.getMyStores(userId)));
    }

    @PatchMapping("/api/v1/stores/{storeId}")
    public ResponseEntity<ApiResponse<StoreResponse>> update(@AuthenticationPrincipal Long userId,
                                                             @PathVariable Long storeId,
                                                             @Valid @RequestBody StoreRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(storeService.update(userId, storeId, request)));
    }

    @DeleteMapping("/api/v1/stores/{storeId}")
    public ResponseEntity<ApiResponse<Void>> delete(@AuthenticationPrincipal Long userId,
                                                    @PathVariable Long storeId) {
        storeService.delete(userId, storeId);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}
