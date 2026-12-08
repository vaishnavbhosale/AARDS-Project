package com.aards.report;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeCombineAbsentOverrideResponse {
    private Long sessionId;
    private Long departmentId;
    private Integer year;
    private Integer semester;
    private List<String> prns;
    private int count;
}
