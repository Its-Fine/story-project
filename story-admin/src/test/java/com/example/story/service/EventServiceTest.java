package com.example.story.service;

import com.example.story.dto.event.RequestEventDto;
import com.example.story.dto.event.ResponseEventDto;
import com.example.story.entity.EventSettingsEntity;
import com.example.story.entity.EventStatus;
import com.example.story.repository.ApplicationRepository;
import com.example.story.repository.EventSettingsRepository;
import com.example.story.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EventServiceTest {

    private final EventSettingsRepository settingsRepository = mock(EventSettingsRepository.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final EventService service = new EventService(
            settingsRepository, applications, mock(UserRepository.class));
    private final EventSettingsEntity settings = new EventSettingsEntity();

    @BeforeEach
    void setUp() {
        settings.setId((short) 1);
        settings.setApplicationsClosed(true);
        settings.setStatus(EventStatus.DRAFT);
        when(settingsRepository.findById((short) 1)).thenReturn(Optional.of(settings));
        when(settingsRepository.saveAndFlush(any(EventSettingsEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "admin@example.com", null,
                        List.of(new SimpleGrantedAuthority("event:manage"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void lifecycleMovesFromDraftToOpenToClosedToFinishedAndBackToClosed() {
        assertThat(changeTo(EventStatus.APPLICATIONS_OPEN).getStatus())
                .isEqualTo(EventStatus.APPLICATIONS_OPEN);
        assertThat(settings.getApplicationsClosed()).isFalse();

        assertThat(changeTo(EventStatus.APPLICATIONS_CLOSED).getStatus())
                .isEqualTo(EventStatus.APPLICATIONS_CLOSED);
        assertThat(settings.getApplicationsClosed()).isTrue();

        assertThat(changeTo(EventStatus.FINISHED).getFinished()).isTrue();
        assertThatThrownBy(() -> changeTo(EventStatus.APPLICATIONS_OPEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FINISHED");

        ResponseEventDto resumed = changeTo(EventStatus.APPLICATIONS_CLOSED);
        assertThat(resumed.getStatus()).isEqualTo(EventStatus.APPLICATIONS_CLOSED);
        assertThat(resumed.getFinished()).isFalse();
        assertThat(settings.getApplicationsClosed()).isTrue();
    }

    @Test
    void openContestReturnsToDraftOnlyBeforeFirstApplication() {
        settings.setStatus(EventStatus.APPLICATIONS_OPEN);
        settings.setApplicationsClosed(false);
        when(applications.count()).thenReturn(1L);

        assertThatThrownBy(() -> changeTo(EventStatus.DRAFT))
                .isInstanceOf(IllegalStateException.class);

        when(applications.count()).thenReturn(0L);
        assertThat(changeTo(EventStatus.DRAFT).getStatus()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    void legacyClosedFieldStillMapsToLifecycleStatus() {
        settings.setStatus(EventStatus.APPLICATIONS_OPEN);
        settings.setApplicationsClosed(false);
        RequestEventDto request = new RequestEventDto();
        request.setClose(true);

        assertThat(service.setStatus(request).getStatus())
                .isEqualTo(EventStatus.APPLICATIONS_CLOSED);
    }

    private ResponseEventDto changeTo(EventStatus status) {
        RequestEventDto request = new RequestEventDto();
        request.setStatus(status);
        return service.setStatus(request);
    }
}
