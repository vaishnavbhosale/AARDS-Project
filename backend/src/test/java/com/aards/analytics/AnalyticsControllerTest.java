package com.aards.analytics;

import com.aards.auth.dto.LoginRequest;
import com.aards.auth.service.AuthService;
import com.aards.department.Department;
import com.aards.department.DepartmentRepository;
import com.aards.session.AcademicSessionRepository;
import com.aards.user.Role;
import com.aards.user.User;
import com.aards.user.dto.RegisterRequest;
import com.aards.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.hasKey;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Checks dashboard endpoints: filters need login, dashboard needs params + login.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AnalyticsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AcademicSessionRepository sessionRepository;

    @Autowired
    private DepartmentRepository departmentRepository;

    @Autowired
    private UserRepository userRepository;

    @SpyBean
    private SECombineReportService seCombineReportService;

    private String adminToken() {
        return authService.login(LoginRequest.builder()
                .username("admin").password("admin123").build()).getToken();
    }

    @Test
    void filtersNeedsLoginAndReturnsSessions() throws Exception {
        mockMvc.perform(get("/api/v1/dashboard/filters"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/dashboard/filters")
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(hasKey("sessions")));
    }

    @Test
    void dashboardReturns200WithValidParams() throws Exception {
        Long sessionId = sessionRepository.findAll().get(0).getId();
        Long deptId = departmentRepository.findAll().get(0).getId();

        mockMvc.perform(get("/api/v1/dashboard")
                        .header("Authorization", "Bearer " + adminToken())
                        .param("sessionId", String.valueOf(sessionId))
                        .param("departmentId", String.valueOf(deptId))
                        .param("year", "2")
                        .param("semester", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cards").exists());
    }

    @Test
    void seCombineReconciliationNeedsLogin() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/se-combine/reconciliation")
                        .param("sessionId", "1")
                        .param("departmentId", "1")
                        .param("year", "2")
                        .param("semester", "4"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void facultyCanFetchSeCombineReconciliation() throws Exception {
        User admin = userRepository.findByUsername("admin").orElseThrow();
        authService.register(RegisterRequest.builder()
                .username("faculty_recon")
                .password("pass123")
                .fullName("Faculty Recon")
                .email("faculty_recon@aards.local")
                .role(Role.FACULTY)
                .build(), admin);
        String facultyToken = authService.login(LoginRequest.builder()
                .username("faculty_recon").password("pass123").build()).getToken();

        Long sessionId = sessionRepository.findAll().get(0).getId();
        Long deptId = departmentRepository.findAll().get(0).getId();

        mockMvc.perform(get("/api/v1/analytics/se-combine/reconciliation")
                        .header("Authorization", "Bearer " + facultyToken)
                        .param("sessionId", String.valueOf(sessionId))
                        .param("departmentId", String.valueOf(deptId))
                        .param("year", "2")
                        .param("semester", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    void hodReconciliationIsScopedToOwnDepartment() throws Exception {
        Department own = departmentRepository.save(Department.builder()
                .name("HOD Recon Dept").code("HODREC").build());
        Department other = departmentRepository.save(Department.builder()
                .name("Other Recon Dept").code("OTHREC").build());
        User admin = userRepository.findByUsername("admin").orElseThrow();
        authService.register(RegisterRequest.builder()
                .username("hod_recon")
                .password("pass123")
                .fullName("HOD Recon")
                .email("hod_recon@aards.local")
                .role(Role.HOD)
                .departmentId(own.getId())
                .build(), admin);
        String hodToken = authService.login(LoginRequest.builder()
                .username("hod_recon").password("pass123").build()).getToken();

        Long sessionId = sessionRepository.findAll().get(0).getId();

        mockMvc.perform(get("/api/v1/analytics/se-combine/reconciliation")
                        .header("Authorization", "Bearer " + hodToken)
                        .param("sessionId", String.valueOf(sessionId))
                        .param("departmentId", String.valueOf(other.getId()))
                        .param("year", "2")
                        .param("semester", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());

        verify(seCombineReportService).reconcileSECombine(argThat(filter ->
                filter != null && own.getId().equals(filter.getDepartmentId())));
    }
}
