package com.aards.report;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SeCombineReportContextRepository extends JpaRepository<SeCombineReportContext, Long> {

    Optional<SeCombineReportContext> findByAcademicSessionIdAndDepartmentIdAndYearAndSemester(
            Long academicSessionId, Long departmentId, Integer year, Integer semester);
}
