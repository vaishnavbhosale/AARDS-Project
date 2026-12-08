package com.aards.analytics;

import com.aards.analytics.dto.AnalyticsFilterRequest;
import com.aards.analytics.dto.SECombineReconciliationRow;
import com.aards.report.SeCombineAbsentOverride;
import com.aards.report.SeCombineAbsentOverrideResponse;
import com.aards.department.DepartmentRepository;
import com.aards.report.dto.SECombineReportResponse;
import com.aards.result.Result;
import com.aards.result.ResultRepository;
import com.aards.result.ResultStatus;
import com.aards.semesterresult.SemesterResult;
import com.aards.semesterresult.SemesterResultRepository;
import com.aards.session.AcademicSessionRepository;
import com.aards.student.Student;
import com.aards.student.StudentRepository;
import com.aards.subject.Subject;
import com.aards.subject.SubjectFacultyRepository;
import com.aards.subject.SubjectRepository;
import com.aards.yearresult.YearResult;
import com.aards.yearresult.YearResultRepository;
import com.aards.yearresult.YearResultStatus;
import com.aards.report.SeCombineAbsentOverride;
import com.aards.report.SeCombineAbsentOverrideRepository;
import com.aards.report.SeCombineAbsentOverrideResponse;
import com.aards.report.SeCombineReportContext;
import com.aards.report.SeCombineReportContextRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// SE Combine numbers: distribution + backlog + overall + subject tables + toppers.
// One row per student averaged across both semesters of the year.
@Service
public class SECombineReportService {

    private static final Logger log = LoggerFactory.getLogger(SECombineReportService.class);

    private final SemesterResultRepository semesterResultRepository;
    private final ResultRepository resultRepository;
    private final StudentRepository studentRepository;
    private final SubjectRepository subjectRepository;
    private final SubjectFacultyRepository subjectFacultyRepository;
    private final DepartmentRepository departmentRepository;
    private final AcademicSessionRepository sessionRepository;
    private final YearResultRepository yearResultRepository;
    private final SeCombineAbsentOverrideRepository absentOverrideRepository;
    private final SeCombineReportContextRepository reportContextRepository;

    public SECombineReportService(SemesterResultRepository semesterResultRepository,
                                   ResultRepository resultRepository,
                                   StudentRepository studentRepository,
                                   SubjectRepository subjectRepository,
                                   SubjectFacultyRepository subjectFacultyRepository,
                                   DepartmentRepository departmentRepository,
                                   AcademicSessionRepository sessionRepository,
                                   YearResultRepository yearResultRepository,
                                   SeCombineAbsentOverrideRepository absentOverrideRepository,
                                   SeCombineReportContextRepository reportContextRepository) {
        this.semesterResultRepository = semesterResultRepository;
        this.resultRepository = resultRepository;
        this.studentRepository = studentRepository;
        this.subjectRepository = subjectRepository;
        this.subjectFacultyRepository = subjectFacultyRepository;
        this.departmentRepository = departmentRepository;
        this.sessionRepository = sessionRepository;
        this.yearResultRepository = yearResultRepository;
        this.absentOverrideRepository = absentOverrideRepository;
        this.reportContextRepository = reportContextRepository;
    }

    @Transactional
    public SECombineReportResponse generateSECombineReport(AnalyticsFilterRequest filter) {
        log.info("SE Combine Report generated: session={}, dept={}, year={}",
                filter.getAcademicSessionId(), filter.getDepartmentId(), filter.getYear());

        CombineInputs inputs = loadCombineInputs(filter);
        List<StudentSummary> summaries = applyAbsentOverrides(filter, inputs.summaries());
        List<Result> allResults = inputs.allResults();
        int semA = inputs.semA();
        int semB = inputs.semB();

        long onRoll = summaries.size();
        long absent = summaries.stream()
                .filter(s -> s.finalStatus == YearResultStatus.ABSENT).count();
        // Appeared excludes wholly-absent students; with no absent students
        // this equals On Roll (matches the ledger's own Appeared total).
        long total = onRoll - absent;
        List<StudentSummary> withAvg = summaries.stream()
                .filter(s -> s.avgSgpa != null).toList();
        // Distribution covers all-clear students only (ATKT students live in
        // the backlog table). Bands must add up to All Clear.
        List<StudentSummary> clearWithAvg = withAvg.stream()
                .filter(s -> s.finalStatus == YearResultStatus.ALL_CLEAR).toList();

        // d. Distribution bands on avg SGPA. Null averages (no SGPA anywhere)
        // go to the unclassified bucket instead of vanishing from totals.
        long distinction = countInBand(clearWithAvg, 7.75, Double.MAX_VALUE);
        long firstClass = countInBand(clearWithAvg, 6.75, 7.75);
        long higherSecond = countInBand(clearWithAvg, 6.25, 6.75);
        long secondClass = countInBand(clearWithAvg, 5.5, 6.25);
        long passClass = clearWithAvg.stream().filter(s -> s.avgSgpa < 5.5).count();
        long unclassified = summaries.stream().filter(s -> s.avgSgpa == null).count();

        // e. Backlog buckets.
        long failedInOne = countBacklogs(summaries, 1);
        long failedInTwo = countBacklogs(summaries, 2);
        long failedInThree = countBacklogs(summaries, 3);
        long failedInFour = countBacklogs(summaries, 4);
        long failedInFiveOrMore = summaries.stream().filter(s -> s.backlogCount >= 5).count();

        // f. Overall summary from the final per-student classification.
        // Official ledger result wins; the credit rule below runs only as an
        // explicit fallback for students without a recognized official result.
        // Absent counts wholly-absent students, never ABSENT subject rows.
        long allClear = summaries.stream()
                .filter(s -> s.finalStatus == YearResultStatus.ALL_CLEAR).count();
        long quality = summaries.stream()
                .filter(s -> s.finalStatus == YearResultStatus.ALL_CLEAR
                        && s.avgSgpa != null && s.avgSgpa >= 6.75).count();
        long withAtkt = summaries.stream()
                .filter(s -> s.finalStatus == YearResultStatus.ATKT).count();
        long fail = summaries.stream()
                .filter(s -> s.finalStatus == YearResultStatus.FAIL).count();

        // g. Subject tables, Semester II first to match the Excel sheet.
        List<SECombineReportResponse.SemesterBlock> semesters = List.of(
                buildSemesterBlock(filter, allResults, semB, 2, "Semester II"),
                buildSemesterBlock(filter, allResults, semA, 1, "Semester I"));

        // h. Top 5 by avg SGPA, ties broken by total marks.
        List<SECombineReportResponse.TopperRow> toppers = withAvg.stream()
                .sorted(Comparator.comparingDouble((StudentSummary s) -> s.avgSgpa).reversed()
                        .thenComparing(Comparator.comparingDouble((StudentSummary s) -> s.totalMarks).reversed()))
                .limit(5)
                .map(s -> SECombineReportResponse.TopperRow.builder()
                        .rank(0)
                        .name(s.student.getFullName())
                        .sgpa(round2(s.avgSgpa))
                        .build())
                .toList();
        for (int i = 0; i < toppers.size(); i++) {
            toppers.get(i).setRank(i + 1);
        }

        String deptName = departmentRepository.findById(filter.getDepartmentId())
                .map(d -> d.getCode() + " - " + d.getName())
                .orElse("Department " + filter.getDepartmentId());
        String sessionName = sessionRepository.findById(filter.getAcademicSessionId())
                .map(s -> s.getName()).orElse("Session " + filter.getAcademicSessionId());

        return SECombineReportResponse.builder()
                .header(SECombineReportResponse.Header.builder()
                        .collegeName("AARDS College of Engineering")
                        .departmentName(deptName)
                        .sessionName(sessionName)
                        .yearLabel(yearLabel(filter.getYear()))
                        .semesterLabel("Sem " + semA + " & Sem " + semB)
                        .generatedOn(LocalDate.now().toString())
                        .totalAppearedHeader(total)
                        .build())
                .distribution(SECombineReportResponse.Distribution.builder()
                        .distinction(countPct(distinction, total))
                        .firstClass(countPct(firstClass, total))
                        .higherSecond(countPct(higherSecond, total))
                        .secondClass(countPct(secondClass, total))
                        .passClass(countPct(passClass, total))
                        .unclassified(countPct(unclassified, total))
                        .build())
                .backlog(SECombineReportResponse.Backlog.builder()
                        .failedInOne(failedInOne)
                        .failedInTwo(failedInTwo)
                        .failedInThree(failedInThree)
                        .failedInFour(failedInFour)
                        .failedInFiveOrMore(failedInFiveOrMore)
                        .build())
                .overall(SECombineReportResponse.Overall.builder()
                        .totalAppeared(total)
                        .allClear(allClear)
                        .allClearPct(pct(allClear, total))
                        .quality(quality)
                        .qualityPct(pct(quality, total))
                        .withAtkt(withAtkt)
                        .withAtktPct(pct(withAtkt, total))
                        .fail(fail)
                        .failPct(pct(fail, total))
                        .absent(absent)
                        .build())
                .semesters(semesters)
                .toppers(toppers)
                .build();
    }

    // Test/debug support only (never called by controllers or the PDF path):
    // one trace row per student with the raw official result, the normalized
    // value, appeared status, final classification and fallback flag.
    // Returns data; printing happens in tests, never in production code.
    @Transactional(readOnly = true)
    public List<SECombineReconciliationRow> reconcileSECombine(AnalyticsFilterRequest filter) {
        // Raw classification view (no manual absent override) for debugging.
        return loadCombineInputs(filter).summaries().stream()
                .map(s -> SECombineReconciliationRow.builder()
                        .prn(s.student.getPrn())
                        .rawOfficialResult(s.officialRaw)
                        .normalizedOfficialResult(s.officialStatus)
                        .appeared(s.finalStatus != YearResultStatus.ABSENT)
                        .finalClassification(s.finalStatus)
                        .fallbackUsed(s.fallbackUsed)
                        .build())
                .sorted(Comparator.comparing(SECombineReconciliationRow::getPrn,
                        Comparator.nullsLast(String::compareTo)))
                .toList();
    }

    @Transactional
    public SeCombineAbsentOverrideResponse saveAbsentOverrides(Long reportId, List<String> prns) {
        SeCombineReportContext context = reportContextRepository.findById(reportId)
                .orElseThrow(() -> new RuntimeException("SE combine report context not found: " + reportId));
        List<String> cleaned = prns == null ? List.of() : prns.stream()
                .filter(p -> p != null && !p.trim().isEmpty())
                .map(String::trim)
                .distinct()
                .toList();
        absentOverrideRepository.deleteByReportContextId(reportId);
        for (String prn : cleaned) {
            absentOverrideRepository.save(SeCombineAbsentOverride.builder()
                    .reportContextId(reportId)
                    .prn(prn)
                    .build());
        }
        log.info("SE combine absent overrides saved: reportId={}, count={}", reportId, cleaned.size());
        return SeCombineAbsentOverrideResponse.builder()
                .sessionId(context.getAcademicSessionId())
                .departmentId(context.getDepartmentId())
                .year(context.getYear())
                .semester(context.getSemester())
                .prns(cleaned)
                .count(cleaned.size())
                .build();
    }

    @Transactional(readOnly = true)
    public SeCombineReportContext getReportContext(Long reportId) {
        return reportContextRepository.findById(reportId)
                .orElseThrow(() -> new RuntimeException("SE combine report context not found: " + reportId));
    }

    @Transactional
    public SeCombineReportContext getOrCreateReportContext(AnalyticsFilterRequest filter) {
        return reportContextRepository
                .findByAcademicSessionIdAndDepartmentIdAndYearAndSemester(
                        filter.getAcademicSessionId(), filter.getDepartmentId(),
                        filter.getYear(), filter.getSemester())
                .orElseGet(() -> reportContextRepository.save(SeCombineReportContext.builder()
                        .academicSessionId(filter.getAcademicSessionId())
                        .departmentId(filter.getDepartmentId())
                        .year(filter.getYear())
                        .semester(filter.getSemester())
                        .build()));
    }

    @Transactional
    public SeCombineAbsentOverrideResponse getAbsentOverrides(AnalyticsFilterRequest filter) {
        SeCombineReportContext context = getOrCreateReportContext(filter);
        List<String> prns = absentOverrideRepository.findByReportContextId(context.getId()).stream()
                .map(SeCombineAbsentOverride::getPrn)
                .filter(p -> p != null && !p.isBlank())
                .sorted()
                .toList();
        return SeCombineAbsentOverrideResponse.builder()
                .sessionId(context.getAcademicSessionId())
                .departmentId(context.getDepartmentId())
                .year(context.getYear())
                .semester(context.getSemester())
                .prns(prns)
                .count(prns.size())
                .build();
    }

    // Manual absent override: faculty-marked PRNs are moved from ATKT to ABSENT.
    // Only students currently classified as ATKT are changed (never ALL_CLEAR/FAIL).
    private List<StudentSummary> applyAbsentOverrides(AnalyticsFilterRequest filter,
                                                      List<StudentSummary> summaries) {
        if (absentOverrideRepository == null || reportContextRepository == null
                || filter.getAcademicSessionId() == null) {
            return summaries;
        }
        SeCombineReportContext context = reportContextRepository
                .findByAcademicSessionIdAndDepartmentIdAndYearAndSemester(
                        filter.getAcademicSessionId(), filter.getDepartmentId(),
                        filter.getYear(), filter.getSemester())
                .orElse(null);
        if (context == null) {
            return summaries;
        }
        Set<String> overridePrns = absentOverrideRepository.findByReportContextId(context.getId())
                .stream()
                .map(o -> o.getPrn() == null ? "" : o.getPrn().trim())
                .filter(p -> !p.isEmpty())
                .collect(Collectors.toSet());
        if (overridePrns.isEmpty()) {
            return summaries;
        }
        List<StudentSummary> adjusted = new ArrayList<>(summaries.size());
        for (StudentSummary s : summaries) {
            if (s.finalStatus == YearResultStatus.ATKT && s.student != null
                    && overridePrns.contains(s.student.getPrn())) {
                adjusted.add(new StudentSummary(s.student, s.avgSgpa, s.backlogCount,
                        s.passedSubjectCount, s.creditsEarned, s.totalMarks,
                        YearResultStatus.ABSENT, s.fallbackUsed, s.officialStatus, s.officialRaw));
            } else {
                adjusted.add(s);
            }
        }
        log.debug("Applied SE combine absent overrides: reportId={}, marked={}, totalAbsent={}",
                context.getId(), overridePrns.size(),
                adjusted.stream().filter(s -> s.finalStatus == YearResultStatus.ABSENT).count());
        return adjusted;
    }

    // Steps a-c of the report: semester SGPA maps, year results, credit
    // frame and one classified summary per student. Shared by the report
    // and the test-only reconciliation so both use identical numbers.
    private CombineInputs loadCombineInputs(AnalyticsFilterRequest filter) {
        int semA = filter.getYear() * 2 - 1;
        int semB = filter.getYear() * 2;

        // a. Semester rows for both semesters, grouped per student.
        Map<Long, Double> sgpaA = new HashMap<>();
        Map<Long, Double> sgpaB = new HashMap<>();
        for (SemesterResult r : semesterResultRepository
                .findByAcademicSessionIdAndYearAndSemester(
                        filter.getAcademicSessionId(), filter.getYear(), semA)) {
            sgpaA.put(r.getStudentId(), r.getSgpa());
        }
        for (SemesterResult r : semesterResultRepository
                .findByAcademicSessionIdAndYearAndSemester(
                        filter.getAcademicSessionId(), filter.getYear(), semB)) {
            sgpaB.put(r.getStudentId(), r.getSgpa());
        }

        // b. All results of this department for the year, grouped per student.
        List<Result> allResults = resultRepository
                .findByAcademicSessionIdAndYearAndStudent_DepartmentId(
                        filter.getAcademicSessionId(), filter.getYear(), filter.getDepartmentId());
        Map<Long, List<Result>> resultsByStudent = allResults.stream()
                .collect(Collectors.groupingBy(r -> r.getStudent().getId()));

        // b2. Year credit frame: distinct subjects per semester and their credits.
        // SPPU fail rule = earned credits below half of this total (SE: 44 -> 22).
        Map<Long, Subject> subjectById = subjectRepository.findAllById(allResults.stream()
                        .map(r -> r.getSubject().getId()).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Subject::getId, s -> s));
        Map<Integer, Set<Long>> subjectIdsBySemester = new HashMap<>();
        for (Result r : allResults) {
            if (r.getSemester() != null) {
                subjectIdsBySemester
                        .computeIfAbsent(r.getSemester(), k -> new HashSet<>())
                        .add(r.getSubject().getId());
            }
        }
        int maxCredits = subjectIdsBySemester.values().stream()
                .flatMap(Set::stream)
                .mapToInt(id -> creditsOf(subjectById.get(id)))
                .sum();
        double failThreshold = maxCredits * 0.5;

        // c. One summary per student.
        Set<Long> studentIds = new HashSet<>();
        studentIds.addAll(sgpaA.keySet());
        studentIds.addAll(sgpaB.keySet());
        studentIds.addAll(resultsByStudent.keySet());
        Map<Long, Student> students = studentRepository.findAllById(studentIds).stream()
                .collect(Collectors.toMap(Student::getId, s -> s));

        // c2. Official year results for this session+year, keyed per student.
        // Missing rows and UNKNOWN statuses both mean "no recognized official
        // result": those students use the explicit credit fallback below.
        Map<Long, YearResult> officialByStudent = yearResultRepository
                .findByAcademicSessionIdAndYear(filter.getAcademicSessionId(), filter.getYear())
                .stream().collect(Collectors.toMap(YearResult::getStudentId, y -> y, (a, b) -> a));

        List<StudentSummary> summaries = new ArrayList<>();
        for (Long studentId : studentIds) {
            Student student = students.get(studentId);
            if (student == null) {
                continue;
            }
            List<Double> sgpas = new ArrayList<>();
            if (sgpaA.get(studentId) != null) {
                sgpas.add(sgpaA.get(studentId));
            }
            if (sgpaB.get(studentId) != null) {
                sgpas.add(sgpaB.get(studentId));
            }
            // Both semesters null (ATKT ledger shows "----"): fall back to the
            // latest prior-year SGPA so the student stays in distribution.
            // Null survives only when no prior SGPA exists (unclassified).
            Double avgSgpa;
            if (sgpas.isEmpty()) {
                avgSgpa = fallbackSgpa(studentId, filter.getAcademicSessionId(), filter.getYear());
            } else {
                avgSgpa = sgpas.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            }
            List<Result> rows = resultsByStudent.getOrDefault(studentId, List.of());
            long backlogCount = rows.stream().filter(r -> r.getStatus() == ResultStatus.FAIL).count();
            long passedSubjectCount = rows.stream().filter(r -> r.getStatus() == ResultStatus.PASS).count();
            // Credits earned = credits of passed subjects only.
            long creditsEarned = rows.stream()
                    .filter(r -> r.getStatus() == ResultStatus.PASS)
                    .mapToLong(r -> creditsOf(subjectById.get(r.getSubject().getId())))
                    .sum();
            double totalMarks = rows.stream()
                    .mapToDouble(r -> r.getMarksObtained() == null ? 0 : r.getMarksObtained()).sum();
            summaries.add(classifyStudent(student, rows, avgSgpa, backlogCount,
                    passedSubjectCount, creditsEarned, totalMarks,
                    officialByStudent.get(studentId), failThreshold));
        }
        return new CombineInputs(summaries, allResults, semA, semB);
    }

    // Final student classification. The ledger's official year result is
    // authoritative when present and recognized. Otherwise the pre-existing
    // credit/backlog rule runs as an explicit fallback; a student with no
    // appeared subject at all (every row AAA/AB) is ABSENT. One AAA row
    // never makes a student absent on its own.
    private StudentSummary classifyStudent(Student student, List<Result> rows, Double avgSgpa,
                                            long backlogCount, long passedSubjectCount, long creditsEarned,
                                            double totalMarks, YearResult official, double failThreshold) {
        YearResultStatus officialStatus = official == null ? null : official.getStatus();
        String officialRaw = official == null ? null : official.getOfficialResultRaw();
        if (officialStatus != null && officialStatus != YearResultStatus.UNKNOWN) {
            return new StudentSummary(student, avgSgpa, backlogCount, passedSubjectCount,
                    creditsEarned, totalMarks, officialStatus, false, officialStatus, officialRaw);
        }
        if (officialStatus == YearResultStatus.UNKNOWN && officialRaw != null) {
            log.warn("Unrecognized official year result '{}' for student {}, using fallback",
                    officialRaw, student.getPrn());
        }
        boolean anyAppeared = rows.stream().anyMatch(r -> r.getStatus() != ResultStatus.ABSENT);
        YearResultStatus fallback;
        if (!rows.isEmpty() && !anyAppeared) {
            fallback = YearResultStatus.ABSENT;
        } else if (creditsEarned < failThreshold) {
            fallback = YearResultStatus.FAIL;
        } else if (backlogCount >= 1) {
            fallback = YearResultStatus.ATKT;
        } else {
            fallback = YearResultStatus.ALL_CLEAR;
        }
        return new StudentSummary(student, avgSgpa, backlogCount, passedSubjectCount,
                creditsEarned, totalMarks, fallback, true, officialStatus, officialRaw);
    }

    // One subject table: rows grouped by subject, ordered by code.
    private SECombineReportResponse.SemesterBlock buildSemesterBlock(
            AnalyticsFilterRequest filter, List<Result> allResults, int semester,
            int displayNumber, String displayName) {
        Map<Long, List<Result>> bySubject = allResults.stream()
                .filter(r -> r.getSemester() != null && r.getSemester() == semester)
                .collect(Collectors.groupingBy(r -> r.getSubject().getId()));
        Map<Long, Subject> subjects = subjectRepository.findAllById(bySubject.keySet()).stream()
                .collect(Collectors.toMap(Subject::getId, s -> s));
        List<Subject> ordered = subjects.values().stream()
                .sorted(Comparator.comparing(Subject::getCode,
                        Comparator.nullsLast(String::compareTo)))
                .toList();

        List<SECombineReportResponse.SubjectRow> rows = new ArrayList<>();
        int sn = 0;
        for (Subject subject : ordered) {
            List<Result> subjectRows = bySubject.getOrDefault(subject.getId(), List.of());
            Set<Long> onRoll = new HashSet<>();
            Set<Long> appeared = new HashSet<>();
            Set<Long> passed = new HashSet<>();
            // Best percentage per passing student: bands count students, never rows.
            Map<Long, Double> bestPctByStudent = new HashMap<>();
            long dist = 0, first = 0, hsc = 0, sc = 0, pass = 0;
            Double highest = null;
            double max = subject.getMaxMarks() == null || subject.getMaxMarks() == 0
                    ? 100 : subject.getMaxMarks();
            for (Result r : subjectRows) {
                onRoll.add(r.getStudent().getId());
                if (r.getStatus() == ResultStatus.ABSENT) {
                    continue;
                }
                appeared.add(r.getStudent().getId());
                double marks = r.getMarksObtained() == null ? 0 : r.getMarksObtained();
                if (r.getStatus() == ResultStatus.PASS) {
                    passed.add(r.getStudent().getId());
                    // Bands run on percentage: some subjects are out of 50 or 25.
                    double pctMarks = marks / max * 100;
                    bestPctByStudent.merge(r.getStudent().getId(), pctMarks, Math::max);
                }
                if (highest == null || marks > highest) {
                    highest = marks;
                }
            }
            // Exactly one band per passing student. FAIL rows never enter the
            // bands (a failed component minimum with a high total used to leak
            // in and push the band sum above Passed). A passing grade below
            // 40% (grace/practical rows scaled to maxMarks) still belongs to
            // exactly one band: Pass Class, the lowest passing class.
            for (double pctMarks : bestPctByStudent.values()) {
                if (pctMarks >= 65) {
                    dist++;
                } else if (pctMarks >= 60) {
                    first++;
                } else if (pctMarks >= 55) {
                    hsc++;
                } else if (pctMarks >= 50) {
                    sc++;
                } else {
                    pass++;
                }
            }
            String facultyName = subjectFacultyRepository
                    .findBySubjectIdAndAcademicSessionId(subject.getId(), filter.getAcademicSessionId())
                    .map(sf -> sf.getFaculty().getFullName()).orElse("—");
            rows.add(SECombineReportResponse.SubjectRow.builder()
                    .sn(++sn)
                    .subjectCode(subject.getCode())
                    .subjectName(subject.getName())
                    .facultyName(facultyName)
                    .onRoll(onRoll.size())
                    .appeared(appeared.size())
                    .passed(passed.size())
                    .passingPercentage(pct(passed.size(), appeared.size()))
                    .distinction(dist)
                    .firstClass(first)
                    .higherSecond(hsc)
                    .secondClass(sc)
                    .passClass(pass)
                    .highestMarks(highest)
                    .build());
        }
        return SECombineReportResponse.SemesterBlock.builder()
                .semesterNumber(displayNumber)
                .semesterDisplayName(displayName)
                .subjects(rows)
                .build();
    }

    private long countInBand(List<StudentSummary> summaries, double from, double to) {
        return summaries.stream()
                .filter(s -> s.avgSgpa >= from && s.avgSgpa < to).count();
    }

    private long countBacklogs(List<StudentSummary> summaries, int backlogs) {
        return summaries.stream().filter(s -> s.backlogCount == backlogs).count();
    }

    // Latest non-null SGPA from an earlier year, for ATKT students whose both
    // current semesters show "----". Null when no prior SGPA exists.
    private Double fallbackSgpa(Long studentId, Long sessionId, int year) {
        return semesterResultRepository.findByStudentIdAndAcademicSessionId(studentId, sessionId)
                .stream()
                .filter(r -> r.getYear() != null && r.getYear() < year)
                .filter(r -> r.getSgpa() != null)
                .max(Comparator.comparingInt(
                        r -> r.getYear() * 100 + (r.getSemester() == null ? 0 : r.getSemester())))
                .map(SemesterResult::getSgpa)
                .orElse(null);
    }

    private SECombineReportResponse.CountPct countPct(long count, long total) {
        return SECombineReportResponse.CountPct.builder()
                .count(count).percentage(pct(count, total)).build();
    }

    private double pct(long part, long total) {
        if (total == 0) {
            return 0;
        }
        return round2(part * 100.0 / total);
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private String yearLabel(int year) {
        return switch (year) {
            case 1 -> "F.E.";
            case 2 -> "S.E.";
            case 3 -> "T.E.";
            case 4 -> "B.E.";
            default -> "Year " + year;
        };
    }

    // One student averaged across both semesters, with the final
    // official-first classification attached.
    private static class StudentSummary {
        final Student student;
        final Double avgSgpa;
        final long backlogCount;
        final long passedSubjectCount;
        final long creditsEarned;
        final double totalMarks;
        final YearResultStatus finalStatus;
        final boolean fallbackUsed;
        final YearResultStatus officialStatus;
        final String officialRaw;

        StudentSummary(Student student, Double avgSgpa, long backlogCount,
                       long passedSubjectCount, long creditsEarned, double totalMarks,
                       YearResultStatus finalStatus, boolean fallbackUsed,
                       YearResultStatus officialStatus, String officialRaw) {
            this.student = student;
            this.avgSgpa = avgSgpa;
            this.backlogCount = backlogCount;
            this.passedSubjectCount = passedSubjectCount;
            this.creditsEarned = creditsEarned;
            this.totalMarks = totalMarks;
            this.finalStatus = finalStatus;
            this.fallbackUsed = fallbackUsed;
            this.officialStatus = officialStatus;
            this.officialRaw = officialRaw;
        }
    }

    // Loaded inputs shared by the report and the reconciliation.
    private record CombineInputs(List<StudentSummary> summaries, List<Result> allResults,
                                 int semA, int semB) {
    }

    // Subject credits, 0 when unknown. Never null.
    private static int creditsOf(Subject subject) {
        return subject == null || subject.getCredits() == null ? 0 : subject.getCredits();
    }
}
