package org.example.controller;

import org.example.dto.ApiResponse;
import org.example.dto.userprofile.UserProfileResponse;
import org.example.dto.userprofile.UserProfileWriteRequest;
import org.example.service.UserProfileService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跨会话用户画像：读写在 MySQL 中的默认用户记录。
 */
@RestController
@RequestMapping("/api/user-profile")
public class UserProfileController {

    private static final Logger logger = LoggerFactory.getLogger(UserProfileController.class);

    private final UserProfileService userProfileService;

    @Autowired
    public UserProfileController(UserProfileService userProfileService) {
        this.userProfileService = userProfileService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<UserProfileResponse>> getProfile() {
        try {
            UserProfileResponse data = userProfileService.getDefaultProfile();
            return ResponseEntity.ok(ApiResponse.success(data));
        } catch (Exception e) {
            logger.error("读取用户画像失败", e);
            return ResponseEntity.ok(ApiResponse.error(e.getMessage()));
        }
    }

    @PutMapping
    public ResponseEntity<ApiResponse<UserProfileResponse>> putProfile(@RequestBody UserProfileWriteRequest body) {
        try {
            UserProfileResponse data = userProfileService.replaceFromRequest(body);
            return ResponseEntity.ok(ApiResponse.success(data));
        } catch (Exception e) {
            logger.error("更新用户画像失败", e);
            return ResponseEntity.ok(ApiResponse.error(e.getMessage()));
        }
    }
}
