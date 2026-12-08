package com.aards.report;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "se_combine_absent_overrides",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_se_combine_absent_override",
                columnNames = {"report_context_id", "prn"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SeCombineAbsentOverride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "report_context_id", nullable = false)
    private Long reportContextId;

    @Column(name = "prn", nullable = false, length = 50)
    private String prn;
}
