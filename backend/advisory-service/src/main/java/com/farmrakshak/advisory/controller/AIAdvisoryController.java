package com.farmrakshak.advisory.controller;

import com.farmrakshak.advisory.dto.AdvisoryResponse;
import com.farmrakshak.advisory.dto.CropPlanRequest;
import com.farmrakshak.advisory.dto.CropPlanResponse;
import com.farmrakshak.advisory.service.AIAdvisoryService;
import com.farmrakshak.advisory.service.CropPlanGenerator;
import com.farmrakshak.shared.dto.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/advisories/ai")
@RequiredArgsConstructor
public class AIAdvisoryController {

    private final AIAdvisoryService aiAdvisoryService;
    private final CropPlanGenerator cropPlanGenerator;

    /**
     * Get AI + rule-based advisory for the authenticated farmer's crops.
     * Returns cached results if available (6-hour TTL).
     */
    @GetMapping("/me")
    public ResponseEntity<ApiResponse<AdvisoryResponse>> getAdvisory(
            @RequestHeader("X-User-Id") String userId,
            @RequestParam(defaultValue = "19.076") double lat,
            @RequestParam(defaultValue = "72.8777") double lon) {

        AdvisoryResponse response = aiAdvisoryService.getAdvisory(UUID.fromString(userId), lat, lon, false);
        return ResponseEntity.ok(ApiResponse.success(response, "Advisory generated successfully"));
    }

    /**
     * Force refresh — bypass cache and regenerate all suggestions.
     */
    @GetMapping("/me/refresh")
    public ResponseEntity<ApiResponse<AdvisoryResponse>> refreshAdvisory(
            @RequestHeader("X-User-Id") String userId,
            @RequestParam(defaultValue = "19.076") double lat,
            @RequestParam(defaultValue = "72.8777") double lon) {

        AdvisoryResponse response = aiAdvisoryService.getAdvisory(UUID.fromString(userId), lat, lon, true);
        return ResponseEntity.ok(ApiResponse.success(response, "Advisory refreshed successfully"));
    }

    /**
     * Generate a full AI crop lifecycle plan with tasks and dates.
     * Called by crop-service when a new crop is added.
     */
    @PostMapping("/crop-plan")
    public ResponseEntity<ApiResponse<CropPlanResponse>> generateCropPlan(
            @RequestBody CropPlanRequest request) {
        CropPlanResponse plan = cropPlanGenerator.generatePlan(request);
        return ResponseEntity.ok(ApiResponse.success(plan, "Crop lifecycle plan generated"));
    }
}
