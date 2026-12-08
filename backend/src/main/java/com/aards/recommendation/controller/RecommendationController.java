package com.aards.recommendation.controller;

import com.aards.common.dto.ApiResponse;
import com.aards.recommendation.service.RecommendationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/recommendations")
public class RecommendationController {

    private final RecommendationService recommendationService;

    public RecommendationController(RecommendationService recommendationService) {
        this.recommendationService = recommendationService;
    }

    // TODO(follow-up): HOD dept scoping requires real RecommendationService filter — separate ticket.
    @GetMapping
    @PreAuthorize("hasAnyRole('FACULTY','HOD','PRINCIPAL','ADMIN')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> list(
            @RequestParam(defaultValue = "1") Long uploadId) {
        return ResponseEntity.ok(ApiResponse.success("Recommendations fetched",
                recommendationService.getRecommendations(uploadId)));
    }
}
