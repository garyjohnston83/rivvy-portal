package com.rivvystudios.portal.auth;

import com.rivvystudios.portal.TestcontainersConfiguration;
import com.rivvystudios.portal.model.OrgRoleAssignment;
import com.rivvystudios.portal.model.Organization;
import com.rivvystudios.portal.model.OrganizationMember;
import com.rivvystudios.portal.model.Role;
import com.rivvystudios.portal.model.UserAccount;
import com.rivvystudios.portal.model.enums.UserAccountStatus;
import com.rivvystudios.portal.repository.OrgRoleAssignmentRepository;
import com.rivvystudios.portal.repository.OrganizationMemberRepository;
import com.rivvystudios.portal.repository.OrganizationRepository;
import com.rivvystudios.portal.repository.RoleRepository;
import com.rivvystudios.portal.repository.UserAccountRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Focused tests for role-based post-login routing: precedence across multiple
 * roles and the "cannot route" outcome (no recognized role / no membership).
 * Single-role routing (Admin/Producer/Client) is covered by AuthControllerTests
 * and LoginIntegrationTests.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RoleRoutingTests {

    // bcrypt hash of "password123" (cost 10), matching the seed data.
    private static final String PASSWORD_HASH = "$2a$10$qcrMrgReF0vAxTi0RTxwTe0tbAX4JpMtCIrSqHADQFa9ttyfnhzoC";
    private static final UUID RIVVY_ORG_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private OrganizationMemberRepository organizationMemberRepository;

    @Autowired
    private OrgRoleAssignmentRepository orgRoleAssignmentRepository;

    @Autowired
    private RoleRepository roleRepository;

    private final List<OrgRoleAssignment> createdAssignments = new ArrayList<>();
    private final List<OrganizationMember> createdMembers = new ArrayList<>();
    private final List<UserAccount> createdUsers = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        orgRoleAssignmentRepository.deleteAll(createdAssignments);
        organizationMemberRepository.deleteAll(createdMembers);
        userAccountRepository.deleteAll(createdUsers);
        createdAssignments.clear();
        createdMembers.clear();
        createdUsers.clear();
    }

    @Test
    void adminPlusProducerRolesRedirectToAdminByPrecedence() throws Exception {
        String email = "multi-admin-producer@rivvy.local";
        createUserWithRoles(email, "RIVVY_ADMIN", "RIVVY_PRODUCER");

        login(email)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.redirectUrl").value("/admin"));
    }

    @Test
    void producerPlusClientRolesRedirectToDashboardByPrecedence() throws Exception {
        String email = "multi-producer-client@rivvy.local";
        createUserWithRoles(email, "RIVVY_PRODUCER", "CLIENT");

        login(email)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.redirectUrl").value("/dashboard"));
    }

    @Test
    void userWithNoMembershipOrRoleCannotRouteAndIsAskedToContactTech() throws Exception {
        String email = "no-role@rivvy.local";
        createUserWithRoles(email); // active user, no membership, no roles

        login(email)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("We couldn't sign you in. Please contact tech@rivvystudios.co.uk."));
    }

    @Test
    void cannotRouteResponseDoesNotEstablishSession() throws Exception {
        String email = "no-role-no-session@rivvy.local";
        createUserWithRoles(email);

        // No session cookie should be issued when the user cannot be routed.
        login(email)
                .andExpect(status().isForbidden())
                .andExpect(cookie().doesNotExist("RIVVY_SESSION"));
    }

    private org.springframework.test.web.servlet.ResultActions login(String email) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"password123\",\"rememberMe\":false}"));
    }

    private void createUserWithRoles(String email, String... roleCodes) {
        UserAccount user = new UserAccount();
        user.setEmail(email);
        user.setFirstName("Test");
        user.setLastName("User");
        user.setAuthProvider("LOCAL");
        user.setStatus(UserAccountStatus.ACTIVE);
        user.setPasswordHash(PASSWORD_HASH);
        user.setCreatedAt(Instant.now());
        user = userAccountRepository.save(user);
        createdUsers.add(user);

        if (roleCodes.length == 0) {
            return; // no membership / no roles
        }

        Organization org = organizationRepository.findById(RIVVY_ORG_ID).orElseThrow();
        OrganizationMember member = new OrganizationMember();
        member.setOrganization(org);
        member.setUserAccount(user);
        member.setJoinedAt(Instant.now());
        member.setIsPrimary(true);
        member = organizationMemberRepository.save(member);
        createdMembers.add(member);

        List<Role> roles = roleRepository.findAll();
        for (String code : roleCodes) {
            Role role = roles.stream()
                    .filter(r -> code.equals(r.getCode()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Seed role not found: " + code));
            OrgRoleAssignment assignment = new OrgRoleAssignment();
            assignment.setOrganizationMember(member);
            assignment.setRole(role);
            createdAssignments.add(orgRoleAssignmentRepository.save(assignment));
        }
    }
}
