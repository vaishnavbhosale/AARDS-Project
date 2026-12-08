package com.aards.security;

import com.aards.audit.controller.AuditController;
import com.aards.auth.dto.LoginRequest;
import com.aards.auth.service.AuthService;
import com.aards.department.DepartmentController;
import com.aards.department.DepartmentRequest;
import com.aards.department.DepartmentService;
import com.aards.recommendation.controller.RecommendationController;
import com.aards.recommendation.service.RecommendationService;
import com.aards.student.controller.StudentController;
import com.aards.student.service.StudentService;
import com.aards.subject.SubjectController;
import com.aards.subject.SubjectRequest;
import com.aards.subject.SubjectService;
import com.aards.user.Role;
import com.aards.user.User;
import com.aards.user.dto.RegisterRequest;
import com.aards.user.repository.UserRepository;
import com.aards.upload.UploadService;
import com.aards.validation.ValidationService;
import com.aards.validation.controller.ValidationController;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Focused authz checks for endpoints hardened in this ticket.
// Covers unauthenticated (401), wrong role (403), allowed role (200).
@SpringBootTest
@AutoConfigureMockMvc
class EndpointAuthorizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private UserRepository userRepository;
    @Autowired private ObjectMapper objectMapper;

    @MockBean private StudentService studentService;
    @MockBean private RecommendationService recommendationService;
    @MockBean private DepartmentService departmentService;
    @MockBean private SubjectService subjectService;
    @MockBean private ValidationService validationService;
    @MockBean private UploadService uploadService;

    private String facultyToken;
    private String hodToken;
    private String principalToken;
    private String adminToken;

    @BeforeEach
    void setup() {
        User admin = userRepository.findByUsername("admin").orElseThrow();
        String suffix = String.valueOf(System.nanoTime() % 1000000);

        facultyToken = tokenFor(register(admin, "fac_auth_" + suffix, "fac_auth_" + suffix + "@aards.local", Role.FACULTY, null), "pass123");
        hodToken = tokenFor(register(admin, "hod_auth_" + suffix, "hod_auth_" + suffix + "@aards.local", Role.HOD, null), "pass123");
        principalToken = tokenFor(register(admin, "pri_auth_" + suffix, "pri_auth_" + suffix + "@aards.local", Role.PRINCIPAL, null), "pass123");
        adminToken = tokenFor(register(admin, "adm_auth_" + suffix, "adm_auth_" + suffix + "@aards.local", Role.ADMIN, null), "pass123");

        when(studentService.list()).thenReturn(List.of());
        when(recommendationService.getRecommendations(anyLong())).thenReturn(List.of());
        when(departmentService.create(any())).thenReturn(null);
        when(subjectService.create(any())).thenReturn(null);
        when(validationService.updateValidationError(anyLong(), any(), any())).thenReturn(null);
        when(uploadService.getById(anyLong())).thenReturn(null);
    }

    private String register(User admin, String username, String email, Role role, Long deptId) {
        authService.register(RegisterRequest.builder()
                .username(username).password("pass123").fullName(username)
                .email(email).role(role).departmentId(deptId).build(), admin);
        return username;
    }

    private String tokenFor(String username, String password) {
        return authService.login(LoginRequest.builder().username(username).password(password).build()).getToken();
    }

    // GET /api/v1/students (ADMIN,FACULTY,HOD)
    @Test
    void students_unauthenticated_401() throws Exception {
        mockMvc.perform(get("/api/v1/students")).andExpect(status().isUnauthorized());
    }

    @Test
    void students_principal_forbidden_403() throws Exception {
        mockMvc.perform(get("/api/v1/students").header("Authorization", "Bearer " + principalToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void students_faculty_ok_200() throws Exception {
        mockMvc.perform(get("/api/v1/students").header("Authorization", "Bearer " + facultyToken))
                .andExpect(status().isOk());
    }

    // GET /api/v1/recommendations (FACULTY,HOD,PRINCIPAL,ADMIN)
    @Test
    void recommendations_unauthenticated_401() throws Exception {
        mockMvc.perform(get("/api/v1/recommendations").param("uploadId", "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void recommendations_faculty_allowed_200() throws Exception {
        // All current business roles (FACULTY/HOD/PRINCIPAL/ADMIN) are allowed by design.
        // Wrong-role 403 is not representable without a non-business role; enforce via 401 + allowed checks.
        mockMvc.perform(get("/api/v1/recommendations").param("uploadId", "1")
                        .header("Authorization", "Bearer " + facultyToken))
                .andExpect(status().isOk());
    }

    @Test
    void recommendations_admin_ok_200() throws Exception {
        mockMvc.perform(get("/api/v1/recommendations").param("uploadId", "1")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    // GET /api/v1/audit (ADMIN,PRINCIPAL)
    @Test
    void audit_unauthenticated_401() throws Exception {
        mockMvc.perform(get("/api/v1/audit")).andExpect(status().isUnauthorized());
    }

    @Test
    void audit_faculty_forbidden_403() throws Exception {
        mockMvc.perform(get("/api/v1/audit").header("Authorization", "Bearer " + facultyToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void audit_principal_ok_200() throws Exception {
        mockMvc.perform(get("/api/v1/audit").header("Authorization", "Bearer " + principalToken))
                .andExpect(status().isOk());
    }

    // POST /api/v1/departments (ADMIN only)
    @Test
    void createDepartment_unauthenticated_401() throws Exception {
        mockMvc.perform(post("/api/v1/departments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DepartmentRequest("Test Dept", "TSTAUTH"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createDepartment_faculty_forbidden_403() throws Exception {
        mockMvc.perform(post("/api/v1/departments")
                        .header("Authorization", "Bearer " + facultyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DepartmentRequest("Test Dept", "TSTAUTH2"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void createDepartment_admin_ok_200() throws Exception {
        mockMvc.perform(post("/api/v1/departments")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DepartmentRequest("Test Dept", "TSTAUTH3"))))
                .andExpect(status().isOk());
    }

    // POST /api/v1/subjects (ADMIN only)
    @Test
    void createSubject_unauthenticated_401() throws Exception {
        mockMvc.perform(post("/api/v1/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validSubjectRequest("SUBAUTH1"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createSubject_faculty_forbidden_403() throws Exception {
        mockMvc.perform(post("/api/v1/subjects")
                        .header("Authorization", "Bearer " + facultyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validSubjectRequest("SUBAUTH2"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void createSubject_admin_ok_200() throws Exception {
        mockMvc.perform(post("/api/v1/subjects")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validSubjectRequest("SUBAUTH3"))))
                .andExpect(status().isOk());
    }

    // PUT /api/v1/validation/{errorId} (FACULTY,ADMIN) - manual check kept as defense-in-depth
    @Test
    void validationUpdate_unauthenticated_401() throws Exception {
        mockMvc.perform(put("/api/v1/validation/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correctedValue\":\"10\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validationUpdate_principal_forbidden_403() throws Exception {
        mockMvc.perform(put("/api/v1/validation/1")
                        .header("Authorization", "Bearer " + principalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correctedValue\":\"10\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void validationUpdate_faculty_ok_200() throws Exception {
        mockMvc.perform(put("/api/v1/validation/1")
                        .header("Authorization", "Bearer " + facultyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correctedValue\":\"10\"}"))
                .andExpect(status().isOk());
    }

    // POST /api/v1/validation/batch/{batchId}/approve (FACULTY,ADMIN)
    @Test
    void validationApprove_unauthenticated_401() throws Exception {
        mockMvc.perform(post("/api/v1/validation/batch/1/approve"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validationApprove_hod_forbidden_403() throws Exception {
        mockMvc.perform(post("/api/v1/validation/batch/1/approve")
                        .header("Authorization", "Bearer " + hodToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void validationApprove_admin_ok_200() throws Exception {
        mockMvc.perform(post("/api/v1/validation/batch/1/approve")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    private SubjectRequest validSubjectRequest(String code) {
        SubjectRequest req = new SubjectRequest();
        req.setCode(code);
        req.setName("Auth Test Subject");
        req.setDepartmentId(1L);
        req.setYear(2);
        req.setSemester(3);
        return req;
    }
}

