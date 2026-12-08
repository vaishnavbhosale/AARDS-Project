package com.aards.report;

import com.aards.analytics.AnalyticsService;
import com.aards.analytics.SECombineReportService;
import com.aards.analytics.dto.AnalyticsFilterRequest;
import com.aards.analytics.dto.CardsDto;
import com.aards.analytics.dto.DashboardResponse;
import com.aards.analytics.dto.GradeDistributionDto;
import com.aards.analytics.dto.SubjectPerformanceDto;
import com.aards.department.Department;
import com.aards.department.DepartmentRepository;
import com.aards.report.dto.SECombineReportResponse;
import com.aards.result.Result;
import com.aards.result.ResultRepository;
import com.aards.result.ResultStatus;
import com.aards.session.AcademicSessionRepository;
import com.aards.subject.Subject;
import com.aards.subject.SubjectRepository;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// PDF reports built on top of AnalyticsService. No analytics maths here,
// only layout: title, tables, footer.
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    private static final Color GRAY_BORDER = new Color(160, 160, 160);
    private static final Color HEADER_BG = new Color(230, 230, 230);

    private final AnalyticsService analyticsService;
    private final SECombineReportService seCombineReportService;
    private final DepartmentRepository departmentRepository;
    private final AcademicSessionRepository sessionRepository;
    private final SubjectRepository subjectRepository;
    private final ResultRepository resultRepository;

    public ReportService(AnalyticsService analyticsService,
                         SECombineReportService seCombineReportService,
                         DepartmentRepository departmentRepository,
                         AcademicSessionRepository sessionRepository,
                         SubjectRepository subjectRepository,
                         ResultRepository resultRepository) {
        this.analyticsService = analyticsService;
        this.seCombineReportService = seCombineReportService;
        this.departmentRepository = departmentRepository;
        this.sessionRepository = sessionRepository;
        this.subjectRepository = subjectRepository;
        this.resultRepository = resultRepository;
    }

    // Full department report: cards + topper + subject table.
    public byte[] generateDepartmentReport(AnalyticsFilterRequest filter) {
        log.info("Generating department report for {}", filter);
        DashboardResponse dashboard = analyticsService.getDashboard(filter, null);
        String deptName = departmentName(filter.getDepartmentId());
        String sessionName = sessionName(filter.getAcademicSessionId());

        Document document = createDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter.getInstance(document, out);
            document.open();
            addTitle(document, "Department Report");
            addParagraph(document, deptName + " | Session " + sessionName
                    + " | Year " + filter.getYear() + " | Semester " + filter.getSemester());
            addParagraph(document, "Generated on: " + LocalDate.now());

            if (dashboard.getCards() == null || dashboard.getCards().getTotalStudents() == 0) {
                addParagraph(document, "No data available for the selected filters.");
            } else {
                addSectionHeader(document, "Summary");
                addSummaryTable(document, cardsMap(dashboard.getCards()));
                addSectionHeader(document, "Topper");
                addParagraph(document, "Topper: " + topperText(dashboard));
                addSectionHeader(document, "Subject Performance");
                addSubjectTable(document, dashboard.getSubjectPerformance());
            }

            addFooter(document);
            document.close();
        } catch (DocumentException e) {
            throw new RuntimeException("Report generation failed", e);
        }
        return out.toByteArray();
    }

    // One-subject report: subject info + pass summary + grade table.
    public byte[] generateSubjectReport(Long subjectId, AnalyticsFilterRequest filter) {
        log.info("Generating subject report for subject {} and {}", subjectId, filter);
        Subject subject = subjectRepository.findById(subjectId)
                .orElseThrow(() -> new RuntimeException("Subject not found: " + subjectId));

        // Same counts the dashboard table uses: by subject + session.
        long passed = resultRepository.countBySubjectIdAndAcademicSessionIdAndStatus(
                subjectId, filter.getAcademicSessionId(), ResultStatus.PASS);
        long failed = resultRepository.countBySubjectIdAndAcademicSessionIdAndStatus(
                subjectId, filter.getAcademicSessionId(), ResultStatus.FAIL);
        long total = passed + failed;
        double passPct = total == 0 ? 0 : Math.round(passed * 10000.0 / total) / 100.0;

        List<GradeDistributionDto> grades = new ArrayList<>();
        if (total > 0) {
            Map<String, Long> counts = new TreeMap<>();
            for (Result r : resultRepository.findBySubjectIdAndAcademicSessionId(
                    subjectId, filter.getAcademicSessionId())) {
                String grade = r.getGrade() == null || r.getGrade().isBlank() ? "NA" : r.getGrade();
                counts.put(grade, counts.getOrDefault(grade, 0L) + 1);
            }
            for (Map.Entry<String, Long> e : counts.entrySet()) {
                grades.add(GradeDistributionDto.builder().grade(e.getKey()).count(e.getValue()).build());
            }
        }

        Document document = createDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter.getInstance(document, out);
            document.open();
            addTitle(document, "Subject Report");
            addParagraph(document, subject.getName() + " (" + subject.getCode() + ")");
            addParagraph(document, "Generated on: " + LocalDate.now());

            if (total == 0) {
                addParagraph(document, "No data available for the selected filters.");
            } else {
                addSectionHeader(document, "Summary");
                Map<String, String> summary = new LinkedHashMap<>();
                summary.put("Total Students", String.valueOf(total));
                summary.put("Passed", String.valueOf(passed));
                summary.put("Failed", String.valueOf(failed));
                summary.put("Pass %", passPct + "%");
                addSummaryTable(document, summary);
                addSectionHeader(document, "Grade Distribution");
                addGradeTable(document, grades);
            }

            addFooter(document);
            document.close();
        } catch (DocumentException e) {
            throw new RuntimeException("Report generation failed", e);
        }
        return out.toByteArray();
    }

    // Institute report: one summary row per department.
    public byte[] generateInstituteReport(Long sessionId, Integer year, Integer semester) {
        log.info("Generating institute report for session {}, year {}, semester {}",
                sessionId, year, semester);
        String sessionName = sessionName(sessionId);
        List<Department> departments = departmentRepository.findAll().stream()
                .sorted(Comparator.comparing(Department::getCode,
                        Comparator.nullsLast(String::compareTo)))
                .toList();

        List<String[]> rows = new ArrayList<>();
        long grandTotal = 0;
        for (Department dept : departments) {
            AnalyticsFilterRequest filter = AnalyticsFilterRequest.builder()
                    .academicSessionId(sessionId)
                    .departmentId(dept.getId())
                    .year(year)
                    .semester(semester)
                    .build();
            CardsDto cards = analyticsService.getDashboard(filter, null).getCards();
            grandTotal += cards == null ? 0 : cards.getTotalStudents();
            rows.add(new String[]{
                    dept.getCode() + " - " + dept.getName(),
                    String.valueOf(cards == null ? 0 : cards.getTotalStudents()),
                    (cards == null ? 0 : cards.getOverallPassPercentage()) + "%",
                    String.valueOf(cards == null ? 0 : cards.getAverageSgpa()),
            });
        }

        Document document = createDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter.getInstance(document, out);
            document.open();
            addTitle(document, "Institute Report");
            addParagraph(document, "Session " + sessionName
                    + " | Year " + year + " | Semester " + semester);
            addParagraph(document, "Generated on: " + LocalDate.now());

            if (grandTotal == 0) {
                addParagraph(document, "No data available for the selected filters.");
            } else {
                addSectionHeader(document, "Department Summary");
                addDepartmentTable(document, rows);
            }

            addFooter(document);
            document.close();
        } catch (DocumentException e) {
            throw new RuntimeException("Report generation failed", e);
        }
        return out.toByteArray();
    }

    // Plain A4 page with 1cm-ish margins.
    private Document createDocument() {
        return new Document(PageSize.A4, 36, 36, 36, 36);
    }

    // SE Combine PDF: landscape so the 13-column subject tables fit.
    public byte[] generateSECombinePdf(AnalyticsFilterRequest filter) {
        log.info("Generating SE Combine PDF for {}", filter);
        SECombineReportResponse report = seCombineReportService.generateSECombineReport(filter);

        Document document = new Document(PageSize.A4.rotate(), 36, 36, 36, 36);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter.getInstance(document, out);
            document.open();
            smallTitle(document, report.getHeader().getCollegeName());
            smallCenter(document, report.getHeader().getDepartmentName() + " — Result Analysis");
            smallCenter(document, "Session " + report.getHeader().getSessionName()
                    + " | " + report.getHeader().getYearLabel()
                    + " | Generated on " + report.getHeader().getGeneratedOn());

            if (report.getOverall().getTotalAppeared() == 0) {
                smallParagraph(document, "No data available for the selected filters.");
            } else {
                // Two-column row: distribution left, backlog right.
                PdfPTable top = new PdfPTable(2);
                top.setWidthPercentage(100);
                PdfPCell left = new PdfPCell();
                styleCell(left);
                left.addElement(new Paragraph("Result Distribution",
                        new Font(Font.HELVETICA, 12, Font.BOLD)));
                left.addElement(combineDivisionTable(report.getDistribution()));
                PdfPCell right = new PdfPCell();
                styleCell(right);
                right.addElement(new Paragraph("Backlog Distribution",
                        new Font(Font.HELVETICA, 12, Font.BOLD)));
                right.addElement(combineBacklogTable(report.getBacklog()));
                top.addCell(left);
                top.addCell(right);
                document.add(top);

                smallSection(document, "Overall Result");
                document.add(combineOverallTable(report.getOverall()));

                for (SECombineReportResponse.SemesterBlock block : report.getSemesters()) {
                    smallSection(document, block.getSemesterDisplayName());
                    document.add(combineSubjectTable(block.getSubjects()));
                }

                smallSection(document, "List of Topper Students");
                PdfPTable toppers = new PdfPTable(3);
                toppers.setWidthPercentage(100);
                for (String h : List.of("Rank", "Name", "SGPA")) {
                    toppers.addCell(smallHeader(h));
                }
                for (SECombineReportResponse.TopperRow t : report.getToppers()) {
                    toppers.addCell(smallBody(String.valueOf(t.getRank())));
                    toppers.addCell(smallBody(t.getName()));
                    toppers.addCell(smallBody(String.valueOf(t.getSgpa())));
                }
                document.add(toppers);

                // Signature blocks.
                PdfPTable sign = new PdfPTable(3);
                sign.setWidthPercentage(100);
                sign.setSpacingBefore(30);
                for (String h : List.of("Dept. Exam Coordinator", "HOD", "Principal")) {
                    PdfPCell cell = smallBody(h);
                    cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                    cell.setBorder(0);
                    sign.addCell(cell);
                }
                document.add(sign);
            }

            addFooter(document);
            document.close();
        } catch (DocumentException e) {
            throw new RuntimeException("Report generation failed", e);
        }
        return out.toByteArray();
    }

    // Divisionwise result table: Sem/Year | Result Status | Count.
    private PdfPTable combineDivisionTable(SECombineReportResponse.Distribution d) {
        PdfPTable table = new PdfPTable(3);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{20f, 55f, 25f});
        for (String h : List.of("Sem/Year", "Result Status", "Count")) {
            table.addCell(smallHeader(h));
        }
        addDivisionRow(table, "", "Distincts", d.getDistinction());
        addDivisionRow(table, "", "First Class", d.getFirstClass());
        addDivisionRow(table, "", "Higher Second Class", d.getHigherSecond());
        addDivisionRow(table, "", "Second Class", d.getSecondClass());
        addDivisionRow(table, "", "Pass Class", d.getPassClass());
        return table;
    }

    private void addDivisionRow(PdfPTable table, String semYear, String label,
                                SECombineReportResponse.CountPct row) {
        table.addCell(smallBody(semYear));
        table.addCell(smallBody(label));
        table.addCell(smallBody(String.valueOf(row == null ? 0 : row.getCount())));
    }

    private void addDistRow(PdfPTable table, String label, SECombineReportResponse.CountPct row) {
        table.addCell(smallBody(label));
        table.addCell(smallBody(String.valueOf(row.getCount())));
        table.addCell(smallBody(row.getPercentage() + "%"));
    }

    // Failed summary table: Result Status | Count.
    private PdfPTable combineBacklogTable(SECombineReportResponse.Backlog b) {
        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{70f, 30f});
        table.addCell(smallHeader("Result Status"));
        table.addCell(smallHeader("Count"));
        String[][] rows = {
                {"Failed in One Subject", String.valueOf(b.getFailedInOne())},
                {"Failed in Two Subject", String.valueOf(b.getFailedInTwo())},
                {"Failed in Three Subject", String.valueOf(b.getFailedInThree())},
                {"Failed in Four Subject", String.valueOf(b.getFailedInFour())},
                {"Failed in Five Subject", String.valueOf(b.getFailedInFiveOrMore())},
        };
        for (String[] row : rows) {
            table.addCell(smallBody(row[0]));
            table.addCell(smallBody(row[1]));
        }
        return table;
    }

    // Overall result: Overall Result | Count | %.
    private PdfPTable combineOverallTable(SECombineReportResponse.Overall o) {
        PdfPTable table = new PdfPTable(3);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{50f, 20f, 30f});
        for (String h : List.of("Overall Result", "Count", "%")) {
            table.addCell(smallHeader(h));
        }
        String[][] rows = {
                {"Total Appeared", String.valueOf(o.getTotalAppeared()), "100%"},
                {"All Clear", String.valueOf(o.getAllClear()), o.getAllClearPct() + "%"},
                {"D+ (>= 2.75 SGPA / 70%)", String.valueOf(o.getQuality()), o.getQualityPct() + "%"},
                {"ATKT", String.valueOf(o.getWithAtkt()), o.getWithAtktPct() + "%"},
                {"Fail", String.valueOf(o.getFail()), o.getFailPct() + "%"},
                {"Absent", String.valueOf(o.getAbsent()), "-"},
        };
        for (String[] row : rows) {
            table.addCell(smallBody(row[0]));
            table.addCell(smallBody(row[1]));
            table.addCell(smallBody(row[2]));
        }
        return table;
    }

    // 13-column subject table mirroring the Excel sheet.
    private PdfPTable combineSubjectTable(List<SECombineReportResponse.SubjectRow> subjects) {
        PdfPTable table = new PdfPTable(13);
        table.setWidthPercentage(100);
        for (String h : List.of("SN", "Subject Name", "Faculty", "On Roll", "Appeared",
                "Passed", "Pass %", "Dist", "I Class", "H.II", "II Class", "Pass", "Highest")) {
            table.addCell(smallHeader(h));
        }
        for (SECombineReportResponse.SubjectRow s : subjects) {
            table.addCell(smallBody(String.valueOf(s.getSn())));
            table.addCell(smallBody(s.getSubjectName()));
            table.addCell(smallBody(s.getFacultyName()));
            table.addCell(smallBody(String.valueOf(s.getOnRoll())));
            table.addCell(smallBody(String.valueOf(s.getAppeared())));
            table.addCell(smallBody(String.valueOf(s.getPassed())));
            table.addCell(smallBody(s.getPassingPercentage() + "%"));
            table.addCell(smallBody(String.valueOf(s.getDistinction())));
            table.addCell(smallBody(String.valueOf(s.getFirstClass())));
            table.addCell(smallBody(String.valueOf(s.getHigherSecond())));
            table.addCell(smallBody(String.valueOf(s.getSecondClass())));
            table.addCell(smallBody(String.valueOf(s.getPassClass())));
            table.addCell(smallBody(s.getHighestMarks() == null ? "—" : String.valueOf(s.getHighestMarks())));
        }
        return table;
    }

    // Centered 12pt bold title for the combine report.
    private void smallTitle(Document document, String text) throws DocumentException {
        Paragraph p = new Paragraph(text, new Font(Font.HELVETICA, 12, Font.BOLD));
        p.setAlignment(Element.ALIGN_CENTER);
        p.setSpacingAfter(4);
        document.add(p);
    }

    // Centered 10pt line.
    private void smallCenter(Document document, String text) throws DocumentException {
        Paragraph p = new Paragraph(text, new Font(Font.HELVETICA, 10));
        p.setAlignment(Element.ALIGN_CENTER);
        p.setSpacingAfter(2);
        document.add(p);
    }

    // Centered 10pt bold line.
    private void smallCenterBold(Document document, String text) throws DocumentException {
        Paragraph p = new Paragraph(text, new Font(Font.HELVETICA, 10, Font.BOLD));
        p.setAlignment(Element.ALIGN_CENTER);
        p.setSpacingAfter(2);
        document.add(p);
    }

    private void addSignatureFooter(Document document) throws DocumentException {
        PdfPTable sign = new PdfPTable(3);
        sign.setWidthPercentage(100);
        sign.setSpacingBefore(30);
        sign.setWidths(new float[]{33f, 34f, 33f});
        String[] names = {
                "Dr. TraUG, Dhole / Dept. Exam Coordinator",
                "Dr. D. D. Kulkarni / Head of the Department",
                "Dr. R.H. Patil / Principal"
        };
        for (String name : names) {
            PdfPCell cell = smallBody(name);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            cell.setBorder(Rectangle.NO_BORDER);
            sign.addCell(cell);
        }
        document.add(sign);
    }

    // Plain 10pt paragraph.
    private void smallParagraph(Document document, String text) throws DocumentException {
        Paragraph p = new Paragraph(text, new Font(Font.HELVETICA, 10));
        p.setSpacingAfter(4);
        document.add(p);
    }

    // Left-aligned 12pt bold section header.
    private void smallSection(Document document, String text) throws DocumentException {
        Paragraph p = new Paragraph(text, new Font(Font.HELVETICA, 12, Font.BOLD));
        p.setSpacingBefore(10);
        p.setSpacingAfter(4);
        document.add(p);
    }

    // Gray 10pt bold header cell.
    private PdfPCell smallHeader(String text) {
        PdfPCell cell = new PdfPCell(new Paragraph(text,
                new Font(Font.HELVETICA, 10, Font.BOLD)));
        styleCell(cell);
        cell.setBackgroundColor(HEADER_BG);
        return cell;
    }

    // Plain 10pt body cell.
    private PdfPCell smallBody(String text) {
        PdfPCell cell = new PdfPCell(new Paragraph(text == null ? "" : text,
                new Font(Font.HELVETICA, 10)));
        styleCell(cell);
        return cell;
    }

    // Big centered title, 16pt Helvetica bold.
    private void addTitle(Document document, String text) throws DocumentException {
        Font font = new Font(Font.HELVETICA, 16, Font.BOLD);
        Paragraph p = new Paragraph(text, font);
        p.setAlignment(Element.ALIGN_CENTER);
        p.setSpacingAfter(8);
        document.add(p);
    }

    // Left-aligned section header, 16pt Helvetica bold with space above.
    private void addSectionHeader(Document document, String text) throws DocumentException {
        Font font = new Font(Font.HELVETICA, 16, Font.BOLD);
        Paragraph p = new Paragraph(text, font);
        p.setSpacingBefore(12);
        p.setSpacingAfter(6);
        document.add(p);
    }

    // Normal 12pt body paragraph.
    private void addParagraph(Document document, String text) throws DocumentException {
        Paragraph p = new Paragraph(text, new Font(Font.HELVETICA, 12));
        p.setSpacingAfter(4);
        document.add(p);
    }

    // Two columns: metric name + value.
    private void addSummaryTable(Document document, Map<String, String> rows) throws DocumentException {
        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(100);
        table.addCell(headerCell("Metric"));
        table.addCell(headerCell("Value"));
        for (Map.Entry<String, String> e : rows.entrySet()) {
            table.addCell(bodyCell(e.getKey()));
            table.addCell(bodyCell(e.getValue()));
        }
        document.add(table);
    }

    // One row per subject: code, name, totals, pass %.
    private void addSubjectTable(Document document, List<SubjectPerformanceDto> subjects) throws DocumentException {
        PdfPTable table = new PdfPTable(6);
        table.setWidthPercentage(100);
        for (String h : List.of("Code", "Name", "Total", "Passed", "Failed", "Pass %")) {
            table.addCell(headerCell(h));
        }
        if (subjects != null) {
            for (SubjectPerformanceDto s : subjects) {
                table.addCell(bodyCell(s.getSubjectCode()));
                table.addCell(bodyCell(s.getSubjectName()));
                table.addCell(bodyCell(String.valueOf(s.getTotalStudents())));
                table.addCell(bodyCell(String.valueOf(s.getPassedStudents())));
                table.addCell(bodyCell(String.valueOf(s.getFailedStudents())));
                table.addCell(bodyCell(s.getPassPercentage() + "%"));
            }
        }
        document.add(table);
    }

    // One row per grade: grade + count.
    private void addGradeTable(Document document, List<GradeDistributionDto> grades) throws DocumentException {
        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(100);
        table.addCell(headerCell("Grade"));
        table.addCell(headerCell("Students"));
        if (grades != null) {
            for (GradeDistributionDto g : grades) {
                table.addCell(bodyCell(g.getGrade()));
                table.addCell(bodyCell(String.valueOf(g.getCount())));
            }
        }
        document.add(table);
    }

    // One row per department: name, total, pass %, avg SGPA.
    private void addDepartmentTable(Document document, List<String[]> rows) throws DocumentException {
        PdfPTable table = new PdfPTable(4);
        table.setWidthPercentage(100);
        for (String h : List.of("Department", "Total Students", "Pass %", "Avg SGPA")) {
            table.addCell(headerCell(h));
        }
        for (String[] row : rows) {
            for (String value : row) {
                table.addCell(bodyCell(value));
            }
        }
        document.add(table);
    }

    // Small centered footer at the end.
    private void addFooter(Document document) throws DocumentException {
        Paragraph p = new Paragraph("Generated by AARDS",
                new Font(Font.HELVETICA, 10, Font.NORMAL, new Color(120, 120, 120)));
        p.setAlignment(Element.ALIGN_CENTER);
        p.setSpacingBefore(16);
        document.add(p);
    }

    // Gray header cell, 12pt bold.
    private PdfPCell headerCell(String text) {
        PdfPCell cell = new PdfPCell(new Paragraph(text,
                new Font(Font.HELVETICA, 12, Font.BOLD)));
        styleCell(cell);
        cell.setBackgroundColor(HEADER_BG);
        return cell;
    }

    // Plain body cell, 12pt.
    private PdfPCell bodyCell(String text) {
        PdfPCell cell = new PdfPCell(new Paragraph(text == null ? "" : text,
                new Font(Font.HELVETICA, 12)));
        styleCell(cell);
        return cell;
    }

    // Simple 1pt gray border + padding shared by every cell.
    private void styleCell(PdfPCell cell) {
        cell.setBorderWidth(1);
        cell.setBorderColor(GRAY_BORDER);
        cell.setPadding(5);
    }

    private Map<String, String> cardsMap(CardsDto cards) {
        Map<String, String> rows = new LinkedHashMap<>();
        rows.put("Total Students", String.valueOf(cards.getTotalStudents()));
        rows.put("Passed", String.valueOf(cards.getPassedStudents()));
        rows.put("Failed", String.valueOf(cards.getFailedStudents()));
        rows.put("Overall Pass %", cards.getOverallPassPercentage() + "%");
        rows.put("Average SGPA", String.valueOf(cards.getAverageSgpa()));
        rows.put("Highest SGPA", String.valueOf(cards.getHighestSgpa()));
        rows.put("Lowest SGPA", String.valueOf(cards.getLowestSgpa()));
        rows.put("Students with 1 Backlog", String.valueOf(cards.getStudentsWith1Backlog()));
        rows.put("Students with 2 Backlogs", String.valueOf(cards.getStudentsWith2Backlogs()));
        rows.put("Students with 3+ Backlogs", String.valueOf(cards.getStudentsWith3PlusBacklogs()));
        return rows;
    }

    private String topperText(DashboardResponse dashboard) {
        if (dashboard.getTopperName() == null) {
            return "No topper found for the selected filters.";
        }
        return dashboard.getTopperName() + " (SGPA: " + dashboard.getTopperSgpa() + ")";
    }

    private String departmentName(Long departmentId) {
        return departmentRepository.findById(departmentId)
                .map(Department::getName).orElse("Department " + departmentId);
    }

    private String sessionName(Long sessionId) {
        return sessionRepository.findById(sessionId)
                .map(s -> s.getName()).orElse("Session " + sessionId);
    }
}
