package com.aards.report;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SeCombineAbsentOverrideRepository extends JpaRepository<SeCombineAbsentOverride, Long> {

    List<SeCombineAbsentOverride> findByReportContextId(Long reportContextId);

    void deleteByReportContextId(Long reportContextId);
}
