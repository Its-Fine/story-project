package com.example.story;

import com.example.story.dto.event.RequestEventDto;
import com.example.story.entity.ApplicationEntity;
import com.example.story.entity.ContestEntity;
import com.example.story.entity.EventSettingsEntity;
import com.example.story.entity.EventStatus;
import com.example.story.entity.UserEntity;
import com.example.story.entity.WorkEntity;
import com.example.story.repository.ApplicationRepository;
import com.example.story.repository.ContestRepository;
import com.example.story.repository.EventSettingsRepository;
import com.example.story.repository.MemberRepository;
import com.example.story.repository.UserRepository;
import com.example.story.repository.WorkRepository;
import com.example.story.testsupport.JwtTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StoryApplicationTests {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired EventSettingsRepository eventSettings;
    @Autowired ApplicationRepository applicationRepository;
    @Autowired ContestRepository contestRepository;
    @Autowired WorkRepository workRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired ObjectMapper objectMapper;
    @PersistenceContext EntityManager entityManager;
    UserEntity user;
    String access;

    @BeforeEach
    void createUser() {
        EventSettingsEntity settings = eventSettings.findById((short) 1).orElseGet(() -> {
            EventSettingsEntity entity = new EventSettingsEntity();
            entity.setId((short) 1);
            return entity;
        });
        settings.setApplicationsClosed(false);
        settings.setStatus(EventStatus.APPLICATIONS_OPEN);
        eventSettings.saveAndFlush(settings);

        users.findByEmail(JwtTokens.EMAIL).ifPresent(users::delete);
        users.flush();
        user = new UserEntity();
        user.setEmail(JwtTokens.EMAIL);
        user.setPassword("unused-hash");
        user.setFirstName("Security");
        user.setLastName("Test");
        user.setBirthDate(LocalDate.of(2000, 1, 1));
        user.setConsent(true);
        user.setParentConsent(false);
        user = users.saveAndFlush(user);
        users.assignRole(user.getId(), "PARTICIPANT");
        access = JwtTokens.token("ACCESS", "PARTICIPANT");
    }

    @Test
    void accountAcceptsAccessButRejectsRefreshAndMissingCredentials() throws Exception {
        mvc.perform(get("/api/v1/account/data").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk()).andExpect(jsonPath("email").value(JwtTokens.EMAIL));
        mvc.perform(get("/api/v1/account/data").header("Authorization", "Bearer " + JwtTokens.token("REFRESH", "ADMIN")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/account/data")).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @MethodSource("com.example.story.testsupport.JwtTokens#invalidTokens")
    void invalidTokensReturn401InsteadOf500(String token) throws Exception {
        mvc.perform(get("/api/v1/account/data").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }

    @Test
    void banningAndUnbanningAffectsAlreadyIssuedTokens() throws Exception {
        user.setBanned(true);
        users.saveAndFlush(user);
        mvc.perform(get("/api/v1/account/data").header("Authorization", "Bearer " + access)).andExpect(status().isUnauthorized());
        user.setBanned(false);
        users.saveAndFlush(user);
        mvc.perform(get("/api/v1/account/data").header("Authorization", "Bearer " + access)).andExpect(status().isOk());
    }

    @Test
    void deletedAccountsAreRejected() throws Exception {
        users.delete(user);
        mvc.perform(get("/api/v1/account/data").header("Authorization", "Bearer " + access)).andExpect(status().isUnauthorized());
    }

    @Test
    @Transactional
    void closedEventDoesNotBlockProfileOrPasswordUpdates() throws Exception {
        EventSettingsEntity settings = eventSettings.findById((short) 1).orElseThrow();
        settings.setApplicationsClosed(true);
        eventSettings.saveAndFlush(settings);

        user.setPassword(passwordEncoder.encode("CurrentPass123"));
        users.saveAndFlush(user);

        mvc.perform(put("/api/v1/account/data")
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Updated\",\"lastName\":\"Profile\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(put("/api/v1/account/password")
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"CurrentPass123\",\"newPassword\":\"NewPass456\"}"))
                .andExpect(status().isNoContent());

        entityManager.flush();
        entityManager.clear();
        UserEntity updated = users.findById(user.getId()).orElseThrow();
        assertThat(updated.getFirstName()).isEqualTo("Updated");
        assertThat(updated.getLastName()).isEqualTo("Profile");
        assertThat(passwordEncoder.matches("NewPass456", updated.getPassword())).isTrue();
    }

    @Test
    void eventStatusDtoAcceptsPdfAndLegacyFieldNames() throws Exception {
        assertThat(objectMapper.readValue("{\"closed\":true}", RequestEventDto.class).getClose()).isTrue();
        assertThat(objectMapper.readValue("{\"close\":false}", RequestEventDto.class).getClose()).isFalse();
        assertThat(objectMapper.readValue("{\"status\":\"FINISHED\"}", RequestEventDto.class).getStatus())
                .isEqualTo(EventStatus.FINISHED);
    }

    @Test
    void closedEventRejectsNewApplications() throws Exception {
        mvc.perform(get("/api/v1/event/status").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.close").value(false));

        EventSettingsEntity settings = eventSettings.findById((short) 1).orElseThrow();
        settings.setApplicationsClosed(true);
        settings.setStatus(EventStatus.APPLICATIONS_CLOSED);
        eventSettings.saveAndFlush(settings);

        assertThat(eventSettings.findById((short) 1))
                .isPresent()
                .get()
                .extracting(EventSettingsEntity::getApplicationsClosed)
                .isEqualTo(true);

        mvc.perform(get("/api/v1/event/status").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.close").value(true))
                .andExpect(jsonPath("$.closed").value(true))
                .andExpect(jsonPath("$.status").value("APPLICATIONS_CLOSED"))
                .andExpect(jsonPath("$.applicationsOpen").value(false))
                .andExpect(jsonPath("$.finished").value(false));

        mvc.perform(post("/api/v1/applications")
                        .param("conId", "1")
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Closed event application",
                                  "description": "Must not be created",
                                  "city": "Moscow",
                                  "members": [],
                                  "isTeam": false,
                                  "isCurator": false
                                }
                                """))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.message").value("Приём заявок закрыт. Новые заявки временно не принимаются."));
    }

    @Test
    @Transactional
    void personalClosedAccessAllowsSubmissionWhileGlobalStatusRemainsClosed() throws Exception {
        EventSettingsEntity settings = eventSettings.findById((short) 1).orElseThrow();
        settings.setApplicationsClosed(true);
        settings.setStatus(EventStatus.APPLICATIONS_CLOSED);
        eventSettings.saveAndFlush(settings);

        user.setClosedAccess(true);
        users.saveAndFlush(user);
        ContestEntity contest = contestRepository.findAll().getFirst();

        mvc.perform(get("/api/v1/event/status").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.close").value(true))
                .andExpect(jsonPath("$.closed").value(true));

        mvc.perform(post("/api/v1/applications")
                        .param("conId", contest.getId().toString())
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Personal admission exception",
                                  "description": "Allowed after the global close",
                                  "city": "Moscow",
                                  "members": [],
                                  "isTeam": false,
                                  "isCurator": false
                                }
                                """))
                .andExpect(status().isCreated());
    }

    @Test
    @Transactional
    void finishedContestCannotBeBypassedByPersonalClosedAccess() throws Exception {
        EventSettingsEntity settings = eventSettings.findById((short) 1).orElseThrow();
        settings.setApplicationsClosed(true);
        settings.setStatus(EventStatus.FINISHED);
        eventSettings.saveAndFlush(settings);

        user.setClosedAccess(true);
        users.saveAndFlush(user);

        mvc.perform(get("/api/v1/event/status").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINISHED"))
                .andExpect(jsonPath("$.finished").value(true));

        mvc.perform(post("/api/v1/applications")
                        .param("conId", "1")
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Too late",
                                  "description": "Contest already finished",
                                  "city": "Moscow",
                                  "members": [],
                                  "isTeam": false,
                                  "isCurator": false
                                }
                                """))
                .andExpect(status().isGone());
    }

    @Test
    @Transactional
    void participantSeesModerationAndRatingResult() throws Exception {
        ContestEntity contest = contestRepository.findAll().getFirst();

        ApplicationEntity application = new ApplicationEntity();
        application.setName("Moderation test");
        application.setDescription("Application under review");
        application.setCity("Moscow");
        application.setIsTeam(false);
        application.setIsCurator(false);
        application.setUserEntity(user);
        application.setContestEntity(contest);
        application = applicationRepository.saveAndFlush(application);

        WorkEntity work = new WorkEntity();
        work.setName("moderation-test.png");
        work.setFileName("moderation-test-storage-key");
        work.setFileSize(1024);
        work.setApplicationEntity(application);
        work = workRepository.saveAndFlush(work);

        application.setStatus("REJECTED");
        application.setRejectionReason("Incomplete description");
        application.setReviewedBy("admin@example.com");
        application.setReviewedAt(LocalDateTime.now());
        applicationRepository.saveAndFlush(application);

        work.setRate(87);
        work.setIsRated(true);
        work.setRatedBy("admin@example.com");
        work.setRatedAt(LocalDateTime.now());
        workRepository.saveAndFlush(work);
        entityManager.clear();

        mvc.perform(get("/api/v1/applications").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("REJECTED"))
                .andExpect(jsonPath("$[0].rejectionReason").value("Incomplete description"))
                .andExpect(jsonPath("$[0].works[0].rate").value(87))
                .andExpect(jsonPath("$[0].works[0].isRated").value(true));
    }

    @Test
    @Transactional
    void participantCannotReadChangeOrDeleteAnotherUsersApplicationAndWork() throws Exception {
        UserEntity owner = new UserEntity();
        owner.setEmail("foreign-owner@example.com");
        owner.setPassword("unused-hash");
        owner.setFirstName("Foreign");
        owner.setLastName("Owner");
        owner.setBirthDate(LocalDate.of(2000, 1, 1));
        owner.setConsent(true);
        owner.setParentConsent(false);
        owner = users.saveAndFlush(owner);

        ContestEntity contest = contestRepository.findAll().getFirst();
        ApplicationEntity application = new ApplicationEntity();
        application.setName("Foreign application");
        application.setDescription("Must remain private");
        application.setCity("Moscow");
        application.setIsTeam(false);
        application.setIsCurator(false);
        application.setUserEntity(owner);
        application.setContestEntity(contest);
        application = applicationRepository.saveAndFlush(application);

        WorkEntity work = new WorkEntity();
        work.setName("foreign.png");
        work.setFileName("foreign-storage-key");
        work.setFileSize(1024);
        work.setApplicationEntity(application);
        work = workRepository.saveAndFlush(work);

        String updateBody = """
                {
                  "name": "Stolen application",
                  "description": "Must not change",
                  "city": "Moscow"
                }
                """;

        mvc.perform(get("/api/v1/applications/{appId}", application.getId())
                        .header("Authorization", "Bearer " + access))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/applications/{appId}", application.getId())
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/applications/{appId}", application.getId())
                        .header("Authorization", "Bearer " + access))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/works/{workId}", work.getId())
                        .header("Authorization", "Bearer " + access))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/works/{workId}/file", work.getId())
                        .header("Authorization", "Bearer " + access))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/works/{workId}", work.getId())
                        .header("Authorization", "Bearer " + access))
                .andExpect(status().isNotFound());

        assertThat(applicationRepository.findById(application.getId())).isPresent();
        assertThat(workRepository.findById(work.getId())).isPresent();
    }

    @Test
    @Transactional
    void groupApplicationPersistsValidatedMembers() throws Exception {
        ContestEntity contest = contestRepository.findAll().getFirst();

        mvc.perform(post("/api/v1/applications")
                        .param("conId", contest.getId().toString())
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Validated team",
                                  "description": "A group application",
                                  "city": "Moscow",
                                  "members": [
                                    {
                                      "firstName": "Team",
                                      "lastName": "Member",
                                      "birthDate": "2000-01-01"
                                    }
                                  ],
                                  "isTeam": true,
                                  "isCurator": false
                                }
                                """))
                .andExpect(status().isCreated());

        ApplicationEntity application = applicationRepository
                .findByNameAndContestId("Validated team", contest.getId())
                .orElseThrow();
        assertThat(memberRepository.findByApplicationId(application.getId()))
                .singleElement()
                .satisfies(member -> {
                    assertThat(member.getFirstName()).isEqualTo("Team");
                    assertThat(member.getLastName()).isEqualTo("Member");
                });
    }

    @Test
    @Transactional
    void groupApplicationRejectsIncompleteAndDuplicateMembers() throws Exception {
        ContestEntity contest = contestRepository.findAll().getFirst();
        String duplicateMembers = """
                {
                  "name": "Invalid team",
                  "description": "Duplicate members",
                  "city": "Moscow",
                  "members": [
                    {"firstName": "Same", "lastName": "Member", "birthDate": "2000-01-01"},
                    {"firstName": " same ", "lastName": " member ", "birthDate": "2000-01-01"}
                  ],
                  "isTeam": true,
                  "isCurator": false
                }
                """;

        mvc.perform(post("/api/v1/applications")
                        .param("conId", contest.getId().toString())
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicateMembers))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Team contains duplicate members"));

        mvc.perform(post("/api/v1/applications")
                        .param("conId", contest.getId().toString())
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Incomplete team",
                                  "description": "Missing first name",
                                  "city": "Moscow",
                                  "members": [
                                    {"firstName": " ", "lastName": "Member", "birthDate": "2000-01-01"}
                                  ],
                                  "isTeam": true,
                                  "isCurator": false
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

}
